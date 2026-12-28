//! 诊断面板实时指标采集与快照。

use serde::Serialize;
use std::sync::atomic::{AtomicBool, AtomicI64, AtomicU32, AtomicU64, AtomicUsize, Ordering};
use std::sync::RwLock;
use std::time::{SystemTime, UNIX_EPOCH};

#[derive(Debug, Default, Clone, Serialize)]
pub struct DiagnosticsSnapshot {
    pub active_host: String,
    pub active_ip: String,
    pub is_ipv4: bool,
    pub connect_rtt_ms: u64,
    pub download_speed_bps: u64,
    pub total_downloaded_bytes: u64,
    pub active_workers: usize,
    pub cache_hit_ratio: f32,
    pub cached_chunks: usize,
    pub buffered_bytes: u64,
    pub url_cache_ttl_secs: i64,
    pub url_refresh_count: u32,
    pub eof_tail_split_active: bool,
    pub last_stream_error: String,
}

pub struct TelemetryStore {
    active_host: RwLock<String>,
    active_ip: RwLock<String>,
    is_ipv4: AtomicBool,
    connect_rtt_ms: AtomicU64,
    total_downloaded_bytes: AtomicU64,
    last_sample_bytes: AtomicU64,
    last_sample_ms: AtomicU64,
    last_speed_bps: AtomicU64,
    active_workers: AtomicUsize,
    cache_hits: AtomicU64,
    cache_misses: AtomicU64,
    cached_chunks: AtomicUsize,
    buffered_bytes: AtomicU64,
    url_expires_epoch_secs: AtomicI64,
    url_refresh_count: AtomicU32,
    eof_tail_split_active: AtomicBool,
    last_stream_error: RwLock<String>,
}

impl Default for TelemetryStore {
    fn default() -> Self {
        Self::new()
    }
}

impl TelemetryStore {
    pub fn new() -> Self {
        Self {
            active_host: RwLock::new(String::new()),
            active_ip: RwLock::new(String::new()),
            is_ipv4: AtomicBool::new(true),
            connect_rtt_ms: AtomicU64::new(0),
            total_downloaded_bytes: AtomicU64::new(0),
            last_sample_bytes: AtomicU64::new(0),
            last_sample_ms: AtomicU64::new(now_ms()),
            last_speed_bps: AtomicU64::new(0),
            active_workers: AtomicUsize::new(0),
            cache_hits: AtomicU64::new(0),
            cache_misses: AtomicU64::new(0),
            cached_chunks: AtomicUsize::new(0),
            buffered_bytes: AtomicU64::new(0),
            url_expires_epoch_secs: AtomicI64::new(0),
            url_refresh_count: AtomicU32::new(0),
            eof_tail_split_active: AtomicBool::new(false),
            last_stream_error: RwLock::new(String::new()),
        }
    }

    pub fn set_endpoint(&self, host: &str, ip: &str, is_ipv4: bool) {
        if let Ok(mut h) = self.active_host.write() {
            *h = host.to_string();
        }
        if let Ok(mut i) = self.active_ip.write() {
            *i = ip.to_string();
        }
        self.is_ipv4.store(is_ipv4, Ordering::Relaxed);
    }

    pub fn set_connect_rtt_ms(&self, rtt_ms: u64) {
        self.connect_rtt_ms.store(rtt_ms, Ordering::Relaxed);
    }

    pub fn add_downloaded_bytes(&self, bytes: u64) {
        self.total_downloaded_bytes.fetch_add(bytes, Ordering::Relaxed);
    }

    pub fn inc_workers(&self) {
        self.active_workers.fetch_add(1, Ordering::Relaxed);
    }

    pub fn dec_workers(&self) {
        self.active_workers.fetch_sub(1, Ordering::Relaxed);
    }

    pub fn record_cache_hit(&self) {
        self.cache_hits.fetch_add(1, Ordering::Relaxed);
    }

    pub fn record_cache_miss(&self) {
        self.cache_misses.fetch_add(1, Ordering::Relaxed);
    }

    pub fn update_cache_usage(&self, chunks: usize, bytes: u64) {
        self.cached_chunks.store(chunks, Ordering::Relaxed);
        self.buffered_bytes.store(bytes, Ordering::Relaxed);
    }

    pub fn record_url_refresh(&self, expires_epoch_secs: i64) {
        self.url_expires_epoch_secs.store(expires_epoch_secs, Ordering::Relaxed);
        self.url_refresh_count.fetch_add(1, Ordering::Relaxed);
    }

    pub fn set_eof_tail_split_active(&self, active: bool) {
        self.eof_tail_split_active.store(active, Ordering::Relaxed);
    }

    pub fn set_last_stream_error(&self, msg: String) {
        if let Ok(mut g) = self.last_stream_error.write() {
            *g = msg;
        }
    }

    pub fn clear_last_stream_error(&self) {
        if let Ok(mut g) = self.last_stream_error.write() {
            g.clear();
        }
    }

    pub fn snapshot(&self) -> DiagnosticsSnapshot {
        let now = now_ms();
        let total = self.total_downloaded_bytes.load(Ordering::Relaxed);
        let prev_ms = self.last_sample_ms.load(Ordering::Relaxed);
        let elapsed_ms = now.saturating_sub(prev_ms);

        let speed_bps = if elapsed_ms >= 500 {
            let prev_bytes = self.last_sample_bytes.swap(total, Ordering::Relaxed);
            self.last_sample_ms.store(now, Ordering::Relaxed);
            let delta = total.saturating_sub(prev_bytes);
            let bps = delta.saturating_mul(1000) / elapsed_ms.max(1);
            self.last_speed_bps.store(bps, Ordering::Relaxed);
            bps
        } else {
            self.last_speed_bps.load(Ordering::Relaxed)
        };

        let hits = self.cache_hits.load(Ordering::Relaxed);
        let misses = self.cache_misses.load(Ordering::Relaxed);
        let hit_ratio = if hits + misses == 0 {
            0.0
        } else {
            hits as f32 / (hits + misses) as f32
        };

        let now_secs = (now / 1000) as i64;
        let exp = self.url_expires_epoch_secs.load(Ordering::Relaxed);
        let ttl = if exp > 0 { (exp - now_secs).max(0) } else { 0 };

        DiagnosticsSnapshot {
            active_host: self.active_host.read().map(|g| g.clone()).unwrap_or_default(),
            active_ip: self.active_ip.read().map(|g| g.clone()).unwrap_or_default(),
            is_ipv4: self.is_ipv4.load(Ordering::Relaxed),
            connect_rtt_ms: self.connect_rtt_ms.load(Ordering::Relaxed),
            download_speed_bps: speed_bps,
            total_downloaded_bytes: total,
            active_workers: self.active_workers.load(Ordering::Relaxed),
            cache_hit_ratio: hit_ratio,
            cached_chunks: self.cached_chunks.load(Ordering::Relaxed),
            buffered_bytes: self.buffered_bytes.load(Ordering::Relaxed),
            url_cache_ttl_secs: ttl,
            url_refresh_count: self.url_refresh_count.load(Ordering::Relaxed),
            eof_tail_split_active: self.eof_tail_split_active.load(Ordering::Relaxed),
            last_stream_error: self
                .last_stream_error
                .read()
                .map(|g| g.clone())
                .unwrap_or_default(),
        }
    }
}

fn now_ms() -> u64 {
    SystemTime::now()
        .duration_since(UNIX_EPOCH)
        .map(|d| d.as_millis() as u64)
        .unwrap_or(0)
}
