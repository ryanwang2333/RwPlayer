//! Phase 0 独立调试 CLI：在本地启动有界分片代理，输出可供 mpv / VLC 播放的本地流地址。
//!
//! 用法示例：
//! 1) OpenList 原生 API 模式：
//!    cargo run --release -- --openlist-url https://your-openlist.example --path "/夸克/电影/4K.mkv" --token "YOUR_TOKEN"
//! 2) WebDAV 302 模式：
//!    cargo run --release -- --webdav-url https://your-openlist.example/dav/movie.mkv --user tv --pass 123456
//! 3) 直链测试模式：
//!    cargo run --release -- --direct-url "https://dl-c-zb-u.drive.quark.cn/..."

use clap::Parser;
use core_proxy::config::{MediaSourceSpec, ProxyConfig, RegisterMediaRequest};
use core_proxy::ProxyEngine;
use std::time::Duration;

#[derive(Debug, Parser)]
#[command(name = "core-proxy-cli", about = "RW Player Phase 0 本地有界分片代理调试工具")]
struct Args {
    /// OpenList 根地址（原生 API 模式）
    #[arg(long)]
    openlist_url: Option<String>,

    /// OpenList 文件路径（配合 --openlist-url 使用）
    #[arg(long)]
    path: Option<String>,

    /// OpenList JWT Token（可选；未填时用 --user / --pass 登录）
    #[arg(long)]
    token: Option<String>,

    /// WebDAV 完整文件 URL（WebDAV 302 模式）
    #[arg(long)]
    webdav_url: Option<String>,

    /// 账号（OpenList API 或 WebDAV Basic Auth）
    #[arg(long)]
    user: Option<String>,

    /// 密码（OpenList API 或 WebDAV Basic Auth）
    #[arg(long)]
    pass: Option<String>,

    /// OpenList 2FA 动态验证码（可选）
    #[arg(long)]
    otp_code: Option<String>,

    /// 直接传入 302/CDN 链接（快速验证模式）
    #[arg(long)]
    direct_url: Option<String>,

    /// 分片大小 (MB)，默认 16
    #[arg(long, default_value_t = 16)]
    chunk_mb: u64,

    /// 缓存池上限 (MB)，默认 256
    #[arg(long, default_value_t = 256)]
    cache_mb: usize,

    /// 并发预读路数，默认 3
    #[arg(long, default_value_t = 3)]
    concurrency: usize,

    /// EOF 尾片主尾分离保护字节数，默认 65536 (64 KB)
    #[arg(long, default_value_t = 65536)]
    eof_guard: u64,

    /// 允许 IPv6（默认仅 IPv4）
    #[arg(long, default_value_t = false)]
    allow_ipv6: bool,
}

#[tokio::main]
async fn main() -> Result<(), Box<dyn std::error::Error>> {
    tracing_subscriber::fmt()
        .with_env_filter(
            tracing_subscriber::EnvFilter::try_from_default_env()
                .unwrap_or_else(|_| tracing_subscriber::EnvFilter::new("info")),
        )
        .init();

    let args = Args::parse();

    let source = if let Some(url) = args.direct_url {
        MediaSourceSpec::DirectUrl { url }
    } else if let Some(url) = args.webdav_url {
        MediaSourceSpec::Webdav {
            url,
            username: args.user,
            password: args.pass,
        }
    } else if let (Some(base_url), Some(file_path)) = (args.openlist_url, args.path) {
        MediaSourceSpec::OpenlistApi {
            base_url,
            file_path,
            token: args.token,
            username: args.user,
            password: args.pass,
            otp_code: args.otp_code,
            file_password: None,
        }
    } else {
        eprintln!("错误：请指定 --direct-url、--webdav-url 或 (--openlist-url 与 --path)");
        std::process::exit(1);
    };

    let config = ProxyConfig {
        chunk_size_bytes: args.chunk_mb * 1024 * 1024,
        max_cache_bytes: args.cache_mb * 1024 * 1024,
        prefetch_concurrency: args.concurrency,
        eof_guard_bytes: args.eof_guard,
        ipv4_only: !args.allow_ipv6,
        ..ProxyConfig::default()
    };

    let engine = ProxyEngine::start(config).await?;
    let stream_url = engine
        .register_media(RegisterMediaRequest {
            media_id: Some("cli-test".to_string()),
            source,
            file_name: None,
            known_size: None,
            content_type: None,
            bypass_system_proxy: None,
        })
        .await;

    println!("\n=== RW Player 本地分片代理已启动 ===");
    println!("播放地址 (可直接传给 mpv / VLC): {stream_url}");
    println!("诊断接口: {}", engine.diagnostics_url());
    println!("按 Ctrl+C 停止。\n");

    let telemetry = engine.telemetry.clone();
    let monitor = tokio::spawn(async move {
        let mut ticker = tokio::time::interval(Duration::from_secs(2));
        loop {
            ticker.tick().await;
            let s = telemetry.snapshot();
            if s.total_downloaded_bytes > 0 {
                tracing::info!(
                    host = %s.active_host,
                    ip = %s.active_ip,
                    ipv4 = s.is_ipv4,
                    speed_mbs = format!("{:.2}", s.download_speed_bps as f64 / (1024.0 * 1024.0)),
                    workers = s.active_workers,
                    hit_ratio = format!("{:.0}%", s.cache_hit_ratio * 100.0),
                    cached_mb = format!("{:.1}", s.buffered_bytes as f64 / (1024.0 * 1024.0)),
                    url_ttl_s = s.url_cache_ttl_secs,
                    tail_split = s.eof_tail_split_active,
                    "proxy telemetry"
                );
            }
        }
    });

    tokio::signal::ctrl_c().await?;
    monitor.abort();
    engine.stop();
    println!("代理已停止。");
    Ok(())
}
