//! 2–3 路并发预读调度器：串联 UrlCache、ChunkPool、TailSplit 与 Connector。

use crate::cache::chunk_pool::{ChunkKey, ChunkLookup, ChunkPool};
use crate::cache::url_cache::UrlCache;
use crate::config::ProxyConfig;
use crate::error::{ProxyError, ProxyResult};
use crate::fetcher::connector::{build_clean_cdn_headers, ClientPool};
use crate::fetcher::tail_split::{plan_upstream_ranges, ByteRange};
use crate::telemetry::TelemetryStore;
use bytes::{Bytes, BytesMut};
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

    /// 读取指定逻辑分片，并自动触发后续窗口的并发预读。
    pub async fn read_chunk(
        self: &Arc<Self>,
        media_id: &str,
        chunk_index: u64,
        file_size: u64,
    ) -> ProxyResult<Bytes> {
        self.chunk_pool.unpin_other_media(media_id).await;
        let cancel = self.update_prefetch_window(media_id, chunk_index).await;

        let data = self
            .fetch_or_get_chunk(media_id, chunk_index, file_size, None)
            .await?;

        // 后台触发 2–3 路预读（不阻塞当前返回）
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
                    .fetch_or_get_chunk(&mid, next_idx, file_size, Some(token))
                    .await;
            });
        }

        Ok(data)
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

    async fn fetch_or_get_chunk(
        &self,
        media_id: &str,
        chunk_index: u64,
        file_size: u64,
        cancel: Option<CancellationToken>,
    ) -> ProxyResult<Bytes> {
        let key = ChunkKey {
            media_id: media_id.to_string(),
            chunk_index,
        };

        match self.chunk_pool.lookup_or_claim(key.clone()).await {
            ChunkLookup::Hit(data) => Ok(data),
            ChunkLookup::InFlight(mut rx) => {
                let wait_res = rx
                    .wait_for(|v| v.is_some())
                    .await
                    .map_err(|_| ProxyError::Cancelled)?;
                match wait_res.as_ref() {
                    Some(Ok(bytes)) => Ok(bytes.clone()),
                    Some(Err(msg)) => Err(ProxyError::OpenList(msg.clone())),
                    None => Err(ProxyError::Cancelled),
                }
            }
            ChunkLookup::Miss(tx) => {
                let res = self
                    .download_chunk_with_retry(media_id, chunk_index, file_size, cancel)
                    .await;

                let total_chunks = file_size.div_ceil(self.config.chunk_size_bytes);
                let is_pinned = chunk_index == 0 || chunk_index + 1 == total_chunks;

                match res {
                    Ok(bytes) => {
                        self.chunk_pool
                            .complete_success(key, bytes.clone(), is_pinned, tx)
                            .await;
                        Ok(bytes)
                    }
                    Err(e) => {
                        self.chunk_pool
                            .complete_failure(&key, e.to_string(), tx)
                            .await;
                        Err(e)
                    }
                }
            }
        }
    }

    async fn download_chunk_with_retry(
        &self,
        media_id: &str,
        chunk_index: u64,
        file_size: u64,
        cancel: Option<CancellationToken>,
    ) -> ProxyResult<Bytes> {
        let _permit = self
            .concurrency_sem
            .acquire()
            .await
            .map_err(|_| ProxyError::Cancelled)?;
        self.telemetry.inc_workers();

        let result = self
            .download_chunk_inner(media_id, chunk_index, file_size, cancel)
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
    ) -> ProxyResult<Bytes> {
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
        let mut combined = BytesMut::with_capacity(expected_chunk_len);

        for segment in plan {
            let seg_bytes = self
                .fetch_segment_with_refresh(media_id, segment, cancel.as_ref())
                .await?;
            combined.extend_from_slice(&seg_bytes);
        }

        if combined.len() != expected_chunk_len {
            return Err(ProxyError::UpstreamHttp {
                status: 206,
                message: format!(
                    "chunk {chunk_index} assembled length mismatch: expected {expected_chunk_len}, got {}",
                    combined.len()
                ),
            });
        }

        Ok(combined.freeze())
    }

    async fn fetch_segment_with_refresh(
        &self,
        media_id: &str,
        segment: ByteRange,
        cancel: Option<&CancellationToken>,
    ) -> ProxyResult<Bytes> {
        let max_attempts = 3;
        let mut last_err = ProxyError::Cancelled;

        for attempt in 0..max_attempts {
            if let Some(c) = cancel {
                if c.is_cancelled() {
                    return Err(ProxyError::Cancelled);
                }
            }

            let resolved = self.url_cache.get_or_resolve(media_id).await?;
            match self
                .fetch_single_range(
                    &resolved.direct_url,
                    resolved.bypass_system_proxy,
                    segment,
                    cancel,
                )
                .await
            {
                Ok(bytes) => return Ok(bytes),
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
                }
                Err(ProxyError::Cancelled) => return Err(ProxyError::Cancelled),
                Err(e) => {
                    tracing::warn!(
                        media_id,
                        range = %segment.to_header_value(),
                        attempt,
                        error = %e,
                        "segment fetch error, backing off"
                    );
                    last_err = e;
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
    ) -> ProxyResult<Bytes> {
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

        let mut buf = BytesMut::with_capacity(expected);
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
                    received_bytes = buf.len(),
                    error = %e,
                    "upstream stream read failed mid-segment"
                );
                ProxyError::Network(e)
            })?;
            if buf.len() + piece.len() > expected {
                let actual = buf.len() + piece.len();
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
            buf.extend_from_slice(&piece);
        }

        let actual = buf.len();
        if actual != expected {
            tracing::warn!(
                status = code,
                range = %range_header,
                expected_bytes = expected,
                actual_bytes = actual,
                "upstream range response incomplete/truncated"
            );
            return Err(ProxyError::UpstreamHttp {
                status: code,
                message: format!(
                    "incomplete range response for {range_header}: expected {expected} bytes, got {actual} (HTTP {code})"
                ),
            });
        }

        Ok(buf.freeze())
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
        assert!(attempts.load(Ordering::SeqCst) >= 3, "should retry on truncation");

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
