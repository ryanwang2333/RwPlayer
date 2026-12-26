use serde::{Deserialize, Serialize};

/// 代理内核运行配置（Windows 默认高性能配置，Android TV 可调低内存上限）。
#[derive(Debug, Clone, Serialize, Deserialize)]
pub struct ProxyConfig {
    /// 单个有界分片大小（字节）。推荐：PC 32 MB，TV/移动 16 MB。
    #[serde(default = "default_chunk_size_bytes")]
    pub chunk_size_bytes: u64,
    /// 稀疏 LRU 缓存池最大内存占用（字节）。推荐：PC 512 MB，TV 128 MB。
    #[serde(default = "default_max_cache_bytes")]
    pub max_cache_bytes: usize,
    /// 后台并发预读路数（建议 2–3）。
    #[serde(default = "default_prefetch_concurrency")]
    pub prefetch_concurrency: usize,
    /// EOF 尾片主尾分离保护字节数。实测 S-2 存在降速而 S-65536 稳定满速，默认设为 65536 (64 KB)。
    #[serde(default = "default_eof_guard_bytes")]
    pub eof_guard_bytes: u64,
    /// 是否强制仅使用 IPv4 建连（规避夸克 CDN IPv6 21s 黑洞）。
    #[serde(default = "default_ipv4_only")]
    pub ipv4_only: bool,
    /// 单次建连超时（毫秒）。
    #[serde(default = "default_connect_timeout_ms")]
    pub connect_timeout_ms: u64,
    /// 分片请求读取超时（秒）。
    #[serde(default = "default_read_timeout_secs")]
    pub read_timeout_secs: u64,
    /// 302 直链剩余有效期低于该值（秒）时提前刷新。
    #[serde(default = "default_url_refresh_margin_secs")]
    pub url_refresh_margin_secs: u64,
    /// 无法从直链解析过期时间时的默认缓存有效期（秒）。
    #[serde(default = "default_default_url_ttl_secs")]
    pub default_url_ttl_secs: u64,
    /// 访问 CDN 时使用的干净 User-Agent。
    #[serde(default = "default_user_agent")]
    pub user_agent: String,
}

impl Default for ProxyConfig {
    fn default() -> Self {
        Self {
            chunk_size_bytes: default_chunk_size_bytes(),
            max_cache_bytes: default_max_cache_bytes(),
            prefetch_concurrency: default_prefetch_concurrency(),
            eof_guard_bytes: default_eof_guard_bytes(),
            ipv4_only: default_ipv4_only(),
            connect_timeout_ms: default_connect_timeout_ms(),
            read_timeout_secs: default_read_timeout_secs(),
            url_refresh_margin_secs: default_url_refresh_margin_secs(),
            default_url_ttl_secs: default_default_url_ttl_secs(),
            user_agent: default_user_agent(),
        }
    }
}

fn default_chunk_size_bytes() -> u64 {
    16 * 1024 * 1024 // 16 MB
}
fn default_max_cache_bytes() -> usize {
    256 * 1024 * 1024 // 256 MB
}
fn default_prefetch_concurrency() -> usize {
    3
}
fn default_eof_guard_bytes() -> u64 {
    65536 // 64 KB（实测 S-2 降速至 3.7–5.0 MB/s，64 KB 稳定满速 17+ MB/s）
}
fn default_ipv4_only() -> bool {
    true
}
fn default_connect_timeout_ms() -> u64 {
    8000
}
fn default_read_timeout_secs() -> u64 {
    15
}
fn default_url_refresh_margin_secs() -> u64 {
    60
}
fn default_default_url_ttl_secs() -> u64 {
    600
}
fn default_user_agent() -> String {
    "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36".to_string()
}

/// 媒体源注册配置：支持 OpenList 原生 API、WebDAV 302 与直接 URL 测试模式。
#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(tag = "mode", rename_all = "snake_case")]
pub enum MediaSourceSpec {
    OpenlistApi {
        base_url: String,
        file_path: String,
        #[serde(default)]
        token: Option<String>,
        #[serde(default)]
        username: Option<String>,
        #[serde(default)]
        password: Option<String>,
        #[serde(default)]
        otp_code: Option<String>,
        #[serde(default)]
        file_password: Option<String>,
    },
    Webdav {
        url: String,
        #[serde(default)]
        username: Option<String>,
        #[serde(default)]
        password: Option<String>,
    },
    DirectUrl {
        url: String,
    },
}

/// 注册待播放媒体的请求结构。
#[derive(Debug, Clone, Serialize, Deserialize)]
pub struct RegisterMediaRequest {
    /// 可选自定义 media_id；为空时自动生成 UUID。
    #[serde(default)]
    pub media_id: Option<String>,
    pub source: MediaSourceSpec,
    /// 可选原始文件名（如 `movie.mkv`），用于生成带扩展名的本地流 URL 辅助播放器识别容器格式。
    #[serde(default)]
    pub file_name: Option<String>,
    /// 可选已知文件大小（字节）；未知时由解析器自动探测。
    #[serde(default)]
    pub known_size: Option<u64>,
    /// 可选已知 MIME 类型。
    #[serde(default)]
    pub content_type: Option<String>,
    /// 是否强制绕过系统代理直连 CDN：`None` 表示按域名自动分流（国内网盘直连，海外如 Google Drive 走系统代理）。
    #[serde(default)]
    pub bypass_system_proxy: Option<bool>,
}
