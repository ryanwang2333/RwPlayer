//! EOF 末尾分片主尾分离策略。
//!
//! 夸克 CDN 对结束字节刚好等于 `FileSize - 1` 的 Range 请求会触发 ~102 KB/s 限速。
//! 本模块将命中 EOF 的末尾分片 `[start, file_size - 1]` 拆分为：
//! 1. 高速主段 `[start, file_size - 1 - eof_guard]`（跑满 7.8–20.1 MB/s）
//! 2. 极小尾刺段 `[file_size - eof_guard, file_size - 1]`（即便限速耗时也在亚秒级）

#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub struct ByteRange {
    pub start: u64,
    pub end: u64, // inclusive
    pub is_tail_spike: bool,
}

impl ByteRange {
    pub fn len(&self) -> u64 {
        self.end.saturating_sub(self.start) + 1
    }

    pub fn is_empty(&self) -> bool {
        self.start > self.end
    }

    pub fn to_header_value(&self) -> String {
        format!("bytes={}-{}", self.start, self.end)
    }
}

/// 根据文件总大小与 `eof_guard_bytes` 规划单个逻辑分片对应的上游有界 Range 列表。
pub fn plan_upstream_ranges(
    chunk_start: u64,
    chunk_end: u64,
    file_size: u64,
    eof_guard_bytes: u64,
) -> Vec<ByteRange> {
    if file_size == 0 || chunk_start > chunk_end || chunk_start >= file_size {
        return Vec::new();
    }

    let clamped_end = chunk_end.min(file_size - 1);
    let hits_eof = clamped_end == file_size - 1;

    if !hits_eof || eof_guard_bytes == 0 {
        return vec![ByteRange {
            start: chunk_start,
            end: clamped_end,
            is_tail_spike: false,
        }];
    }

    let chunk_len = clamped_end - chunk_start + 1;
    // 如果整个分片本身就不大于 eof_guard_bytes，直接发单次尾刺请求即可。
    if chunk_len <= eof_guard_bytes {
        return vec![ByteRange {
            start: chunk_start,
            end: clamped_end,
            is_tail_spike: true,
        }];
    }

    let split_point = file_size - eof_guard_bytes; // 尾刺段起点
    let main_end = split_point - 1;

    vec![
        ByteRange {
            start: chunk_start,
            end: main_end,
            is_tail_spike: false,
        },
        ByteRange {
            start: split_point,
            end: clamped_end,
            is_tail_spike: true,
        },
    ]
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn non_eof_chunk_stays_single() {
        let ranges = plan_upstream_ranges(0, 16 * 1024 * 1024 - 1, 100 * 1024 * 1024, 1);
        assert_eq!(ranges.len(), 1);
        assert_eq!(ranges[0].start, 0);
        assert_eq!(ranges[0].end, 16 * 1024 * 1024 - 1);
        assert!(!ranges[0].is_tail_spike);
    }

    #[test]
    fn eof_chunk_splits_with_1_byte_guard() {
        let size = 50 * 1024 * 1024;
        let start = 32 * 1024 * 1024;
        let ranges = plan_upstream_ranges(start, size - 1, size, 1);
        assert_eq!(ranges.len(), 2);
        assert_eq!(ranges[0].start, start);
        assert_eq!(ranges[0].end, size - 2);
        assert!(!ranges[0].is_tail_spike);
        assert_eq!(ranges[1].start, size - 1);
        assert_eq!(ranges[1].end, size - 1);
        assert!(ranges[1].is_tail_spike);
        assert_eq!(ranges[0].len() + ranges[1].len(), size - start);
    }

    #[test]
    fn eof_chunk_splits_with_64k_guard() {
        let size = 40 * 1024 * 1024;
        let start = 32 * 1024 * 1024;
        let ranges = plan_upstream_ranges(start, size - 1, size, 65536);
        assert_eq!(ranges.len(), 2);
        assert_eq!(ranges[0].end, size - 65537);
        assert_eq!(ranges[1].start, size - 65536);
        assert_eq!(ranges[1].end, size - 1);
        assert_eq!(ranges[0].len() + ranges[1].len(), size - start);
    }

    #[test]
    fn tiny_file_smaller_than_guard() {
        let ranges = plan_upstream_ranges(0, 100, 101, 65536);
        assert_eq!(ranges.len(), 1);
        assert!(ranges[0].is_tail_spike);
        assert_eq!(ranges[0].start, 0);
        assert_eq!(ranges[0].end, 100);
    }
}
