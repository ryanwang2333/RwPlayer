//! OpenList 原生 API (/api/fs/get) 与 WebDAV 302 直链解析器。

use crate::config::{MediaSourceSpec, ProxyConfig};
use crate::error::{ProxyError, ProxyResult};
use crate::fetcher::connector::{
    build_clean_cdn_headers, resolve_redirects_clean, should_bypass_system_proxy, ClientPool,
};
use base64::Engine as _;
use reqwest::header::{AUTHORIZATION, CONTENT_RANGE, CONTENT_TYPE, LOCATION, RANGE, USER_AGENT};
use reqwest::Client;
use serde::Deserialize;
use std::sync::Arc;
use std::time::{SystemTime, UNIX_EPOCH};
use url::Url;

#[derive(Debug, Clone)]
pub struct ResolvedMedia {
    pub direct_url: String,
    pub file_size: u64,
    pub content_type: String,
    pub expires_epoch_secs: i64,
    pub bypass_system_proxy: bool,
}

#[derive(Debug, Deserialize)]
struct OpenListEnvelope<T> {
    code: i32,
    message: String,
    data: Option<T>,
}

#[derive(Debug, Deserialize)]
struct OpenListLoginData {
    token: String,
}

#[derive(Debug, Deserialize)]
struct OpenListFsGetData {
    #[serde(default)]
    name: String,
    #[serde(default)]
    size: u64,
    #[serde(default)]
    raw_url: String,
}

pub struct OpenListResolver {
    client_pool: Option<Arc<ClientPool>>,
    openlist_client: Client,
    direct_cdn_client: Client,
    proxied_cdn_client: Client,
    config: ProxyConfig,
}

impl OpenListResolver {
    pub fn new(
        openlist_client: Client,
        direct_cdn_client: Client,
        proxied_cdn_client: Client,
        config: ProxyConfig,
    ) -> Self {
        Self {
            client_pool: None,
            openlist_client,
            direct_cdn_client,
            proxied_cdn_client,
            config,
        }
    }

    pub fn new_with_pool(client_pool: Arc<ClientPool>, config: ProxyConfig) -> Self {
        let openlist_client = client_pool.openlist_client();
        let direct_cdn_client = client_pool.cdn_client(true);
        let proxied_cdn_client = client_pool.cdn_client(false);
        Self {
            client_pool: Some(client_pool),
            openlist_client,
            direct_cdn_client,
            proxied_cdn_client,
            config,
        }
    }

    fn current_openlist_client(&self) -> Client {
        self.client_pool
            .as_ref()
            .map(|p| p.openlist_client())
            .unwrap_or_else(|| self.openlist_client.clone())
    }

    fn pick_cdn_client(&self, url: &str, bypass_override: Option<bool>) -> (Client, bool) {
        let bypass = should_bypass_system_proxy(url, bypass_override);
        let client = self
            .client_pool
            .as_ref()
            .map(|p| p.cdn_client(bypass))
            .unwrap_or_else(|| {
                if bypass {
                    self.direct_cdn_client.clone()
                } else {
                    self.proxied_cdn_client.clone()
                }
            });
        (client, bypass)
    }

    pub async fn resolve(
        &self,
        source: &MediaSourceSpec,
        known_size: Option<u64>,
        known_content_type: Option<&str>,
        bypass_system_proxy: Option<bool>,
    ) -> ProxyResult<ResolvedMedia> {
        match source {
            MediaSourceSpec::OpenlistApi {
                base_url,
                file_path,
                token,
                username,
                password,
                otp_code,
                file_password,
            } => {
                self.resolve_openlist_api(
                    base_url,
                    file_path,
                    token.as_deref(),
                    username.as_deref(),
                    password.as_deref(),
                    otp_code.as_deref(),
                    file_password.as_deref(),
                    known_size,
                    known_content_type,
                    bypass_system_proxy,
                )
                .await
            }
            MediaSourceSpec::Webdav {
                url,
                username,
                password,
            } => {
                self.resolve_webdav(
                    url,
                    username.as_deref(),
                    password.as_deref(),
                    known_size,
                    known_content_type,
                    bypass_system_proxy,
                )
                .await
            }
            MediaSourceSpec::DirectUrl { url } => {
                self.resolve_direct(url, known_size, known_content_type, bypass_system_proxy)
                    .await
            }
        }
    }

    #[allow(clippy::too_many_arguments)]
    async fn resolve_openlist_api(
        &self,
        base_url: &str,
        file_path: &str,
        token: Option<&str>,
        username: Option<&str>,
        password: Option<&str>,
        otp_code: Option<&str>,
        file_password: Option<&str>,
        known_size: Option<u64>,
        known_content_type: Option<&str>,
        bypass_system_proxy: Option<bool>,
    ) -> ProxyResult<ResolvedMedia> {
        let base = base_url.trim_end_matches('/');

        // 若未直接提供 token 但提供了账号密码，先登录换取 JWT
        let auth_token = match token.filter(|t| !t.is_empty()) {
            Some(t) => Some(t.to_string()),
            None => match (username, password) {
                (Some(u), Some(p)) => Some(self.login_openlist(base, u, p, otp_code).await?),
                _ => None,
            },
        };

        let endpoint = format!("{base}/api/fs/get");
        let body = serde_json::json!({
            "path": file_path,
            "password": file_password.unwrap_or("")
        });

        let mut req = self.current_openlist_client().post(&endpoint).json(&body);
        if let Some(t) = auth_token.as_deref() {
            req = req.header(AUTHORIZATION, t);
        }

        let resp = req.send().await?;
        let status = resp.status();
        if !status.is_success() {
            return Err(ProxyError::OpenList(format!(
                "/api/fs/get returned HTTP {}",
                status.as_u16()
            )));
        }

        let env: OpenListEnvelope<OpenListFsGetData> = resp.json().await?;
        if env.code != 200 {
            return Err(ProxyError::OpenList(format!(
                "/api/fs/get code {}: {}",
                env.code, env.message
            )));
        }

        let data = env
            .data
            .ok_or_else(|| ProxyError::OpenList("empty data in /api/fs/get".into()))?;
        if data.raw_url.is_empty() {
            return Err(ProxyError::OpenList("empty raw_url in /api/fs/get".into()));
        }

        // 若 raw_url 本身还会 302，手动净化跟进
        let (hop_client, _) = self.pick_cdn_client(&data.raw_url, bypass_system_proxy);
        let final_url =
            resolve_redirects_clean(&hop_client, &data.raw_url, &self.config.user_agent, 5)
                .await?;
        let final_bypass = should_bypass_system_proxy(&final_url, bypass_system_proxy);

        let (file_size, probed_ct) = if data.size > 0 {
            (data.size, None)
        } else if let Some(sz) = known_size {
            (sz, None)
        } else {
            let (sz, ct) = self.probe_size_and_type(&final_url, final_bypass).await?;
            (sz, Some(ct))
        };

        let content_type = known_content_type
            .map(|s| s.to_string())
            .or(probed_ct)
            .unwrap_or_else(|| infer_content_type(&data.name, file_path));

        let expires_epoch_secs =
            parse_url_expiry_epoch(&final_url, self.config.default_url_ttl_secs);

        Ok(ResolvedMedia {
            direct_url: final_url,
            file_size,
            content_type,
            expires_epoch_secs,
            bypass_system_proxy: final_bypass,
        })
    }

    async fn login_openlist(
        &self,
        base: &str,
        username: &str,
        password: &str,
        otp_code: Option<&str>,
    ) -> ProxyResult<String> {
        let endpoint = format!("{base}/api/auth/login");
        let mut payload = serde_json::json!({
            "username": username,
            "password": password,
        });
        if let Some(code) = otp_code.map(str::trim).filter(|s| !s.is_empty()) {
            payload["otp_code"] = serde_json::Value::String(code.to_string());
        }
        let resp = self
            .current_openlist_client()
            .post(&endpoint)
            .json(&payload)
            .send()
            .await?;

        let env: OpenListEnvelope<OpenListLoginData> = resp.json().await?;
        if env.code != 200 {
            return Err(ProxyError::OpenList(format!(
                "/api/auth/login code {}: {}",
                env.code, env.message
            )));
        }
        env.data
            .map(|d| d.token)
            .ok_or_else(|| ProxyError::OpenList("missing token in login response".into()))
    }

    async fn resolve_webdav(
        &self,
        webdav_url: &str,
        username: Option<&str>,
        password: Option<&str>,
        known_size: Option<u64>,
        known_content_type: Option<&str>,
        bypass_system_proxy: Option<bool>,
    ) -> ProxyResult<ResolvedMedia> {
        let mut req = self
            .current_openlist_client()
            .get(webdav_url)
            .header(RANGE, "bytes=0-0")
            .header(USER_AGENT, &self.config.user_agent);

        if let (Some(u), Some(p)) = (username, password) {
            let encoded = base64::engine::general_purpose::STANDARD.encode(format!("{u}:{p}"));
            req = req.header(AUTHORIZATION, format!("Basic {encoded}"));
        }

        let resp = req.send().await?;
        let status = resp.status();

        let next_url = if status.is_redirection() {
            let loc = resp
                .headers()
                .get(LOCATION)
                .and_then(|v| v.to_str().ok())
                .ok_or_else(|| ProxyError::OpenList("WebDAV 302 missing Location header".into()))?;
            Url::parse(webdav_url)
                .and_then(|b| b.join(loc))
                .map(|u| u.to_string())
                .unwrap_or_else(|_| loc.to_string())
        } else if status.is_success() || status.as_u16() == 206 {
            webdav_url.to_string()
        } else {
            return Err(ProxyError::UpstreamHttp {
                status: status.as_u16(),
                message: "WebDAV 302 probe failed".into(),
            });
        };

        // 跳出 WebDAV 后立刻切换干净的 cdn_client（剥离 Basic Auth 与 Referer）
        self.resolve_direct(&next_url, known_size, known_content_type, bypass_system_proxy)
            .await
    }

    async fn resolve_direct(
        &self,
        url: &str,
        known_size: Option<u64>,
        known_content_type: Option<&str>,
        bypass_system_proxy: Option<bool>,
    ) -> ProxyResult<ResolvedMedia> {
        let (hop_client, _) = self.pick_cdn_client(url, bypass_system_proxy);
        let final_url =
            resolve_redirects_clean(&hop_client, url, &self.config.user_agent, 5).await?;
        let final_bypass = should_bypass_system_proxy(&final_url, bypass_system_proxy);
        let (file_size, probed_ct) = if let Some(sz) = known_size {
            (sz, None)
        } else {
            let (sz, ct) = self.probe_size_and_type(&final_url, final_bypass).await?;
            (sz, Some(ct))
        };

        let content_type = known_content_type
            .map(|s| s.to_string())
            .or(probed_ct)
            .unwrap_or_else(|| infer_content_type("", &final_url));

        let expires_epoch_secs =
            parse_url_expiry_epoch(&final_url, self.config.default_url_ttl_secs);

        Ok(ResolvedMedia {
            direct_url: final_url,
            file_size,
            content_type,
            expires_epoch_secs,
            bypass_system_proxy: final_bypass,
        })
    }

    async fn probe_size_and_type(
        &self,
        direct_url: &str,
        bypass_system_proxy: bool,
    ) -> ProxyResult<(u64, String)> {
        let headers = build_clean_cdn_headers("bytes=0-0", &self.config.user_agent)?;
        let client = self
            .client_pool
            .as_ref()
            .map(|p| p.cdn_client(bypass_system_proxy))
            .unwrap_or_else(|| {
                if bypass_system_proxy {
                    self.direct_cdn_client.clone()
                } else {
                    self.proxied_cdn_client.clone()
                }
            });
        let resp = client.get(direct_url).headers(headers).send().await?;
        let status = resp.status();

        if status.as_u16() == 401 || status.as_u16() == 403 || status.as_u16() == 410 {
            return Err(ProxyError::LinkExpired(status.as_u16()));
        }
        if !status.is_success() && status.as_u16() != 206 {
            return Err(ProxyError::UpstreamHttp {
                status: status.as_u16(),
                message: "failed to probe direct URL size".into(),
            });
        }

        let content_type = resp
            .headers()
            .get(CONTENT_TYPE)
            .and_then(|v| v.to_str().ok())
            .unwrap_or("application/octet-stream")
            .to_string();

        if let Some(cr) = resp
            .headers()
            .get(CONTENT_RANGE)
            .and_then(|v| v.to_str().ok())
        {
            if let Some(total_str) = cr.rsplit('/').next() {
                if let Ok(total) = total_str.trim().parse::<u64>() {
                    return Ok((total, content_type));
                }
            }
        }

        if let Some(cl) = resp.content_length() {
            return Ok((cl, content_type));
        }

        Err(ProxyError::OpenList(
            "unable to determine file size from Content-Range or Content-Length".into(),
        ))
    }
}

/// 从签名直链的 query 参数解析过期时间戳（兼容夸克/OSS 常见的 `Expires`、`auth_key`、`x-oss-expires`）。
pub fn parse_url_expiry_epoch(raw_url: &str, fallback_ttl_secs: u64) -> i64 {
    let now = now_epoch_secs();
    if let Ok(parsed) = Url::parse(raw_url) {
        for (k, v) in parsed.query_pairs() {
            let key_lower = k.to_ascii_lowercase();
            if key_lower == "expires" || key_lower == "exp" {
                if let Ok(ts) = v.parse::<i64>() {
                    if ts > now {
                        return ts;
                    }
                }
            } else if key_lower == "auth_key" {
                // 常见格式: "<timestamp>-<rand>-<uid>-<hash>"
                if let Some(first) = v.split('-').next() {
                    if let Ok(ts) = first.parse::<i64>() {
                        if ts > now {
                            return ts;
                        }
                    }
                }
            }
        }
    }
    now + fallback_ttl_secs as i64
}

fn infer_content_type(name: &str, path: &str) -> String {
    let target = if !name.is_empty() { name } else { path };
    let lower = target.to_ascii_lowercase();
    if lower.ends_with(".mkv") {
        "video/x-matroska".into()
    } else if lower.ends_with(".mp4") || lower.ends_with(".m4v") {
        "video/mp4".into()
    } else if lower.ends_with(".webm") {
        "video/webm".into()
    } else if lower.ends_with(".ts") || lower.ends_with(".m2ts") {
        "video/mp2t".into()
    } else if lower.ends_with(".mov") {
        "video/quicktime".into()
    } else {
        "application/octet-stream".into()
    }
}

pub fn now_epoch_secs() -> i64 {
    SystemTime::now()
        .duration_since(UNIX_EPOCH)
        .map(|d| d.as_secs() as i64)
        .unwrap_or(0)
}
