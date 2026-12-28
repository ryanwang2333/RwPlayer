//! 稀疏分片 LRU 缓存池（固定内存上限 + 首尾分片钉住 + SingleFlight 边收边吐）。

use crate::telemetry::TelemetryStore;
use bytes::{Bytes, BytesMut};
use std::collections::HashMap;
use std::sync::{Arc, Mutex as StdMutex};
use tokio::sync::{Mutex, Notify};

#[derive(Debug, Clone, PartialEq, Eq, Hash)]
pub struct ChunkKey {
    pub media_id: String,
    pub chunk_index: u64,
}

struct StreamingInner {
    chunks: Vec<Bytes>,
    downloaded: usize,
    result: Option<Result<(), String>>,
}

/// 在途分片的实时共享缓冲：支持上游边收边写、下游边收边读，整片完整后才 commit 进 LRU 池。
pub struct StreamingBuffer {
    inner: StdMutex<StreamingInner>,
    notify: Notify,
}

impl Default for StreamingBuffer {
    fn default() -> Self {
        Self::new()
    }
}

impl StreamingBuffer {
    pub fn new() -> Self {
        Self {
            inner: StdMutex::new(StreamingInner {
                chunks: Vec::new(),
                downloaded: 0,
                result: None,
            }),
            notify: Notify::new(),
        }
    }

    pub fn push(&self, piece: Bytes) {
        if piece.is_empty() {
            return;
        }
        if let Ok(mut guard) = self.inner.lock() {
            guard.downloaded += piece.len();
            guard.chunks.push(piece);
        }
        self.notify.notify_waiters();
    }

    pub fn downloaded(&self) -> usize {
        self.inner.lock().map(|g| g.downloaded).unwrap_or(0)
    }

    pub fn assemble_bytes(&self) -> Bytes {
        let Ok(guard) = self.inner.lock() else {
            return Bytes::new();
        };
        if guard.chunks.is_empty() {
            return Bytes::new();
        }
        if guard.chunks.len() == 1 {
            return guard.chunks[0].clone();
        }
        let mut combined = BytesMut::with_capacity(guard.downloaded);
        for c in &guard.chunks {
            combined.extend_from_slice(c);
        }
        combined.freeze()
    }

    pub fn finish_ok(&self) {
        if let Ok(mut guard) = self.inner.lock() {
            if guard.result.is_none() {
                guard.result = Some(Ok(()));
            }
        }
        self.notify.notify_waiters();
    }

    pub fn finish_err(&self, msg: String) {
        if let Ok(mut guard) = self.inner.lock() {
            if guard.result.is_none() {
                guard.result = Some(Err(msg));
            }
        }
        self.notify.notify_waiters();
    }

    /// 等待并读取从 `offset` 起的最多 `max_len` 字节；
    /// - `Ok(Some(bytes))`: 已就绪切片；
    /// - `Ok(None)`: 分片已完整结束且 `offset >= downloaded`；
    /// - `Err(msg)`: 上游拉取失败（不完整分片不会进入 LRU 池）。
    pub async fn read_at(&self, offset: usize, max_len: usize) -> Result<Option<Bytes>, String> {
        loop {
            let notified = self.notify.notified();
            tokio::pin!(notified);
            // 必须在检查锁内状态前注册 waiter，杜绝释放锁与 await 之间的丢唤醒
            notified.as_mut().enable();

            {
                let guard = self.inner.lock().map_err(|_| "stream buffer lock poisoned".to_string())?;
                if let Some(Err(msg)) = &guard.result {
                    return Err(msg.clone());
                }
                if offset < guard.downloaded {
                    let mut pos = 0usize;
                    for piece in &guard.chunks {
                        let end = pos + piece.len();
                        if offset < end {
                            let start_in = offset - pos;
                            let take = (piece.len() - start_in).min(max_len);
                            return Ok(Some(piece.slice(start_in..start_in + take)));
                        }
                        pos = end;
                    }
                }
                if guard.result.is_some() {
                    return Ok(None);
                }
            }

            notified.await;
        }
    }
}

pub enum ChunkHandle {
    Ready(Bytes),
    Streaming(Arc<StreamingBuffer>),
}

pub enum ChunkLookup {
    Hit(Bytes),
    InFlight(Arc<StreamingBuffer>),
    Miss(Arc<StreamingBuffer>),
}

struct ReadyChunk {
    data: Bytes,
    last_access_tick: u64,
    pinned: bool,
}

struct PoolInner {
    ready: HashMap<ChunkKey, ReadyChunk>,
    in_flight: HashMap<ChunkKey, Arc<StreamingBuffer>>,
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

    /// 查询分片：命中直接返回、在途返回共享流缓冲、未命中则登记在途任务并返回新缓冲。
    pub async fn lookup_or_claim(&self, key: ChunkKey) -> ChunkLookup {
        let mut guard = self.inner.lock().await;
        guard.access_tick += 1;
        let tick = guard.access_tick;

        if let Some(entry) = guard.ready.get_mut(&key) {
            entry.last_access_tick = tick;
            self.telemetry.record_cache_hit();
            return ChunkLookup::Hit(entry.data.clone());
        }

        if let Some(buf) = guard.in_flight.get(&key) {
            self.telemetry.record_cache_hit();
            return ChunkLookup::InFlight(Arc::clone(buf));
        }

        self.telemetry.record_cache_miss();
        let buf = Arc::new(StreamingBuffer::new());
        guard.in_flight.insert(key, Arc::clone(&buf));
        ChunkLookup::Miss(buf)
    }

    /// 写入已完成的分片并按需执行 LRU 淘汰（跳过 pinned 首尾分片）。
    pub async fn complete_success(
        &self,
        key: ChunkKey,
        data: Bytes,
        pinned: bool,
        buf: Arc<StreamingBuffer>,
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
                data,
                last_access_tick: tick,
                pinned,
            },
        );

        self.telemetry
            .update_cache_usage(guard.ready.len(), guard.current_bytes as u64);

        buf.finish_ok();
    }

    /// 标记在途分片下载失败或取消，通知所有等待者并清理 in_flight 状态。
    pub async fn complete_failure(
        &self,
        key: &ChunkKey,
        err_msg: String,
        buf: Arc<StreamingBuffer>,
    ) {
        let mut guard = self.inner.lock().await;
        guard.in_flight.remove(key);
        buf.finish_err(err_msg);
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

        if let ChunkLookup::Miss(buf) = pool.lookup_or_claim(k0.clone()).await {
            pool.complete_success(k0.clone(), Bytes::from(vec![0u8; 8]), true, buf).await;
        }
        if let ChunkLookup::Miss(buf) = pool.lookup_or_claim(k1.clone()).await {
            pool.complete_success(k1.clone(), Bytes::from(vec![1u8; 8]), false, buf).await;
        }
        // k2 (8 bytes) pushes total to 24 > 20 -> must evict unpinned k1, NOT pinned k0
        if let ChunkLookup::Miss(buf) = pool.lookup_or_claim(k2.clone()).await {
            pool.complete_success(k2.clone(), Bytes::from(vec![2u8; 8]), true, buf).await;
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

        if let ChunkLookup::Miss(buf) = pool.lookup_or_claim(ep1_head.clone()).await {
            pool.complete_success(ep1_head.clone(), Bytes::from(vec![1u8; 8]), true, buf).await;
        }
        if let ChunkLookup::Miss(buf) = pool.lookup_or_claim(ep1_tail.clone()).await {
            pool.complete_success(ep1_tail.clone(), Bytes::from(vec![2u8; 8]), true, buf).await;
        }

        // 切到 ep2 后解除 ep1 首尾 pin，ep2_head 写入时应淘汰最久未用的 ep1_head
        pool.unpin_other_media("ep2").await;
        if let ChunkLookup::Miss(buf) = pool.lookup_or_claim(ep2_head.clone()).await {
            pool.complete_success(ep2_head.clone(), Bytes::from(vec![3u8; 8]), true, buf).await;
        }

        assert!(matches!(pool.lookup_or_claim(ep2_head).await, ChunkLookup::Hit(_)));
        assert!(matches!(pool.lookup_or_claim(ep1_head).await, ChunkLookup::Miss(_)));
    }

    #[tokio::test]
    async fn streaming_buffer_delivers_bytes_before_finish() {
        let buf = Arc::new(StreamingBuffer::new());
        let reader_buf = Arc::clone(&buf);
        let reader = tokio::spawn(async move {
            let first = reader_buf.read_at(0, 1024).await.unwrap().unwrap();
            assert_eq!(first.as_ref(), b"hello ");
            let second = reader_buf.read_at(6, 1024).await.unwrap().unwrap();
            assert_eq!(second.as_ref(), b"world");
            assert!(reader_buf.read_at(11, 1024).await.unwrap().is_none());
        });

        buf.push(Bytes::from_static(b"hello "));
        tokio::task::yield_now().await;
        buf.push(Bytes::from_static(b"world"));
        buf.finish_ok();
        reader.await.unwrap();
    }
}
