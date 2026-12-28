//! 稀疏分片 LRU 缓存池（固定内存上限 + 首尾分片钉住 + SingleFlight 去重）。

use crate::telemetry::TelemetryStore;
use bytes::Bytes;
use std::collections::HashMap;
use std::sync::Arc;
use tokio::sync::{watch, Mutex};

#[derive(Debug, Clone, PartialEq, Eq, Hash)]
pub struct ChunkKey {
    pub media_id: String,
    pub chunk_index: u64,
}

pub enum ChunkLookup {
    Hit(Bytes),
    InFlight(watch::Receiver<Option<Result<Bytes, String>>>),
    Miss(watch::Sender<Option<Result<Bytes, String>>>),
}

struct ReadyChunk {
    data: Bytes,
    last_access_tick: u64,
    pinned: bool,
}

struct PoolInner {
    ready: HashMap<ChunkKey, ReadyChunk>,
    in_flight: HashMap<ChunkKey, watch::Receiver<Option<Result<Bytes, String>>>>,
    current_bytes: usize,
    access_tick: u64,
}

pub struct ChunkPool {
    max_bytes: usize,
    telemetry: Arc<TelemetryStore>,
    inner: Mutex<PoolInner>,
}

impl ChunkPool {
    pub fn new(max_bytes: usize, telemetry: Arc<TelemetryStore>) -> Self {
        Self {
            max_bytes,
            telemetry,
            inner: Mutex::new(PoolInner {
                ready: HashMap::new(),
                in_flight: HashMap::new(),
                current_bytes: 0,
                access_tick: 0,
            }),
        }
    }

    /// 查询分片：命中直接返回、在途返回订阅者、未命中则登记在途任务并返回发送者。
    pub async fn lookup_or_claim(&self, key: ChunkKey) -> ChunkLookup {
        let mut guard = self.inner.lock().await;
        guard.access_tick += 1;
        let tick = guard.access_tick;

        if let Some(entry) = guard.ready.get_mut(&key) {
            entry.last_access_tick = tick;
            self.telemetry.record_cache_hit();
            return ChunkLookup::Hit(entry.data.clone());
        }

        if let Some(rx) = guard.in_flight.get(&key) {
            self.telemetry.record_cache_hit();
            return ChunkLookup::InFlight(rx.clone());
        }

        self.telemetry.record_cache_miss();
        let (tx, rx) = watch::channel(None);
        guard.in_flight.insert(key, rx);
        ChunkLookup::Miss(tx)
    }

    /// 写入已完成的分片并按需执行 LRU 淘汰（跳过 pinned 首尾分片）。
    pub async fn complete_success(
        &self,
        key: ChunkKey,
        data: Bytes,
        pinned: bool,
        tx: watch::Sender<Option<Result<Bytes, String>>>,
    ) {
        let mut guard = self.inner.lock().await;
        guard.in_flight.remove(&key);
        guard.access_tick += 1;
        let tick = guard.access_tick;

        let incoming = data.len();
        if let Some(old) = guard.ready.remove(&key) {
            guard.current_bytes = guard.current_bytes.saturating_sub(old.data.len());
        }

        // 在写入前尝试腾出空间：优先淘汰最久未使用的非 pinned 分片
        while guard.current_bytes + incoming > self.max_bytes {
            let victim = guard
                .ready
                .iter()
                .filter(|(_, v)| !v.pinned)
                .min_by_key(|(_, v)| v.last_access_tick)
                .map(|(k, _)| k.clone());

            match victim {
                Some(k) => {
                    if let Some(removed) = guard.ready.remove(&k) {
                        guard.current_bytes =
                            guard.current_bytes.saturating_sub(removed.data.len());
                    }
                }
                None => break, // 剩余全是 pinned 分片，停止淘汰
            }
        }

        guard.current_bytes += incoming;
        guard.ready.insert(
            key,
            ReadyChunk {
                data: data.clone(),
                last_access_tick: tick,
                pinned,
            },
        );

        self.telemetry
            .update_cache_usage(guard.ready.len(), guard.current_bytes as u64);

        let _ = tx.send(Some(Ok(data)));
    }

    /// 标记在途分片下载失败或取消，通知所有等待者并清理 in_flight 状态。
    pub async fn complete_failure(
        &self,
        key: &ChunkKey,
        err_msg: String,
        tx: watch::Sender<Option<Result<Bytes, String>>>,
    ) {
        let mut guard = self.inner.lock().await;
        guard.in_flight.remove(key);
        let _ = tx.send(Some(Err(err_msg)));
    }

    /// 判断分片是否已在缓存中或正在下载中（用于预读调度去重）。
    pub async fn is_cached_or_inflight(&self, key: &ChunkKey) -> bool {
        let guard = self.inner.lock().await;
        guard.ready.contains_key(key) || guard.in_flight.contains_key(key)
    }

    /// 切换活跃播放媒体时，解除其他历史媒体的首尾 `pinned` 标志，
    /// 避免连续自动连播多集后永久钉住的分片挤满缓存池。
    pub async fn unpin_other_media(&self, active_media_id: &str) {
        let mut guard = self.inner.lock().await;
        for (key, entry) in guard.ready.iter_mut() {
            if key.media_id != active_media_id && entry.pinned {
                entry.pinned = false;
            }
        }
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[tokio::test]
    async fn lru_eviction_preserves_pinned_head_and_tail() {
        let telemetry = Arc::new(TelemetryStore::new());
        let pool = ChunkPool::new(20, telemetry);

        let k0 = ChunkKey { media_id: "m1".into(), chunk_index: 0 };
        let k1 = ChunkKey { media_id: "m1".into(), chunk_index: 1 };
        let k2 = ChunkKey { media_id: "m1".into(), chunk_index: 2 };

        if let ChunkLookup::Miss(tx) = pool.lookup_or_claim(k0.clone()).await {
            pool.complete_success(k0.clone(), Bytes::from(vec![0u8; 8]), true, tx).await;
        }
        if let ChunkLookup::Miss(tx) = pool.lookup_or_claim(k1.clone()).await {
            pool.complete_success(k1.clone(), Bytes::from(vec![1u8; 8]), false, tx).await;
        }
        // k2 (8 bytes) pushes total to 24 > 20 -> must evict unpinned k1, NOT pinned k0
        if let ChunkLookup::Miss(tx) = pool.lookup_or_claim(k2.clone()).await {
            pool.complete_success(k2.clone(), Bytes::from(vec![2u8; 8]), true, tx).await;
        }

        assert!(matches!(pool.lookup_or_claim(k0).await, ChunkLookup::Hit(_)));
        assert!(matches!(pool.lookup_or_claim(k2).await, ChunkLookup::Hit(_)));
        assert!(matches!(pool.lookup_or_claim(k1).await, ChunkLookup::Miss(_)));
    }

    #[tokio::test]
    async fn unpin_other_media_allows_eviction_across_episodes() {
        let telemetry = Arc::new(TelemetryStore::new());
        let pool = ChunkPool::new(16, telemetry);

        let ep1_head = ChunkKey { media_id: "ep1".into(), chunk_index: 0 };
        let ep1_tail = ChunkKey { media_id: "ep1".into(), chunk_index: 9 };
        let ep2_head = ChunkKey { media_id: "ep2".into(), chunk_index: 0 };

        if let ChunkLookup::Miss(tx) = pool.lookup_or_claim(ep1_head.clone()).await {
            pool.complete_success(ep1_head.clone(), Bytes::from(vec![1u8; 8]), true, tx).await;
        }
        if let ChunkLookup::Miss(tx) = pool.lookup_or_claim(ep1_tail.clone()).await {
            pool.complete_success(ep1_tail.clone(), Bytes::from(vec![2u8; 8]), true, tx).await;
        }

        // 切到 ep2 后解除 ep1 首尾 pin，ep2_head 写入时应淘汰最久未用的 ep1_head
        pool.unpin_other_media("ep2").await;
        if let ChunkLookup::Miss(tx) = pool.lookup_or_claim(ep2_head.clone()).await {
            pool.complete_success(ep2_head.clone(), Bytes::from(vec![3u8; 8]), true, tx).await;
        }

        assert!(matches!(pool.lookup_or_claim(ep2_head).await, ChunkLookup::Hit(_)));
        assert!(matches!(pool.lookup_or_claim(ep1_head).await, ChunkLookup::Miss(_)));
    }
}
