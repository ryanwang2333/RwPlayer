//! 自定义 HTTP 客户端构建器：
//! 1. IPv4 优先 DNS 解析器（4s 超时 + 60s 短 TTL 内存缓存，规避夸克 CDN IPv6 21s 建连黑洞）；
//! 2. 禁用自动跟随重定向，手动跟进跳转时强制剥离 Referer / Authorization / Cookie / Origin；
//! 3. 支持切网 / STR 休眠唤醒后原子重建内部 `reqwest::Client` 并清空 DNS 缓存（`ClientPool::reset`）。

use crate::config::ProxyConfig;
use crate::error::{ProxyError, ProxyResult};
use crate::telemetry::TelemetryStore;
use reqwest::dns::{Addrs, Name, Resolve, Resolving};
use reqwest::header::{HeaderMap, HeaderValue, RANGE, USER_AGENT};
use reqwest::{redirect, Client};
use std::collections::HashMap;
use std::net::SocketAddr;
use std::sync::{Arc, RwLock};
use std::time::{Duration, Instant};
use url::Url;

const DNS_TIMEOUT: Duration = Duration::from_secs(4);
const DNS_CACHE_TTL: Duration = Duration::from_secs(60);
const TCP_KEEPALIVE: Duration = Duration::from_secs(30);
const POOL_IDLE_TIMEOUT: Duration = Duration::from_secs(30);

struct DnsCacheEntry {
    expires_at: Instant,
    addrs: Vec<SocketAddr>,
}

/// 自定义 DNS 解析器：
/// - 4 秒超时；
/// - 开启 `ipv4_only` 时仅返回 A 记录，否则将 IPv4 排在 IPv6 之前；
/// - 60 秒短 TTL 内存缓存，切网/唤醒时可通过 `clear_cache()` 清空。
pub struct Ipv4FirstResolver {
    ipv4_only: bool,
    telemetry: Arc<TelemetryStore>,
    cache: RwLock<HashMap<String, DnsCacheEntry>>,
}

impl Ipv4FirstResolver {
    pub fn new(ipv4_only: bool, telemetry: Arc<TelemetryStore>) -> Self {
        Self {
            ipv4_only,
            telemetry,
            cache: RwLock::new(HashMap::new()),
        }
    }

    pub fn get_cached(&self, host: &str) -> Option<Vec<SocketAddr>> {
        let guard = self.cache.read().ok()?;
        let entry = guard.get(host)?;
        if Instant::now() < entry.expires_at {
            Some(entry.addrs.clone())
        } else {
            None
        }
    }

    pub fn put_cached(&self, host: String, addrs: Vec<SocketAddr>, ttl: Duration) {
        if let Ok(mut guard) = self.cache.write() {
            guard.insert(
                host,
                DnsCacheEntry {
                    expires_at: Instant::now() + ttl,
                    addrs,
                },
            );
        }
    }

    pub fn clear_cache(&self) {
        if let Ok(mut guard) = self.cache.write() {
            guard.clear();
        }
    }

    #[cfg(test)]
    pub fn cached_len(&self) -> usize {
        self.cache.read().map(|g| g.len()).unwrap_or(0)
    }
}

impl Resolve for Ipv4FirstResolver {
    fn resolve(&self, name: Name) -> Resolving {
        let host = name.as_str().to_string();
        let ipv4_only = self.ipv4_only;
        let telemetry = Arc::clone(&self.telemetry);
        let cached = self.get_cached(&host);

        if let Some(selected) = cached {
            if let Some(first) = selected.first() {
                telemetry.set_endpoint(&host, &first.ip().to_string(), first.is_ipv4());
            }
            return Box::pin(async move {
                let iter: Addrs = Box::new(selected.into_iter());
                Ok(iter)
            });
        }

        // Note: reqwest::dns::Resolve::resolve returns a 'static future, so cache writes
        // happen via a weak handle when available via resolve_with_resolver; for standalone
        // Resolve impl we still enforce the 4s timeout and IPv4-first ordering.
        Box::pin(async move {
            let lookup_res = tokio::time::timeout(
                DNS_TIMEOUT,
                tokio::net::lookup_host((host.as_str(), 0)),
            )
            .await
            .map_err(|_| {
                Box::new(std::io::Error::new(
                    std::io::ErrorKind::TimedOut,
                    format!("DNS lookup timed out for {host} after {DNS_TIMEOUT:?}"),
                )) as Box<dyn std::error::Error + Send + Sync>
            })?
            .map_err(|e| Box::new(e) as Box<dyn std::error::Error + Send + Sync>)?;

            let addrs: Vec<SocketAddr> = lookup_res.collect();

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

/// 可写回缓存的 `Resolve` 适配器（持有 `Arc<Ipv4FirstResolver>` 以写入 60s 短 TTL 缓存）。
pub struct CachingDnsAdapter {
    resolver: Arc<Ipv4FirstResolver>,
}

impl CachingDnsAdapter {
    pub fn new(resolver: Arc<Ipv4FirstResolver>) -> Self {
        Self { resolver }
    }
}

impl Resolve for CachingDnsAdapter {
    fn resolve(&self, name: Name) -> Resolving {
        let host = name.as_str().to_string();
        let resolver = Arc::clone(&self.resolver);

        Box::pin(async move {
            if let Some(selected) = resolver.get_cached(&host) {
                if let Some(first) = selected.first() {
                    resolver
                        .telemetry
                        .set_endpoint(&host, &first.ip().to_string(), first.is_ipv4());
                }
                let iter: Addrs = Box::new(selected.into_iter());
                return Ok(iter);
            }

            let lookup_res = tokio::time::timeout(
                DNS_TIMEOUT,
                tokio::net::lookup_host((host.as_str(), 0)),
            )
            .await
            .map_err(|_| {
                Box::new(std::io::Error::new(
                    std::io::ErrorKind::TimedOut,
                    format!("DNS lookup timed out for {host} after {DNS_TIMEOUT:?}"),
                )) as Box<dyn std::error::Error + Send + Sync>
            })?
            .map_err(|e| Box::new(e) as Box<dyn std::error::Error + Send + Sync>)?;

            let addrs: Vec<SocketAddr> = lookup_res.collect();
            let mut v4: Vec<SocketAddr> = addrs.iter().copied().filter(|a| a.is_ipv4()).collect();
            let v6: Vec<SocketAddr> = addrs.iter().copied().filter(|a| a.is_ipv6()).collect();

            let selected: Vec<SocketAddr> = if resolver.ipv4_only && !v4.is_empty() {
                v4
            } else {
                v4.extend(v6);
                v4
            };

            if let Some(first) = selected.first() {
                resolver
                    .telemetry
                    .set_endpoint(&host, &first.ip().to_string(), first.is_ipv4());
            }

            if !selected.is_empty() {
                resolver.put_cached(host, selected.clone(), DNS_CACHE_TTL);
            }

            let iter: Addrs = Box::new(selected.into_iter());
            Ok(iter)
        })
    }
}

/// 可在切网 / 休眠唤醒时原子重建的 HTTP 客户端池。
#[derive(Clone)]
struct ClientBundle {
    openlist_client: Client,
    direct_cdn_client: Client,
    proxied_cdn_client: Client,
}

pub struct ClientPool {
    config: ProxyConfig,
    resolver: Arc<Ipv4FirstResolver>,
    bundle: RwLock<ClientBundle>,
}

impl ClientPool {
    pub fn new(config: ProxyConfig, telemetry: Arc<TelemetryStore>) -> ProxyResult<Self> {
        let resolver = Arc::new(Ipv4FirstResolver::new(config.ipv4_only, telemetry));
        let bundle = Self::build_bundle(&config, &resolver)?;
        Ok(Self {
            config,
            resolver,
            bundle: RwLock::new(bundle),
        })
    }

    fn build_bundle(
        config: &ProxyConfig,
        resolver: &Arc<Ipv4FirstResolver>,
    ) -> ProxyResult<ClientBundle> {
        let openlist_client = build_openlist_client(config)?;
        let direct_cdn_client = build_cdn_client_with_resolver(config, Arc::clone(resolver), true)?;
        let proxied_cdn_client =
            build_cdn_client_with_resolver(config, Arc::clone(resolver), false)?;
        Ok(ClientBundle {
            openlist_client,
            direct_cdn_client,
            proxied_cdn_client,
        })
    }

    pub fn openlist_client(&self) -> Client {
        self.bundle
            .read()
            .expect("client pool lock poisoned")
            .openlist_client
            .clone()
    }

    pub fn cdn_client(&self, bypass_system_proxy: bool) -> Client {
        let guard = self.bundle.read().expect("client pool lock poisoned");
        if bypass_system_proxy {
            guard.direct_cdn_client.clone()
        } else {
            guard.proxied_cdn_client.clone()
        }
    }

    pub fn resolver(&self) -> &Arc<Ipv4FirstResolver> {
        &self.resolver
    }

    /// 原子清空 DNS 缓存并重建全部 HTTP `Client`（丢弃切网/休眠后的僵尸半开连接）。
    pub fn reset(&self) -> ProxyResult<()> {
        self.resolver.clear_cache();
        let fresh = Self::build_bundle(&self.config, &self.resolver)?;
        let mut guard = self
            .bundle
            .write()
            .map_err(|_| ProxyError::InvalidConfig("client pool lock poisoned".into()))?;
        *guard = fresh;
        Ok(())
    }
}

fn build_cdn_client_with_resolver(
    config: &ProxyConfig,
    resolver: Arc<Ipv4FirstResolver>,
    bypass_system_proxy: bool,
) -> ProxyResult<Client> {
    let adapter = Arc::new(CachingDnsAdapter::new(resolver));
    let mut builder = Client::builder()
        .dns_resolver(adapter)
        .redirect(redirect::Policy::none())
        .tcp_keepalive(Some(TCP_KEEPALIVE))
        .connect_timeout(Duration::from_millis(config.connect_timeout_ms))
        .read_timeout(Duration::from_secs(config.read_timeout_secs))
        .pool_idle_timeout(Some(POOL_IDLE_TIMEOUT))
        .pool_max_idle_per_host(6);
    if bypass_system_proxy {
        builder = builder.no_proxy();
    }
    Ok(builder.build()?)
}

/// 构建用于直连 CDN 的 HTTP Client（禁用自动重定向 + IPv4 优先 + 短 TTL DNS 缓存；可选绕过系统代理）。
pub fn build_cdn_client(
    config: &ProxyConfig,
    telemetry: Arc<TelemetryStore>,
    bypass_system_proxy: bool,
) -> ProxyResult<Client> {
    let resolver = Arc::new(Ipv4FirstResolver::new(config.ipv4_only, telemetry));
    build_cdn_client_with_resolver(config, resolver, bypass_system_proxy)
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
        .tcp_keepalive(Some(TCP_KEEPALIVE))
        .pool_idle_timeout(Some(POOL_IDLE_TIMEOUT))
        .connect_timeout(Duration::from_secs(8))
        .timeout(Duration::from_secs(15))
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

    #[test]
    fn dns_cache_respects_ttl_and_clears_on_reset() {
        let telemetry = Arc::new(TelemetryStore::new());
        let resolver = Ipv4FirstResolver::new(true, telemetry);
        let addr: SocketAddr = "127.0.0.1:0".parse().unwrap();

        resolver.put_cached("example.com".into(), vec![addr], Duration::from_secs(60));
        assert_eq!(resolver.get_cached("example.com"), Some(vec![addr]));
        assert_eq!(resolver.cached_len(), 1);

        resolver.clear_cache();
        assert_eq!(resolver.get_cached("example.com"), None);
        assert_eq!(resolver.cached_len(), 0);

        resolver.put_cached("expired.com".into(), vec![addr], Duration::from_secs(0));
        assert_eq!(resolver.get_cached("expired.com"), None);
    }

    #[tokio::test]
    async fn client_pool_reset_clears_dns_and_rebuilds_clients() {
        let config = ProxyConfig::default();
        let telemetry = Arc::new(TelemetryStore::new());
        let pool = ClientPool::new(config, telemetry).unwrap();
        let addr: SocketAddr = "127.0.0.1:0".parse().unwrap();
        pool.resolver()
            .put_cached("cdn.example".into(), vec![addr], Duration::from_secs(60));
        assert_eq!(pool.resolver().cached_len(), 1);

        pool.reset().unwrap();
        assert_eq!(pool.resolver().cached_len(), 0);
        // Verify clients remain usable after reset
        let _ = pool.openlist_client();
        let _ = pool.cdn_client(true);
        let _ = pool.cdn_client(false);
    }
}
