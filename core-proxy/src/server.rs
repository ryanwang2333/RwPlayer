//! 本地 127.0.0.1 HTTP Range 流媒体服务端（Axum）。

use crate::cache::chunk_pool::ChunkHandle;
use crate::cache::url_cache::UrlCache;
use crate::config::RegisterMediaRequest;
use crate::fetcher::scheduler::ChunkScheduler;
use crate::telemetry::TelemetryStore;
use axum::body::Body;
use axum::extract::{Path, State};
use axum::http::{header, HeaderMap, HeaderValue, StatusCode};
use axum::response::{IntoResponse, Response};
use axum::routing::{get, post};
use axum::{Json, Router};
use bytes::Bytes;
use futures_util::stream;
use std::net::SocketAddr;
use std::sync::Arc;
use tokio::net::TcpListener;
use tokio_util::sync::CancellationToken;

const STREAM_SLICE_BYTES: usize = 256 * 1024; // 256 KiB 逐块吐给播放器

#[derive(Clone)]
pub struct ServerState {
    pub session_token: String,
    pub scheduler: Arc<ChunkScheduler>,
    pub url_cache: Arc<UrlCache>,
    pub telemetry: Arc<TelemetryStore>,
}

pub async fn start_http_server(
    state: ServerState,
    shutdown: CancellationToken,
) -> std::io::Result<SocketAddr> {
    let listener = TcpListener::bind("127.0.0.1:0").await?;
    let addr = listener.local_addr()?;

    let app = build_router(state);

    tokio::spawn(async move {
        let server = axum::serve(listener, app).with_graceful_shutdown(async move {
            shutdown.cancelled().await;
        });
        if let Err(e) = server.await {
            tracing::error!("local proxy server error: {e}");
        }
    });

    Ok(addr)
}

pub fn build_router(state: ServerState) -> Router {
    Router::new()
        .route(
            "/stream/:token/:media_id",
            get(handle_stream_get).head(handle_stream_head),
        )
        .route(
            "/stream/:token/:media_id/*filename",
            get(handle_stream_get_with_name).head(handle_stream_head_with_name),
        )
        .route("/diagnostics/:token", get(handle_diagnostics))
        .route("/admin/:token/register", post(handle_register))
        .with_state(state)
}

async fn handle_diagnostics(
    State(state): State<ServerState>,
    Path(token): Path<String>,
) -> Response {
    if token != state.session_token {
        return StatusCode::UNAUTHORIZED.into_response();
    }
    Json(state.telemetry.snapshot()).into_response()
}

async fn handle_register(
    State(state): State<ServerState>,
    Path(token): Path<String>,
    Json(req): Json<RegisterMediaRequest>,
) -> Response {
    if token != state.session_token {
        return StatusCode::UNAUTHORIZED.into_response();
    }
    state.telemetry.clear_last_stream_error();
    let media_id = state.url_cache.register(req).await;
    Json(serde_json::json!({ "media_id": media_id })).into_response()
}

async fn handle_stream_head(
    State(state): State<ServerState>,
    Path((token, media_id)): Path<(String, String)>,
) -> Response {
    stream_head_inner(state, token, media_id).await
}

async fn handle_stream_head_with_name(
    State(state): State<ServerState>,
    Path((token, media_id, _filename)): Path<(String, String, String)>,
) -> Response {
    stream_head_inner(state, token, media_id).await
}

async fn stream_head_inner(state: ServerState, token: String, media_id: String) -> Response {
    if token != state.session_token {
        return StatusCode::UNAUTHORIZED.into_response();
    }

    match state.scheduler.resolve_metadata(&media_id).await {
        Ok((file_size, content_type)) => {
            let mut resp = Response::new(Body::empty());
            *resp.status_mut() = StatusCode::OK;
            let headers = resp.headers_mut();
            headers.insert(header::ACCEPT_RANGES, HeaderValue::from_static("bytes"));
            if let Ok(v) = HeaderValue::from_str(&file_size.to_string()) {
                headers.insert(header::CONTENT_LENGTH, v);
            }
            if let Ok(v) = HeaderValue::from_str(&content_type) {
                headers.insert(header::CONTENT_TYPE, v);
            }
            resp
        }
        Err(e) => (StatusCode::BAD_GATEWAY, e.to_string()).into_response(),
    }
}

async fn handle_stream_get(
    State(state): State<ServerState>,
    Path((token, media_id)): Path<(String, String)>,
    req_headers: HeaderMap,
) -> Response {
    stream_get_inner(state, token, media_id, req_headers).await
}

async fn handle_stream_get_with_name(
    State(state): State<ServerState>,
    Path((token, media_id, _filename)): Path<(String, String, String)>,
    req_headers: HeaderMap,
) -> Response {
    stream_get_inner(state, token, media_id, req_headers).await
}

async fn stream_get_inner(
    state: ServerState,
    token: String,
    media_id: String,
    req_headers: HeaderMap,
) -> Response {
    if token != state.session_token {
        return StatusCode::UNAUTHORIZED.into_response();
    }

    let (file_size, content_type) = match state.scheduler.resolve_metadata(&media_id).await {
        Ok(meta) => meta,
        Err(e) => return (StatusCode::BAD_GATEWAY, e.to_string()).into_response(),
    };

    if file_size == 0 {
        return StatusCode::NO_CONTENT.into_response();
    }

    let range_header = req_headers
        .get(header::RANGE)
        .and_then(|v| v.to_str().ok());

    let (start, end, is_partial) = match range_header {
        Some(raw) => match parse_http_range(raw, file_size) {
            Some((s, e)) => (s, e, true),
            None => {
                let mut resp = StatusCode::RANGE_NOT_SATISFIABLE.into_response();
                if let Ok(v) = HeaderValue::from_str(&format!("bytes */{file_size}")) {
                    resp.headers_mut().insert(header::CONTENT_RANGE, v);
                }
                return resp;
            }
        },
        None => (0, file_size - 1, false),
    };

    let content_length = end - start + 1;
    let scheduler = Arc::clone(&state.scheduler);
    let telemetry = Arc::clone(&state.telemetry);
    let chunk_size = scheduler.chunk_size();

    let body_stream = stream::unfold(
        (
            scheduler,
            telemetry,
            media_id,
            file_size,
            start,
            end,
            chunk_size,
            None::<(u64, ChunkHandle)>,
        ),
        |(scheduler, telemetry, media_id, file_size, mut cursor, end, chunk_size, mut current_chunk)| async move {
            loop {
                if cursor > end {
                    return None;
                }

                let chunk_index = cursor / chunk_size;
                let needs_open = !matches!(&current_chunk, Some((idx, _)) if *idx == chunk_index);
                if needs_open {
                    match scheduler
                        .read_chunk_handle(&media_id, chunk_index, file_size)
                        .await
                    {
                        Ok(handle) => {
                            current_chunk = Some((chunk_index, handle));
                        }
                        Err(e) => {
                            let summary = format!(
                                "chunk={chunk_index} cursor={cursor} end={end} size={file_size}: {e}"
                            );
                            telemetry.set_last_stream_error(summary);
                            tracing::error!(media_id, chunk_index, error = %e, "stream read_chunk_handle failed");
                            return Some((
                                Err(std::io::Error::other(e.to_string())),
                                (scheduler, telemetry, media_id, file_size, end + 1, end, chunk_size, None),
                            ));
                        }
                    }
                }

                let chunk_base = chunk_index * chunk_size;
                let offset_in_chunk = (cursor - chunk_base) as usize;
                let remaining_in_req = (end - cursor + 1) as usize;
                let max_take = remaining_in_req.min(STREAM_SLICE_BYTES);

                let slice_res = match current_chunk.as_ref().map(|(_, h)| h) {
                    Some(ChunkHandle::Ready(chunk_bytes)) => {
                        let available = chunk_bytes.len().saturating_sub(offset_in_chunk);
                        if available == 0 {
                            Ok(None)
                        } else {
                            let take = available.min(max_take);
                            Ok(Some(chunk_bytes.slice(offset_in_chunk..offset_in_chunk + take)))
                        }
                    }
                    Some(ChunkHandle::Streaming(buf)) => {
                        buf.read_at(offset_in_chunk, max_take).await
                    }
                    None => Ok(None),
                };

                match slice_res {
                    Ok(Some(slice)) if !slice.is_empty() => {
                        cursor += slice.len() as u64;
                        return Some((
                            Ok::<Bytes, std::io::Error>(slice),
                            (scheduler, telemetry, media_id, file_size, cursor, end, chunk_size, current_chunk),
                        ));
                    }
                    Ok(Some(_)) => continue,
                    Ok(None) => {
                        // 当前分片已完整吐完，推进到下一个分片边界（若仍未到 end 则继续循环）
                        let next_chunk_base = (chunk_index + 1).saturating_mul(chunk_size);
                        if cursor >= next_chunk_base {
                            let summary = format!(
                                "short_chunk chunk={chunk_index} off={offset_in_chunk} cursor={cursor} size={file_size}"
                            );
                            telemetry.set_last_stream_error(summary);
                            return None;
                        }
                        if next_chunk_base <= end && cursor < file_size {
                            let summary = format!(
                                "short_chunk chunk={chunk_index} off={offset_in_chunk} cursor={cursor} size={file_size}"
                            );
                            telemetry.set_last_stream_error(summary);
                            return None;
                        }
                        return None;
                    }
                    Err(msg) => {
                        let summary = format!(
                            "chunk={chunk_index} cursor={cursor} end={end} size={file_size}: {msg}"
                        );
                        telemetry.set_last_stream_error(summary);
                        tracing::error!(media_id, chunk_index, error = %msg, "stream chunk failed mid-transfer");
                        return Some((
                            Err(std::io::Error::other(msg)),
                            (scheduler, telemetry, media_id, file_size, end + 1, end, chunk_size, None),
                        ));
                    }
                }
            }
        },
    );

    let mut resp = Response::new(Body::from_stream(body_stream));
    *resp.status_mut() = if is_partial {
        StatusCode::PARTIAL_CONTENT
    } else {
        StatusCode::OK
    };

    let headers = resp.headers_mut();
    headers.insert(header::ACCEPT_RANGES, HeaderValue::from_static("bytes"));
    // 对本地流媒体响应显式关闭 keep-alive，避免客户端（如 Android DefaultHttpDataSource）
    // 在切集或尾寻址后复用半开连接触发无 message 的 EOFException。
    headers.insert(header::CONNECTION, HeaderValue::from_static("close"));
    if let Ok(v) = HeaderValue::from_str(&content_length.to_string()) {
        headers.insert(header::CONTENT_LENGTH, v);
    }
    if let Ok(v) = HeaderValue::from_str(&content_type) {
        headers.insert(header::CONTENT_TYPE, v);
    }
    if is_partial {
        if let Ok(v) = HeaderValue::from_str(&format!("bytes {start}-{end}/{file_size}")) {
            headers.insert(header::CONTENT_RANGE, v);
        }
    }

    resp
}

/// 解析标准 HTTP `Range: bytes=...` 请求头（支持 `N-`、`N-M`、`-N`）。
pub fn parse_http_range(raw: &str, file_size: u64) -> Option<(u64, u64)> {
    let spec = raw.trim().strip_prefix("bytes=")?;
    let first = spec.split(',').next()?.trim();
    let (start_str, end_str) = first.split_once('-')?;

    if start_str.is_empty() {
        // suffix range: bytes=-500
        let suffix: u64 = end_str.parse().ok()?;
        if suffix == 0 {
            return None;
        }
        let start = file_size.saturating_sub(suffix);
        return Some((start, file_size - 1));
    }

    let start: u64 = start_str.parse().ok()?;
    if start >= file_size {
        return None;
    }

    let end = if end_str.is_empty() {
        file_size - 1
    } else {
        end_str.parse::<u64>().ok()?.min(file_size - 1)
    };

    if start > end {
        return None;
    }

    Some((start, end))
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn parse_standard_ranges() {
        assert_eq!(parse_http_range("bytes=0-", 1000), Some((0, 999)));
        assert_eq!(parse_http_range("bytes=100-199", 1000), Some((100, 199)));
        assert_eq!(parse_http_range("bytes=-200", 1000), Some((800, 999)));
        assert_eq!(parse_http_range("bytes=1000-", 1000), None);
    }

    #[tokio::test]
    async fn stream_route_accepts_filename_suffix() {
        use crate::cache::chunk_pool::ChunkPool;
        use crate::config::{MediaSourceSpec, ProxyConfig, RegisterMediaRequest};
        use crate::fetcher::connector::{build_cdn_client, build_openlist_client};
        use crate::openlist::OpenListResolver;
        use tokio::io::{AsyncReadExt, AsyncWriteExt};
        use tokio::net::TcpListener;

        let listener = TcpListener::bind("127.0.0.1:0").await.unwrap();
        let upstream_addr = listener.local_addr().unwrap();
        tokio::spawn(async move {
            while let Ok((mut sock, _)) = listener.accept().await {
                tokio::spawn(async move {
                    let mut buf = [0u8; 1024];
                    let _ = sock.read(&mut buf).await;
                    let resp = "HTTP/1.1 206 Partial Content\r\nContent-Length: 4\r\nContent-Range: bytes 0-3/4\r\nConnection: close\r\n\r\nMKV!";
                    let _ = sock.write_all(resp.as_bytes()).await;
                    let _ = sock.shutdown().await;
                });
            }
        });

        let config = ProxyConfig {
            chunk_size_bytes: 1024,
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
            chunk_pool,
            telemetry.clone(),
        ));

        let shutdown = CancellationToken::new();
        let state = ServerState {
            session_token: "tok123".into(),
            scheduler,
            url_cache: Arc::clone(&url_cache),
            telemetry,
        };
        let proxy_addr = start_http_server(state, shutdown.clone()).await.unwrap();

        let media_id = url_cache
            .register(RegisterMediaRequest {
                media_id: Some("m1".into()),
                source: MediaSourceSpec::DirectUrl {
                    url: format!("http://{upstream_addr}/test.mkv"),
                },
                file_name: Some("American Psycho (2000).mkv".into()),
                known_size: Some(4),
                content_type: Some("video/x-matroska".into()),
                bypass_system_proxy: Some(true),
            })
            .await;

        let url = format!("http://{proxy_addr}/stream/tok123/{media_id}/American%20Psycho%20(2000).mkv");
        let resp = reqwest::Client::new().get(&url).send().await.unwrap();
        assert_eq!(resp.status(), StatusCode::OK);
        assert_eq!(
            resp.headers()
                .get(header::CONNECTION)
                .and_then(|v| v.to_str().ok()),
            Some("close")
        );
        assert_eq!(resp.bytes().await.unwrap().as_ref(), b"MKV!");
        shutdown.cancel();
    }

    #[tokio::test]
    async fn full_pool_tail_split_and_episode_switch_never_truncates() {
        use crate::cache::chunk_pool::ChunkPool;
        use crate::config::{MediaSourceSpec, ProxyConfig, RegisterMediaRequest};
        use crate::fetcher::connector::{build_cdn_client, build_openlist_client};
        use crate::openlist::OpenListResolver;
        use tokio::io::{AsyncReadExt, AsyncWriteExt};
        use tokio::net::TcpListener;

        let chunk_size = 1024usize;
        let total_chunks = 18usize; // 大于 16 片缓存池上限
        let ep_size = chunk_size * total_chunks + 321; // 非整片对齐，覆盖尾片 + tail_split
        let ep1_data: Vec<u8> = (0..ep_size).map(|i| ((i * 31 + 7) & 0xFF) as u8).collect();
        let ep2_data: Vec<u8> = (0..ep_size).map(|i| ((i * 17 + 53) & 0xFF) as u8).collect();
        let ep1_srv = Arc::new(ep1_data.clone());
        let ep2_srv = Arc::new(ep2_data.clone());

        let listener = TcpListener::bind("127.0.0.1:0").await.unwrap();
        let upstream_addr = listener.local_addr().unwrap();
        tokio::spawn(async move {
            while let Ok((mut sock, _)) = listener.accept().await {
                let d1 = Arc::clone(&ep1_srv);
                let d2 = Arc::clone(&ep2_srv);
                tokio::spawn(async move {
                    let mut buf = [0u8; 4096];
                    let n = sock.read(&mut buf).await.unwrap_or(0);
                    let req = String::from_utf8_lossy(&buf[..n]);
                    let data = if req.contains("/ep2.mkv") { d2 } else { d1 };
                    let mut start = 0usize;
                    let mut end = data.len() - 1;
                    for line in req.lines() {
                        if let Some(v) = line.strip_prefix("range: bytes=").or_else(|| line.strip_prefix("Range: bytes=")) {
                            if let Some((s, e)) = v.trim().split_once('-') {
                                start = s.parse().unwrap_or(0);
                                end = e.parse().unwrap_or(data.len() - 1).min(data.len() - 1);
                            }
                        }
                    }
                    let slice = &data[start..=end];
                    let header = format!(
                        "HTTP/1.1 206 Partial Content\r\nContent-Length: {}\r\nContent-Range: bytes {start}-{end}/{}\r\nConnection: close\r\n\r\n",
                        slice.len(),
                        data.len()
                    );
                    let _ = sock.write_all(header.as_bytes()).await;
                    let _ = sock.write_all(slice).await;
                    let _ = sock.shutdown().await;
                });
            }
        });

        let config = ProxyConfig {
            chunk_size_bytes: chunk_size as u64,
            max_cache_bytes: chunk_size * 16,
            prefetch_concurrency: 3,
            eof_guard_bytes: 64,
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
            chunk_pool,
            telemetry.clone(),
        ));

        let shutdown = CancellationToken::new();
        let state = ServerState {
            session_token: "tok123".into(),
            scheduler,
            url_cache: Arc::clone(&url_cache),
            telemetry: Arc::clone(&telemetry),
        };
        let proxy_addr = start_http_server(state, shutdown.clone()).await.unwrap();
        let client = reqwest::Client::new();

        // 注册并完整读取 ep1（含 tail_split 尾片，占满 16 片缓存池）
        let id1 = url_cache
            .register(RegisterMediaRequest {
                media_id: Some("ep1".into()),
                source: MediaSourceSpec::DirectUrl {
                    url: format!("http://{upstream_addr}/ep1.mkv"),
                },
                file_name: Some("ep1.mkv".into()),
                known_size: Some(ep1_data.len() as u64),
                content_type: Some("video/x-matroska".into()),
                bypass_system_proxy: Some(true),
            })
            .await;
        let url1 = format!("http://{proxy_addr}/stream/tok123/{id1}/ep1.mkv");
        let got1 = client.get(&url1).send().await.unwrap().bytes().await.unwrap();
        assert_eq!(got1.as_ref(), ep1_data.as_slice());

        // 模拟尾寻址读最后 400 字节
        let tail_start = ep1_data.len() - 400;
        let tail1 = client
            .get(&url1)
            .header(header::RANGE, format!("bytes={tail_start}-"))
            .send()
            .await
            .unwrap()
            .bytes()
            .await
            .unwrap();
        assert_eq!(tail1.as_ref(), &ep1_data[tail_start..]);

        // 切换到 ep2（池已满 16 片），完整读取并校验零截断、零代理报错
        let id2 = url_cache
            .register(RegisterMediaRequest {
                media_id: Some("ep2".into()),
                source: MediaSourceSpec::DirectUrl {
                    url: format!("http://{upstream_addr}/ep2.mkv"),
                },
                file_name: Some("ep2.mkv".into()),
                known_size: Some(ep2_data.len() as u64),
                content_type: Some("video/x-matroska".into()),
                bypass_system_proxy: Some(true),
            })
            .await;
        let url2 = format!("http://{proxy_addr}/stream/tok123/{id2}/ep2.mkv");
        let got2 = client.get(&url2).send().await.unwrap().bytes().await.unwrap();
        assert_eq!(got2.as_ref(), ep2_data.as_slice());
        assert!(telemetry.snapshot().last_stream_error.is_empty());

        shutdown.cancel();
    }
}
