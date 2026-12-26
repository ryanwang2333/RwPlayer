//! 302 直链本地缓存与 SingleFlight 静默续期状态机。

use crate::config::{MediaSourceSpec, ProxyConfig, RegisterMediaRequest};
use crate::error::{ProxyError, ProxyResult};
use crate::openlist::{now_epoch_secs, OpenListResolver, ResolvedMedia};
use crate::telemetry::TelemetryStore;
use std::collections::HashMap;
use std::sync::Arc;
use tokio::sync::{Mutex, RwLock};

#[derive(Debug, Clone)]
pub struct RegisteredMedia {
    pub media_id: String,
    pub source: MediaSourceSpec,
    pub file_name: Option<String>,
    pub known_size: Option<u64>,
    pub content_type: Option<String>,
    pub bypass_system_proxy: Option<bool>,
}

pub struct UrlCache {
    resolver: Arc<OpenListResolver>,
    config: ProxyConfig,
    telemetry: Arc<TelemetryStore>,
    registry: RwLock<HashMap<String, RegisteredMedia>>,
    resolved: RwLock<HashMap<String, ResolvedMedia>>,
    refresh_locks: RwLock<HashMap<String, Arc<Mutex<()>>>>,
}

impl UrlCache {
    pub fn new(
        resolver: Arc<OpenListResolver>,
        config: ProxyConfig,
        telemetry: Arc<TelemetryStore>,
    ) -> Self {
        Self {
            resolver,
            config,
            telemetry,
            registry: RwLock::new(HashMap::new()),
            resolved: RwLock::new(HashMap::new()),
            refresh_locks: RwLock::new(HashMap::new()),
        }
    }

    pub async fn register(&self, req: RegisterMediaRequest) -> String {
        let media_id = req
            .media_id
            .filter(|s| !s.is_empty())
            .unwrap_or_else(|| uuid::Uuid::new_v4().to_string());
        let file_name = extract_file_name(req.file_name.as_deref(), &req.source);

        let item = RegisteredMedia {
            media_id: media_id.clone(),
            source: req.source,
            file_name,
            known_size: req.known_size,
            content_type: req.content_type,
            bypass_system_proxy: req.bypass_system_proxy,
        };

        self.registry.write().await.insert(media_id.clone(), item);
        self.resolved.write().await.remove(&media_id);
        media_id
    }

    pub async fn file_name(&self, media_id: &str) -> Option<String> {
        self.registry
            .read()
            .await
            .get(media_id)
            .and_then(|item| item.file_name.clone())
    }

    /// 获取有效直链（若缓存命中且未临近过期则 0 RTT 直接返回；否则 SingleFlight 回源刷新）。
    pub async fn get_or_resolve(&self, media_id: &str) -> ProxyResult<ResolvedMedia> {
        if let Some(cached) = self.get_valid_cached(media_id).await {
            return Ok(cached);
        }

        let lock = self.get_refresh_lock(media_id).await;
        let _guard = lock.lock().await;

        // 双重检查：等待锁期间其他 Worker 可能已完成刷新
        if let Some(cached) = self.get_valid_cached(media_id).await {
            return Ok(cached);
        }

        self.refresh_locked(media_id).await
    }

    /// 当某个 Worker 遇到 401/403/410 时调用：仅当当前缓存仍是失败的那条 URL 时才触发刷新。
    pub async fn refresh_after_expiry(
        &self,
        media_id: &str,
        failed_url: &str,
    ) -> ProxyResult<ResolvedMedia> {
        let lock = self.get_refresh_lock(media_id).await;
        let _guard = lock.lock().await;

        if let Some(current) = self.resolved.read().await.get(media_id).cloned() {
            if current.direct_url != failed_url && !self.is_expiring(&current) {
                return Ok(current);
            }
        }

        self.refresh_locked(media_id).await
    }

    async fn refresh_locked(&self, media_id: &str) -> ProxyResult<ResolvedMedia> {
        let reg = self
            .registry
            .read()
            .await
            .get(media_id)
            .cloned()
            .ok_or_else(|| ProxyError::MediaNotFound(media_id.to_string()))?;

        let resolved = self
            .resolver
            .resolve(
                &reg.source,
                reg.known_size,
                reg.content_type.as_deref(),
                reg.bypass_system_proxy,
            )
            .await?;

        self.telemetry.record_url_refresh(resolved.expires_epoch_secs);
        self.resolved
            .write()
            .await
            .insert(media_id.to_string(), resolved.clone());

        Ok(resolved)
    }

    async fn get_valid_cached(&self, media_id: &str) -> Option<ResolvedMedia> {
        let guard = self.resolved.read().await;
        guard
            .get(media_id)
            .filter(|entry| !self.is_expiring(entry))
            .cloned()
    }

    fn is_expiring(&self, entry: &ResolvedMedia) -> bool {
        let now = now_epoch_secs();
        entry.expires_epoch_secs - now <= self.config.url_refresh_margin_secs as i64
    }

    async fn get_refresh_lock(&self, media_id: &str) -> Arc<Mutex<()>> {
        if let Some(lock) = self.refresh_locks.read().await.get(media_id) {
            return Arc::clone(lock);
        }
        let mut guard = self.refresh_locks.write().await;
        Arc::clone(
            guard
                .entry(media_id.to_string())
                .or_insert_with(|| Arc::new(Mutex::new(()))),
        )
    }
}

pub fn extract_file_name(explicit: Option<&str>, source: &MediaSourceSpec) -> Option<String> {
    let clean = |raw: &str| -> Option<String> {
        let last = raw
            .trim()
            .split(['/', '\\'])
            .filter(|s| !s.is_empty())
            .next_back()?;
        if last.is_empty() {
            None
        } else {
            Some(last.to_string())
        }
    };

    if let Some(name) = explicit.and_then(clean) {
        return Some(name);
    }

    match source {
        MediaSourceSpec::OpenlistApi { file_path, .. } => clean(file_path),
        MediaSourceSpec::Webdav { url, .. } | MediaSourceSpec::DirectUrl { url } => {
            if let Ok(parsed) = url::Url::parse(url) {
                parsed.path_segments().and_then(|segs| {
                    segs.filter(|s| !s.is_empty())
                        .next_back()
                        .map(|s| s.to_string())
                })
            } else {
                clean(url)
            }
        }
    }
}
