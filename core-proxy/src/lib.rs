//! RW Player 本地嵌入式分片代理内核与 C-ABI FFI 导出层。

pub mod cache;
pub mod config;
pub mod error;
pub mod fetcher;
pub mod openlist;
pub mod server;
pub mod telemetry;

#[cfg(target_os = "android")]
pub mod android_jni;

use crate::cache::chunk_pool::ChunkPool;
use crate::cache::url_cache::UrlCache;
use crate::config::{ProxyConfig, RegisterMediaRequest};
use crate::error::ProxyResult;
use crate::fetcher::connector::ClientPool;
use crate::fetcher::scheduler::ChunkScheduler;
use crate::openlist::OpenListResolver;
use crate::server::{start_http_server, ServerState};
use crate::telemetry::{DiagnosticsSnapshot, TelemetryStore};
use std::ffi::{CStr, CString};
use std::net::SocketAddr;
use std::os::raw::c_char;
use std::sync::{Arc, Mutex, OnceLock};
use tokio::runtime::Runtime;
use tokio_util::sync::CancellationToken;

pub struct ProxyEngine {
    pub addr: SocketAddr,
    pub session_token: String,
    pub url_cache: Arc<UrlCache>,
    pub telemetry: Arc<TelemetryStore>,
    client_pool: Arc<ClientPool>,
    shutdown: CancellationToken,
}

impl ProxyEngine {
    pub async fn start(config: ProxyConfig) -> ProxyResult<Self> {
        let telemetry = Arc::new(TelemetryStore::new());
        let client_pool = Arc::new(ClientPool::new(config.clone(), Arc::clone(&telemetry))?);

        let resolver = Arc::new(OpenListResolver::new_with_pool(
            Arc::clone(&client_pool),
            config.clone(),
        ));
        let url_cache = Arc::new(UrlCache::new(
            resolver,
            config.clone(),
            Arc::clone(&telemetry),
        ));
        let chunk_pool = Arc::new(ChunkPool::new(config.max_cache_bytes, Arc::clone(&telemetry)));
        let scheduler = Arc::new(ChunkScheduler::new_with_pool(
            config,
            Arc::clone(&client_pool),
            Arc::clone(&url_cache),
            chunk_pool,
            Arc::clone(&telemetry),
        ));

        let session_token = uuid::Uuid::new_v4().simple().to_string();
        let shutdown = CancellationToken::new();

        let state = ServerState {
            session_token: session_token.clone(),
            scheduler,
            url_cache: Arc::clone(&url_cache),
            telemetry: Arc::clone(&telemetry),
        };

        let addr = start_http_server(state, shutdown.clone()).await?;

        Ok(Self {
            addr,
            session_token,
            url_cache,
            telemetry,
            client_pool,
            shutdown,
        })
    }

    pub fn reset_network(&self) -> ProxyResult<()> {
        self.client_pool.reset()
    }

    pub async fn register_media(&self, req: RegisterMediaRequest) -> String {
        self.telemetry.clear_last_stream_error();
        let media_id = self.url_cache.register(req).await;
        let file_name = self.url_cache.file_name(&media_id).await;
        self.stream_url_with_name(&media_id, file_name.as_deref())
    }

    pub fn stream_url(&self, media_id: &str) -> String {
        self.stream_url_with_name(media_id, None)
    }

    pub fn stream_url_with_name(&self, media_id: &str, file_name: Option<&str>) -> String {
        let base = format!(
            "{}://{}/stream/{}/{}",
            "http", self.addr, self.session_token, media_id
        );
        let Some(clean_name) = file_name
            .and_then(|raw| raw.trim().split(['/', '\\']).filter(|s| !s.is_empty()).next_back())
        else {
            return base;
        };

        if let Ok(mut parsed) = url::Url::parse(&base) {
            if let Ok(mut segs) = parsed.path_segments_mut() {
                segs.push(clean_name);
            }
            return parsed.to_string();
        }
        base
    }

    pub fn diagnostics_url(&self) -> String {
        format!(
            "{}://{}/diagnostics/{}",
            "http", self.addr, self.session_token
        )
    }

    pub fn diagnostics(&self) -> DiagnosticsSnapshot {
        self.telemetry.snapshot()
    }

    pub fn stop(&self) {
        self.shutdown.cancel();
    }
}

// ======================= C-ABI FFI 导出 =======================

static GLOBAL_RT: OnceLock<Runtime> = OnceLock::new();
static GLOBAL_ENGINE: OnceLock<Mutex<Option<ProxyEngine>>> = OnceLock::new();

fn runtime() -> &'static Runtime {
    GLOBAL_RT.get_or_init(|| {
        let mut builder = tokio::runtime::Builder::new_multi_thread();
        #[cfg(target_os = "android")]
        {
            builder.worker_threads(2).max_blocking_threads(8);
        }
        builder
            .enable_all()
            .build()
            .expect("failed to build tokio runtime")
    })
}

fn engine_slot() -> &'static Mutex<Option<ProxyEngine>> {
    GLOBAL_ENGINE.get_or_init(|| Mutex::new(None))
}

fn to_c_string(s: String) -> *mut c_char {
    CString::new(s)
        .unwrap_or_else(|_| CString::new("{}").unwrap())
        .into_raw()
}

/// 供 C FFI 与 Android JNI 共用的安全启动逻辑（JSON 入参 / JSON 出参）。
pub fn proxy_start_json(config_json: &str) -> String {
    let trimmed = config_json.trim();
    let cfg: ProxyConfig = if trimmed.is_empty() {
        ProxyConfig::default()
    } else {
        match serde_json::from_str(trimmed) {
            Ok(c) => c,
            Err(e) => {
                return serde_json::json!({ "ok": false, "error": e.to_string() }).to_string();
            }
        }
    };

    match runtime().block_on(ProxyEngine::start(cfg)) {
        Ok(engine) => {
            let port = engine.addr.port();
            let token = engine.session_token.clone();
            if let Ok(mut guard) = engine_slot().lock() {
                if let Some(old) = guard.take() {
                    old.stop();
                }
                *guard = Some(engine);
            }
            serde_json::json!({ "ok": true, "port": port, "token": token }).to_string()
        }
        Err(e) => serde_json::json!({ "ok": false, "error": e.to_string() }).to_string(),
    }
}

/// 供 C FFI 与 Android JNI 共用的媒体注册逻辑。
pub fn proxy_register_media_json(meta_json: &str) -> String {
    let req: RegisterMediaRequest = match serde_json::from_str(meta_json) {
        Ok(r) => r,
        Err(e) => {
            return serde_json::json!({ "ok": false, "error": e.to_string() }).to_string();
        }
    };

    let guard = match engine_slot().lock() {
        Ok(g) => g,
        Err(_) => {
            return serde_json::json!({ "ok": false, "error": "engine lock poisoned" }).to_string();
        }
    };

    let Some(engine) = guard.as_ref() else {
        return serde_json::json!({ "ok": false, "error": "proxy not started" }).to_string();
    };

    let stream_url = runtime().block_on(engine.register_media(req));
    serde_json::json!({ "ok": true, "stream_url": stream_url }).to_string()
}

/// 查询当前本地代理是否在运行。
pub fn proxy_is_running() -> bool {
    engine_slot()
        .lock()
        .ok()
        .and_then(|g| g.as_ref().map(|_| true))
        .unwrap_or(false)
}

/// 查询当前本地代理监听端口（未运行返回 0）。
pub fn proxy_port() -> u16 {
    engine_slot()
        .lock()
        .ok()
        .and_then(|g| g.as_ref().map(|e| e.addr.port()))
        .unwrap_or(0)
}

/// 查询代理运行状态 JSON。
pub fn proxy_status_json() -> String {
    if let Ok(guard) = engine_slot().lock() {
        if let Some(engine) = guard.as_ref() {
            return serde_json::json!({
                "running": true,
                "port": engine.addr.port(),
                "token": engine.session_token,
            })
            .to_string();
        }
    }
    serde_json::json!({
        "running": false,
        "port": 0,
        "token": "",
    })
    .to_string()
}

/// 获取诊断快照 JSON。
pub fn proxy_diagnostics_json() -> String {
    if let Ok(guard) = engine_slot().lock() {
        if let Some(engine) = guard.as_ref() {
            let snap = engine.diagnostics();
            if let Ok(json) = serde_json::to_string(&snap) {
                return json;
            }
        }
    }
    "{}".to_string()
}

/// 基础健康检查：校验引擎已启动且本地 127.0.0.1 监听端口可达。
pub fn proxy_health_json() -> String {
    let info = engine_slot().lock().ok().and_then(|g| {
        g.as_ref()
            .map(|e| (e.addr, e.session_token.clone(), e.diagnostics()))
    });

    let Some((addr, _token, diag)) = info else {
        return serde_json::json!({
            "ok": false,
            "running": false,
            "port": 0,
            "error": "proxy not started",
        })
        .to_string();
    };

    let tcp_ok = std::net::TcpStream::connect_timeout(&addr, std::time::Duration::from_millis(800))
        .is_ok();
    serde_json::json!({
        "ok": tcp_ok,
        "running": true,
        "port": addr.port(),
        "tcpReachable": tcp_ok,
        "diagnostics": diag,
    })
    .to_string()
}

/// 原子重建连接池。
pub fn proxy_reset_network() {
    if let Ok(guard) = engine_slot().lock() {
        if let Some(engine) = guard.as_ref() {
            if let Err(e) = engine.reset_network() {
                tracing::warn!(error = %e, "rw_proxy_reset_network failed");
            }
        }
    }
}

/// 停止本地代理并释放端口。
pub fn proxy_stop() {
    if let Ok(mut guard) = engine_slot().lock() {
        if let Some(engine) = guard.take() {
            engine.stop();
        }
    }
}

/// 启动本地分片代理，返回 JSON：`{"ok":true,"port":12345,"token":"..."}` 或 `{"ok":false,"error":"..."}`。
#[no_mangle]
pub unsafe extern "C" fn rw_proxy_start(config_json: *const c_char) -> *mut c_char {
    let input = if config_json.is_null() {
        ""
    } else {
        match CStr::from_ptr(config_json).to_str() {
            Ok(s) => s,
            Err(_) => "",
        }
    };
    to_c_string(proxy_start_json(input))
}

/// 注册待播放媒体，返回 JSON：`{"ok":true,"stream_url":"..."}`。
#[no_mangle]
pub unsafe extern "C" fn rw_proxy_register_media(meta_json: *const c_char) -> *mut c_char {
    if meta_json.is_null() {
        return to_c_string(
            serde_json::json!({ "ok": false, "error": "null meta_json" }).to_string(),
        );
    }
    let raw = match CStr::from_ptr(meta_json).to_str() {
        Ok(s) => s,
        Err(e) => {
            return to_c_string(
                serde_json::json!({ "ok": false, "error": e.to_string() }).to_string(),
            );
        }
    };
    to_c_string(proxy_register_media_json(raw))
}

/// 获取实时诊断快照 JSON。
#[no_mangle]
pub extern "C" fn rw_proxy_get_diagnostics() -> *mut c_char {
    to_c_string(proxy_diagnostics_json())
}

/// 切网或 STR 休眠唤醒后原子重建内部 HTTP 连接池并清空 DNS 缓存，防止半开连接假死。
#[no_mangle]
pub extern "C" fn rw_proxy_reset_network() {
    proxy_reset_network();
}

/// 停止本地分片代理并释放端口。
#[no_mangle]
pub extern "C" fn rw_proxy_stop() {
    proxy_stop();
}

/// 释放 FFI 返回的 C 字符串内存。
#[no_mangle]
pub unsafe extern "C" fn rw_proxy_free_string(ptr: *mut c_char) {
    if !ptr.is_null() {
        let _ = CString::from_raw(ptr);
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn test_proxy_json_lifecycle_and_health() {
        proxy_stop();
        assert!(!proxy_is_running());
        assert_eq!(proxy_port(), 0);

        let stopped_health: serde_json::Value =
            serde_json::from_str(&proxy_health_json()).expect("valid json");
        assert_eq!(stopped_health["ok"], false);
        assert_eq!(stopped_health["running"], false);

        let bad_cfg: serde_json::Value =
            serde_json::from_str(&proxy_start_json("{not-json")).expect("valid json");
        assert_eq!(bad_cfg["ok"], false);

        let start_cfg = serde_json::json!({
            "chunk_size_bytes": 16 * 1024 * 1024,
            "max_cache_bytes": 64 * 1024 * 1024,
        })
        .to_string();
        let started: serde_json::Value =
            serde_json::from_str(&proxy_start_json(&start_cfg)).expect("valid json");
        assert_eq!(started["ok"], true);
        let port = started["port"].as_u64().expect("port number") as u16;
        assert!(port > 0);
        assert!(proxy_is_running());
        assert_eq!(proxy_port(), port);

        let status: serde_json::Value =
            serde_json::from_str(&proxy_status_json()).expect("valid json");
        assert_eq!(status["running"], true);
        assert_eq!(status["port"], port as u64);

        let health: serde_json::Value =
            serde_json::from_str(&proxy_health_json()).expect("valid json");
        assert_eq!(health["ok"], true);
        assert_eq!(health["tcpReachable"], true);

        let reg: serde_json::Value = serde_json::from_str(&proxy_register_media_json(
            r#"{"source":{"mode":"direct_url","url":"https://example.com/a.mkv"},"file_name":"a.mkv"}"#,
        ))
        .expect("valid json");
        assert_eq!(reg["ok"], true);
        let stream_url = reg["stream_url"].as_str().unwrap_or_default();
        assert!(stream_url.starts_with(&format!("http://127.0.0.1:{port}/stream/")));

        proxy_stop();
        assert!(!proxy_is_running());
        assert_eq!(proxy_port(), 0);
    }
}
