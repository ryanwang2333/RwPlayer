//! 自定义 HTTP 客户端构建器：
//! 1. IPv4 优先 DNS 解析器（规避夸克 CDN IPv6 21s 建连黑洞）；
//! 2. 禁用自动跟随重定向，手动跟进跳转时强制剥离 Referer / Authorization / Cookie / Origin。

use crate::config::ProxyConfig;
use crate::error::{ProxyError, ProxyResult};
use crate::telemetry::TelemetryStore;
use reqwest::dns::{Addrs, Name, Resolve, Resolving};
use reqwest::header::{HeaderMap, HeaderValue, RANGE, USER_AGENT};
use reqwest::{Client, redirect};
use std::net::SocketAddr;
use std::sync::Arc;
use std::time::Duration;
use url::Url;

/// 自定义 DNS 解析器：开启 `ipv4_only` 时仅返回 A 记录；否则将 IPv4 排在 IPv6 之前。
pub struct Ipv4FirstResolver {
    ipv4_only: bool,
    telemetry: Arc<TelemetryStore>,
}

impl Ipv4FirstResolver {
    pub fn new(ipv4_only: bool, telemetry: Arc<TelemetryStore>) -> Self {
        Self {
            ipv4_only,
            telemetry,
        }
    }
}

impl Resolve for Ipv4FirstResolver {
    fn resolve(&self, name: Name) -> Resolving {
        let host = name.as_str().to_string();
        let ipv4_only = self.ipv4_only;
        let telemetry = Arc::clone(&self.telemetry);

        Box::pin(async move {
            let addrs: Vec<SocketAddr> = tokio::net::lookup_host((host.as_str(), 0))
                .await
                .map_err(|e| Box::new(e) as Box<dyn std::error::Error + Send + Sync>)?
                .collect();

            let mut v4: Vec<SocketAddr> = addrs.iter().copied().filter(|a| a.is_ipv4()).collect();
            let v6: Vec<SocketAddr> = addrs.iter().copied().filter(|a| a.is_ipv6()).collect();

            let selected: Vec<SocketAddr> = if ipv4_only && !v4.is_empty() {
                v4
            } else {
                v4.extend(v6);
                v4
            };

            if let Some(first) = selected.first() {
                telemetry.set_endpoint(&host, &first.ip().to_string(), first.is_ipv4());
            }

            let iter: Addrs = Box::new(selected.into_iter());
            Ok(iter)
        })
    }
}

/// 构建用于直连 CDN 的 HTTP Client（禁用自动重定向 + IPv4 优先；可选绕过系统代理）。
pub fn build_cdn_client(
    config: &ProxyConfig,
    telemetry: Arc<TelemetryStore>,
    bypass_system_proxy: bool,
) -> ProxyResult<Client> {
    let resolver = Arc::new(Ipv4FirstResolver::new(config.ipv4_only, telemetry));
    let mut builder = Client::builder()
        .dns_resolver(resolver)
        .redirect(redirect::Policy::none())
        .connect_timeout(Duration::from_millis(config.connect_timeout_ms))
        .read_timeout(Duration::from_secs(config.read_timeout_secs))
        .pool_idle_timeout(Duration::from_secs(60))
        .pool_max_idle_per_host(6);
    if bypass_system_proxy {
        builder = builder.no_proxy();
    }
    Ok(builder.build()?)
}

/// 根据数据源配置与 CDN 域名决定是否绕过系统代理：
/// `Some(flag)` 优先遵循显式配置；`None` 时仅对夸克等国内直连域名绕过代理，Google Drive 等保留系统代理。
pub fn should_bypass_system_proxy(url: &str, override_flag: Option<bool>) -> bool {
    if let Some(flag) = override_flag {
        return flag;
    }
    let Ok(parsed) = Url::parse(url) else {
        return true;
    };
    let Some(host) = parsed.host_str() else {
        return true;
    };
    let h = host.to_ascii_lowercase();
    const DIRECT_DOMAINS: &[&str] = &[
        "quark.cn",
        "uc.cn",
        "baidupcs.com",
        "aliyundrive.net",
        "alipan.com",
        "123pan.com",
        "115.com",
        "189.cn",
        "ctyunxs.cn",
        "cdngslb.com",
        "chinanetcenter.com",
    ];
    DIRECT_DOMAINS
        .iter()
        .any(|d| h == *d || h.ends_with(&format!(".{d}")))
}

/// 构建用于访问 OpenList API / WebDAV 的 HTTP Client（同样禁用自动重定向以便捕获 302）。
pub fn build_openlist_client(_config: &ProxyConfig) -> ProxyResult<Client> {
    let client = Client::builder()
        .redirect(redirect::Policy::none())
        .connect_timeout(Duration::from_secs(10))
        .timeout(Duration::from_secs(20))
        .build()?;
    Ok(client)
}

/// 构造完全净化的 CDN 分片请求头：仅包含 Range 与 User-Agent，绝不携带 Referer / Authorization / Cookie。
pub fn build_clean_cdn_headers(range_value: &str, user_agent: &str) -> ProxyResult<HeaderMap> {
    let mut headers = HeaderMap::new();
    headers.insert(
        RANGE,
        HeaderValue::from_str(range_value)
            .map_err(|e| ProxyError::InvalidRange(e.to_string()))?,
    );
    headers.insert(
        USER_AGENT,
        HeaderValue::from_str(user_agent)
            .map_err(|e| ProxyError::InvalidConfig(e.to_string()))?,
    );
    Ok(headers)
}

/// 手动跟随最多 `max_hops` 次 30x 跳转，每一跳都剥离 Referer 与 Authorization。
pub async fn resolve_redirects_clean(
    client: &Client,
    initial_url: &str,
    user_agent: &str,
    max_hops: usize,
) -> ProxyResult<String> {
    let mut current = initial_url.to_string();
    for _ in 0..max_hops {
        let headers = build_clean_cdn_headers("bytes=0-0", user_agent)?;
        let resp = client.get(&current).headers(headers).send().await?;
        let status = resp.status();
        if status.is_redirection() {
            if let Some(loc) = resp.headers().get(reqwest::header::LOCATION) {
                let loc_str = loc
                    .to_str()
                    .map_err(|e| ProxyError::OpenList(format!("invalid Location header: {e}")))?;
                let next_url = Url::parse(&current)
                    .and_then(|base| base.join(loc_str))
                    .map(|u| u.to_string())
                    .unwrap_or_else(|_| loc_str.to_string());
                current = next_url;
                continue;
            }
        }
        return Ok(current);
    }
    Ok(current)
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn bypass_system_proxy_auto_and_override() {
        assert!(should_bypass_system_proxy(
            "https://dl-c-zb-u.drive.quark.cn/file.mkv",
            None
        ));
        assert!(!should_bypass_system_proxy(
            "https://lh3.googleusercontent.com/abc",
            None
        ));
        assert!(!should_bypass_system_proxy(
            "https://dl-c-zb-u.drive.quark.cn/file.mkv",
            Some(false)
        ));
        assert!(should_bypass_system_proxy(
            "https://www.googleapis.com/drive/v3/files/123",
            Some(true)
        ));
    }
}
