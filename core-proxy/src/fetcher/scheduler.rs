//! 2–3 路并发预读调度器：串联 UrlCache、ChunkPool、TailSplit 与 Connector。

use crate::cache::chunk_pool::{ChunkHandle, ChunkKey, ChunkLookup, ChunkPool, StreamingBuffer};
use crate::cache::url_cache::UrlCache;
use crate::config::ProxyConfig;
use crate::error::{ProxyError, ProxyResult};
use crate::fetcher::connector::{build_clean_cdn_headers, ClientPool};
use crate::fetcher::tail_split::{plan_upstream_ranges, ByteRange};
use crate::telemetry::TelemetryStore;
use bytes::Bytes;
use futures_util::StreamExt;
use reqwest::Client;
use std::collections::HashMap;
use std::sync::Arc;
use std::time::{Duration, Instant};
use tokio::sync::{Mutex, Semaphore};
use tokio_util::sync::CancellationToken;

struct PrefetchWindow {
    last_requested_chunk: u64,
    cancel: CancellationToken,
}

pub struct ChunkScheduler {
    config: ProxyConfig,
    client_pool: Option<Arc<ClientPool>>,
    direct_cdn_client: Client,
    proxied_cdn_client: Client,
    url_cache: Arc<UrlCache>,
    chunk_pool: Arc<ChunkPool>,
    telemetry: Arc<TelemetryStore>,
    concurrency_sem: Arc<Semaphore>,
    windows: Mutex<HashMap<String, PrefetchWindow>>,
}

impl ChunkScheduler {
    pub fn new(
        config: ProxyConfig,
        direct_cdn_client: Client,
        proxied_cdn_client: Client,
        url_cache: Arc<UrlCache>,
        chunk_pool: Arc<ChunkPool>,
        telemetry: Arc<TelemetryStore>,
    ) -> Self {
        let concurrency = config.prefetch_concurrency.max(1);
        Self {
            config,
            client_pool: None,
            direct_cdn_client,
            proxied_cdn_client,
            url_cache,
            chunk_pool,
            telemetry,
            concurrency_sem: Arc::new(Semaphore::new(concurrency)),
            windows: Mutex::new(HashMap::new()),
        }
    }

    pub fn new_with_pool(
        config: ProxyConfig,
        client_pool: Arc<ClientPool>,
        url_cache: Arc<UrlCache>,
        chunk_pool: Arc<ChunkPool>,
        telemetry: Arc<TelemetryStore>,
    ) -> Self {
        let concurrency = config.prefetch_concurrency.max(1);
        let direct_cdn_client = client_pool.cdn_client(true);
        let proxied_cdn_client = client_pool.cdn_client(false);
        Self {
            config,
            client_pool: Some(client_pool),
            direct_cdn_client,
            proxied_cdn_client,
            url_cache,
            chunk_pool,
            telemetry,
            concurrency_sem: Arc::new(Semaphore::new(concurrency)),
            windows: Mutex::new(HashMap::new()),
        }
    }

    fn current_cdn_client(&self, bypass_system_proxy: bool) -> Client {
        self.client_pool
            .as_ref()
            .map(|p| p.cdn_client(bypass_system_proxy))
            .unwrap_or_else(|| {
                if bypass_system_proxy {
                    self.direct_cdn_client.clone()
                } else {
                    self.proxied_cdn_client.clone()
                }
            })
    }

    pub fn chunk_size(&self) -> u64 {
        self.config.chunk_size_bytes
    }

    pub async fn resolve_metadata(&self, media_id: &str) -> ProxyResult<(u64, String)> {
        let resolved = self.url_cache.get_or_resolve(media_id).await?;
        Ok((resolved.file_size, resolved.content_type))
    }

    /// 获取分片句柄（命中直接返回 Ready；未命中/在途立刻返回 Streaming 供边收边吐），
    /// 并自动触发后续窗口的 2–3 路并发预读（不增加上游请求数）。
    pub async fn read_chunk_handle(
        self: &Arc<Self>,
        media_id: &str,
        chunk_index: u64,
        file_size: u64,
    ) -> ProxyResult<ChunkHandle> {
        self.chunk_pool.unpin_other_media(media_id).await;
        let cancel = self.update_prefetch_window(media_id, chunk_index).await;

        let handle = self
            .claim_or_spawn_chunk(media_id, chunk_index, file_size, None)
            .await;

        self.spawn_prefetch(media_id, chunk_index, file_size, cancel)
            .await;

        Ok(handle)
    }

    /// 读取完整逻辑分片（阻塞等待整片下载完成），并自动触发后续窗口并发预读。
    pub async fn read_chunk(
        self: &Arc<Self>,
        media_id: &str,
        chunk_index: u64,
        file_size: u64,
    ) -> ProxyResult<Bytes> {
        let handle = self.read_chunk_handle(media_id, chunk_index, file_size).await?;
        match handle {
            ChunkHandle::Ready(bytes) => Ok(bytes),
            ChunkHandle::Streaming(buf) => {
                let mut out = bytes::BytesMut::new();
                let mut offset = 0usize;
                loop {
                    match buf
                        .read_at(offset, 256 * 1024)
                        .await
                        .map_err(ProxyError::OpenList)?
                    {
                        Some(slice) => {
                            offset += slice.len();
                            out.extend_from_slice(&slice);
                        }
                        None => return Ok(out.freeze()),
                    }
                }
            }
        }
    }

    async fn spawn_prefetch(
        self: &Arc<Self>,
        media_id: &str,
        chunk_index: u64,
        file_size: u64,
        cancel: CancellationToken,
    ) {
        let total_chunks = file_size.div_ceil(self.config.chunk_size_bytes);
        for offset in 1..=(self.config.prefetch_concurrency as u64) {
            let next_idx = chunk_index + offset;
            if next_idx >= total_chunks {
                break;
            }
            let key = ChunkKey {
                media_id: media_id.to_string(),
                chunk_index: next_idx,
            };
            if self.chunk_pool.is_cached_or_inflight(&key).await {
                continue;
            }
            let this = Arc::clone(self);
            let mid = media_id.to_string();
            let token = cancel.clone();
            tokio::spawn(async move {
                let _ = this
                    .claim_or_spawn_chunk(&mid, next_idx, file_size, Some(token))
                    .await;
            });
        }
    }

    async fn claim_or_spawn_chunk(
        self: &Arc<Self>,
        media_id: &str,
        chunk_index: u64,
        file_size: u64,
        cancel: Option<CancellationToken>,
    ) -> ChunkHandle {
        let key = ChunkKey {
            media_id: media_id.to_string(),
            chunk_index,
        };

        match self.chunk_pool.lookup_or_claim(key.clone()).await {
            ChunkLookup::Hit(data) => ChunkHandle::Ready(data),
            ChunkLookup::InFlight(buf) => ChunkHandle::Streaming(buf),
            ChunkLookup::Miss(buf) => {
                let this = Arc::clone(self);
                let mid = media_id.to_string();
                let worker_buf = Arc::clone(&buf);
                tokio::spawn(async move {
                    let res = this
                        .download_chunk_with_retry(&mid, chunk_index, file_size, cancel, &worker_buf)
                        .await;
                    let total_chunks = file_size.div_ceil(this.config.chunk_size_bytes);
                    let is_pinned = chunk_index == 0 || chunk_index + 1 == total_chunks;
                    match res {
                        Ok(()) => {
                            let full = worker_buf.assemble_bytes();
                            this.chunk_pool
                                .complete_success(key, full, is_pinned, worker_buf)
                                .await;
                        }
                        Err(e) => {
                            this.chunk_pool
                                .complete_failure(&key, e.to_string(), worker_buf)
                                .await;
                        }
                    }
                });
                ChunkHandle::Streaming(buf)
            }
        }
    }

    async fn update_prefetch_window(&self, media_id: &str, chunk_index: u64) -> CancellationToken {
        let mut guard = self.windows.lock().await;
        let jump_threshold = (self.config.prefetch_concurrency as u64) + 2;

        if let Some(win) = guard.get_mut(media_id) {
            let is_sequential = chunk_index >= win.last_requested_chunk
                && chunk_index <= win.last_requested_chunk + jump_threshold;
            if !is_sequential {
                // 大跨度 Seek：取消旧窗口未完成的预读任务，释放带宽
                win.cancel.cancel();
                win.cancel = CancellationToken::new();
            }
            win.last_requested_chunk = chunk_index;
            win.cancel.clone()
        } else {
            let token = CancellationToken::new();
            guard.insert(
                media_id.to_string(),
                PrefetchWindow {
                    last_requested_chunk: chunk_index,
                    cancel: token.clone(),
                },
            );
            token
        }
    }

    async fn download_chunk_with_retry(
        &self,
        media_id: &str,
        chunk_index: u64,
        file_size: u64,
        cancel: Option<CancellationToken>,
        buf: &StreamingBuffer,
    ) -> ProxyResult<()> {
        let _permit = self
            .concurrency_sem
            .acquire()
            .await
            .map_err(|_| ProxyError::Cancelled)?;
        self.telemetry.inc_workers();

        let result = self
            .download_chunk_inner(media_id, chunk_index, file_size, cancel, buf)
            .await;

        self.telemetry.dec_workers();
        result
    }

    async fn download_chunk_inner(
        &self,
        media_id: &str,
        chunk_index: u64,
        file_size: u64,
        cancel: Option<CancellationToken>,
        buf: &StreamingBuffer,
    ) -> ProxyResult<()> {
        let chunk_start = chunk_index * self.config.chunk_size_bytes;
        let chunk_end = ((chunk_index + 1) * self.config.chunk_size_bytes - 1).min(file_size - 1);
        let plan = plan_upstream_ranges(
            chunk_start,
            chunk_end,
            file_size,
            self.config.eof_guard_bytes,
        );

        let uses_tail_split = plan.len() > 1;
        if uses_tail_split {
            self.telemetry.set_eof_tail_split_active(true);
        }

        let expected_chunk_len = (chunk_end - chunk_start + 1) as usize;
        let mut received_total = 0usize;

        for segment in plan {
            let seg_len = self
                .fetch_segment_with_refresh(media_id, segment, cancel.as_ref(), buf)
                .await?;
            received_total += seg_len;
        }

        if received_total != expected_chunk_len {
            return Err(ProxyError::UpstreamHttp {
                status: 206,
                message: format!(
                    "chunk {chunk_index} assembled length mismatch: expected {expected_chunk_len}, got {received_total}"
                ),
            });
        }

        Ok(())
    }

    async fn fetch_segment_with_refresh(
        &self,
        media_id: &str,
        segment: ByteRange,
        cancel: Option<&CancellationToken>,
        buf: &StreamingBuffer,
    ) -> ProxyResult<usize> {
        let max_attempts = 3;
        let mut last_err = ProxyError::Cancelled;

        for attempt in 0..max_attempts {
            if let Some(c) = cancel {
                if c.is_cancelled() {
                    return Err(ProxyError::Cancelled);
                }
            }

            let resolved = self.url_cache.get_or_resolve(media_id).await?;
            let mut emitted_any = false;
            match self
                .fetch_single_range(
                    &resolved.direct_url,
                    resolved.bypass_system_proxy,
                    segment,
                    cancel,
                    buf,
                    &mut emitted_any,
                )
                .await
            {
                Ok(len) => return Ok(len),
                Err(ProxyError::LinkExpired(code)) => {
                    tracing::warn!(
                        media_id,
                        code,
                        attempt,
                        "CDN link rejected/expired, refreshing 302 URL"
                    );
                    last_err = ProxyError::LinkExpired(code);
                    self.url_cache
                        .refresh_after_expiry(media_id, &resolved.direct_url)
                        .await?;
                    if emitted_any {
                        return Err(last_err);
                    }
                }
                Err(ProxyError::Cancelled) => return Err(ProxyError::Cancelled),
                Err(e) => {
                    tracing::warn!(
                        media_id,
                        range = %segment.to_header_value(),
                        attempt,
                        emitted_any,
                        error = %e,
                        "segment fetch error"
                    );
                    last_err = e;
                    // 若该段已向 StreamingBuffer 推送过字节，绝不原地重发，以免下游读到重复数据
                    if emitted_any {
                        return Err(last_err);
                    }
                    let backoff = Duration::from_millis(300 * (1 << attempt));
                    tokio::time::sleep(backoff).await;
                }
            }
        }

        Err(last_err)
    }

    async fn fetch_single_range(
        &self,
        direct_url: &str,
        bypass_system_proxy: bool,
        segment: ByteRange,
        cancel: Option<&CancellationToken>,
        out_buf: &StreamingBuffer,
        emitted_any: &mut bool,
    ) -> ProxyResult<usize> {
        let range_header = segment.to_header_value();
        let headers = build_clean_cdn_headers(&range_header, &self.config.user_agent)?;
        let client = self.current_cdn_client(bypass_system_proxy);

        let t0 = Instant::now();
        let resp = client.get(direct_url).headers(headers).send().await?;
        self.telemetry
            .set_connect_rtt_ms(t0.elapsed().as_millis() as u64);

        let status = resp.status();
        let code = status.as_u16();
        let expected = segment.len() as usize;
        if code == 401 || code == 403 || code == 410 {
            tracing::warn!(
                status = code,
                range = %range_header,
                expected_bytes = expected,
                "CDN link expired or rejected"
            );
            return Err(ProxyError::LinkExpired(code));
        }
        if code != 206 && code != 200 {
            tracing::warn!(
                status = code,
                range = %range_header,
                expected_bytes = expected,
                "unexpected CDN HTTP status"
            );
            return Err(ProxyError::UpstreamHttp {
                status: code,
                message: format!("unexpected HTTP status {code} for {range_header}"),
            });
        }
        if code == 200 && segment.start > 0 {
            tracing::warn!(
                status = code,
                range = %range_header,
                expected_bytes = expected,
                "upstream ignored Range header and returned HTTP 200 for non-zero offset"
            );
            return Err(ProxyError::UpstreamHttp {
                status: code,
                message: format!("upstream ignored Range for {range_header} (HTTP 200)"),
            });
        }

        let mut received = 0usize;
        let mut stream = resp.bytes_stream();

        while let Some(item) = stream.next().await {
            if let Some(c) = cancel {
                if c.is_cancelled() {
                    return Err(ProxyError::Cancelled);
                }
            }
            let piece = item.map_err(|e| {
                tracing::warn!(
                    status = code,
                    range = %range_header,
                    expected_bytes = expected,
                    received_bytes = received,
                    error = %e,
                    "upstream stream read failed mid-segment"
                );
                ProxyError::Network(e)
            })?;
            if received + piece.len() > expected {
                let actual = received + piece.len();
                tracing::warn!(
                    status = code,
                    range = %range_header,
                    expected_bytes = expected,
                    actual_bytes = actual,
                    "upstream returned more bytes than requested range"
                );
                return Err(ProxyError::UpstreamHttp {
                    status: code,
                    message: format!(
                        "range overflow for {range_header}: expected {expected} bytes, got >= {actual} (HTTP {code})"
                    ),
                });
            }
            self.telemetry.add_downloaded_bytes(piece.len() as u64);
            received += piece.len();
            if !piece.is_empty() {
                *emitted_any = true;
                out_buf.push(piece);
            }
        }

        if received != expected {
            tracing::warn!(
                status = code,
                range = %range_header,
                expected_bytes = expected,
                actual_bytes = received,
                "upstream range response incomplete/truncated"
            );
            return Err(ProxyError::UpstreamHttp {
                status: code,
                message: format!(
                    "incomplete range response for {range_header}: expected {expected} bytes, got {received} (HTTP {code})"
                ),
            });
        }

        Ok(received)
    }
}

#[cfg(test)]
mod tests {
    use super::*;
    use crate::config::{MediaSourceSpec, RegisterMediaRequest};
    use crate::fetcher::connector::{build_cdn_client, build_openlist_client};
    use crate::openlist::OpenListResolver;
    use std::sync::atomic::{AtomicUsize, Ordering};
    use tokio::io::{AsyncReadExt, AsyncWriteExt};
    use tokio::net::TcpListener;

    #[tokio::test]
    async fn truncated_upstream_range_never_pollutes_chunk_pool() {
        let listener = TcpListener::bind("127.0.0.1:0").await.unwrap();
        let addr = listener.local_addr().unwrap();
        let attempts = Arc::new(AtomicUsize::new(0));
        let attempts_srv = Arc::clone(&attempts);

        tokio::spawn(async move {
            while let Ok((mut sock, _)) = listener.accept().await {
                let n = attempts_srv.fetch_add(1, Ordering::SeqCst);
                tokio::spawn(async move {
                    let mut req_buf = [0u8; 1024];
                    let _ = sock.read(&mut req_buf).await;
                    let body = if n == 0 {
                        // 第一次探测 bytes=0-0 (来自 resolve_direct 没传 known_size 时) 或直接传 known_size
                        vec![b'A'; 512] // 故意截断（期望 1024）
                    } else {
                        vec![b'A'; 512]
                    };
                    let resp = format!(
                        "HTTP/1.1 206 Partial Content\r\nContent-Length: 1024\r\nContent-Range: bytes 0-1023/1024\r\nConnection: close\r\n\r\n"
                    );
                    let _ = sock.write_all(resp.as_bytes()).await;
                    let _ = sock.write_all(&body).await;
                    let _ = sock.shutdown().await;
                });
            }
        });

        let config = ProxyConfig {
            chunk_size_bytes: 1024,
            max_cache_bytes: 1024 * 1024,
            prefetch_concurrency: 1,
            eof_guard_bytes: 0,
            ..ProxyConfig::default()
        };
        let telemetry = Arc::new(TelemetryStore::new());
        let direct_cdn = build_cdn_client(&config, Arc::clone(&telemetry), true).unwrap();
        let proxied_cdn = build_cdn_client(&config, Arc::clone(&telemetry), false).unwrap();
        let ol = build_openlist_client(&config).unwrap();
        let resolver = Arc::new(OpenListResolver::new(
            ol,
            direct_cdn.clone(),
            proxied_cdn.clone(),
            config.clone(),
        ));
        let url_cache = Arc::new(UrlCache::new(resolver, config.clone(), Arc::clone(&telemetry)));
        let chunk_pool = Arc::new(ChunkPool::new(config.max_cache_bytes, Arc::clone(&telemetry)));
        let scheduler = Arc::new(ChunkScheduler::new(
            config,
            direct_cdn,
            proxied_cdn,
            Arc::clone(&url_cache),
            Arc::clone(&chunk_pool),
            telemetry,
        ));

        let media_id = url_cache
            .register(RegisterMediaRequest {
                media_id: Some("trunc-test".into()),
                source: MediaSourceSpec::DirectUrl {
                    url: format!("http://{addr}/video.mkv"),
                },
                file_name: Some("video.mkv".into()),
                known_size: Some(1024),
                content_type: Some("video/x-matroska".into()),
                bypass_system_proxy: Some(true),
            })
            .await;

        let res = scheduler.read_chunk(&media_id, 0, 1024).await;
        assert!(res.is_err(), "truncated segment must fail");
        assert!(
            attempts.load(Ordering::SeqCst) >= 1,
            "should attempt upstream fetch at least once (no duplicate mid-stream retry after bytes emitted)"
        );

        let key = ChunkKey {
            media_id,
            chunk_index: 0,
        };
        assert!(
            !chunk_pool.is_cached_or_inflight(&key).await,
            "incomplete chunk must not be cached in ChunkPool"
        );
    }
}
