//! RW Player 本地嵌入式分片代理内核与 C-ABI FFI 导出层。

pub mod cache;
pub mod config;
pub mod error;
pub mod fetcher;
pub mod openlist;
pub mod server;
pub mod telemetry;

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

/// 启动本地分片代理，返回 JSON：`{"ok":true,"port":12345,"token":"..."}` 或 `{"ok":false,"error":"..."}`。
#[no_mangle]
pub unsafe extern "C" fn rw_proxy_start(config_json: *const c_char) -> *mut c_char {
    let cfg: ProxyConfig = if config_json.is_null() {
        ProxyConfig::default()
    } else {
        match CStr::from_ptr(config_json).to_str() {
            Ok(s) if !s.trim().is_empty() => match serde_json::from_str(s) {
                Ok(c) => c,
                Err(e) => {
                    return to_c_string(
                        serde_json::json!({ "ok": false, "error": e.to_string() }).to_string(),
                    );
                }
            },
            _ => ProxyConfig::default(),
        }
    };

    let res = runtime().block_on(ProxyEngine::start(cfg));
    match res {
        Ok(engine) => {
            let port = engine.addr.port();
            let token = engine.session_token.clone();
            if let Ok(mut guard) = engine_slot().lock() {
                if let Some(old) = guard.take() {
                    old.stop();
                }
                *guard = Some(engine);
            }
            to_c_string(
                serde_json::json!({ "ok": true, "port": port, "token": token }).to_string(),
            )
        }
        Err(e) => {
            to_c_string(serde_json::json!({ "ok": false, "error": e.to_string() }).to_string())
        }
    }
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
    let req: RegisterMediaRequest = match serde_json::from_str(raw) {
        Ok(r) => r,
        Err(e) => {
            return to_c_string(
                serde_json::json!({ "ok": false, "error": e.to_string() }).to_string(),
            );
        }
    };

    let guard = match engine_slot().lock() {
        Ok(g) => g,
        Err(_) => {
            return to_c_string(
                serde_json::json!({ "ok": false, "error": "engine lock poisoned" }).to_string(),
            );
        }
    };

    let Some(engine) = guard.as_ref() else {
        return to_c_string(
            serde_json::json!({ "ok": false, "error": "proxy not started" }).to_string(),
        );
    };

    let stream_url = runtime().block_on(engine.register_media(req));
    to_c_string(serde_json::json!({ "ok": true, "stream_url": stream_url }).to_string())
}

/// 获取实时诊断快照 JSON。
#[no_mangle]
pub extern "C" fn rw_proxy_get_diagnostics() -> *mut c_char {
    if let Ok(guard) = engine_slot().lock() {
        if let Some(engine) = guard.as_ref() {
            let snap = engine.diagnostics();
            if let Ok(json) = serde_json::to_string(&snap) {
                return to_c_string(json);
            }
        }
    }
    to_c_string("{}".to_string())
}

/// 切网或 STR 休眠唤醒后原子重建内部 HTTP 连接池并清空 DNS 缓存，防止半开连接假死。
#[no_mangle]
pub extern "C" fn rw_proxy_reset_network() {
    if let Ok(guard) = engine_slot().lock() {
        if let Some(engine) = guard.as_ref() {
            if let Err(e) = engine.reset_network() {
                tracing::warn!(error = %e, "rw_proxy_reset_network failed");
            }
        }
    }
}

/// 停止本地分片代理并释放端口。
#[no_mangle]
pub extern "C" fn rw_proxy_stop() {
    if let Ok(mut guard) = engine_slot().lock() {
        if let Some(engine) = guard.take() {
            engine.stop();
        }
    }
}

/// 释放 FFI 返回的 C 字符串内存。
#[no_mangle]
pub unsafe extern "C" fn rw_proxy_free_string(ptr: *mut c_char) {
    if !ptr.is_null() {
        let _ = CString::from_raw(ptr);
    }
}
