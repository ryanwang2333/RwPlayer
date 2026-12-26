#!/usr/bin/env python3
"""
Phase 0 协议探测脚本：测试夸克 CDN 对接近文件末尾 (EOF) 的有界 Range 限速阈值。

用法示例:
    python tools/quark_eof_probe.py --url "https://dl-c-zb-u.drive.quark.cn/..." --sample-mb 4

说明:
- 强制仅使用 IPv4 建连，规避 IPv6 21s 建连黑洞。
- 不发送 Referer / Authorization / Cookie，仅保留干净的 Range 与 User-Agent。
- 对比测试：文件前部有界分片、距 EOF 差 1 字节 (S-2)、差 64KB、差 1MB、以及直接到 EOF (S-1) 的速率。
"""

import argparse
import http.client
import socket
import ssl
import time
from urllib.parse import urlparse


class IPv4HTTPSConnection(http.client.HTTPSConnection):
    """强制使用 IPv4 (AF_INET) 建连的 HTTPSConnection。"""

    def connect(self):
        addrs = socket.getaddrinfo(self.host, self.port, socket.AF_INET, socket.SOCK_STREAM)
        if not addrs:
            raise OSError(f"No IPv4 address found for {self.host}")
        af, socktype, proto, _, sockaddr = addrs[0]
        sock = socket.socket(af, socktype, proto)
        sock.settimeout(self.timeout)
        sock.connect(sockaddr)
        self.sock = self._context.wrap_socket(sock, server_hostname=self.host)


def make_connection(parsed, timeout=15):
    if parsed.scheme == "https":
        ctx = ssl.create_default_context()
        return IPv4HTTPSConnection(parsed.hostname, parsed.port or 443, timeout=timeout, context=ctx)
    return http.client.HTTPConnection(parsed.hostname, parsed.port or 80, timeout=timeout)


def resolve_direct_url(url: str, max_redirects: int = 5) -> str:
    """手动跟随 302 跳转并剥离 Referer / Authorization。"""
    current = url
    for _ in range(max_redirects):
        parsed = urlparse(current)
        conn = make_connection(parsed)
        path = parsed.path + (f"?{parsed.query}" if parsed.query else "")
        conn.request("GET", path, headers={"User-Agent": "Mozilla/5.0", "Range": "bytes=0-0"})
        resp = conn.getresponse()
        resp.read()
        loc = resp.getheader("Location")
        conn.close()
        if resp.status in (301, 302, 303, 307, 308) and loc:
            current = loc
            continue
        return current
    return current


def probe_file_size(url: str) -> int:
    parsed = urlparse(url)
    conn = make_connection(parsed)
    path = parsed.path + (f"?{parsed.query}" if parsed.query else "")
    conn.request("GET", path, headers={"User-Agent": "Mozilla/5.0", "Range": "bytes=0-0"})
    resp = conn.getresponse()
    resp.read()
    content_range = resp.getheader("Content-Range", "")
    conn.close()
    if "/" not in content_range:
        raise RuntimeError(f"无法从 Content-Range 解析文件大小: status={resp.status}, header={content_range!r}")
    return int(content_range.split("/")[-1])


def bench_range(url: str, start: int, end: int, read_cap_bytes: int, max_seconds: float = 8.0):
    parsed = urlparse(url)
    conn = make_connection(parsed)
    path = parsed.path + (f"?{parsed.query}" if parsed.query else "")
    t0 = time.perf_counter()
    conn.request("GET", path, headers={"User-Agent": "Mozilla/5.0", "Range": f"bytes={start}-{end}"})
    resp = conn.getresponse()
    ttfb = time.perf_counter() - t0
    if resp.status not in (200, 206):
        body = resp.read(256)
        conn.close()
        return resp.status, ttfb, 0, 0.0, body.decode("utf-8", errors="ignore")

    received = 0
    t_read_start = time.perf_counter()
    while received < read_cap_bytes:
        chunk = resp.read(min(256 * 1024, read_cap_bytes - received))
        if not chunk:
            break
        received += len(chunk)
        if time.perf_counter() - t_read_start >= max_seconds:
            break
    elapsed = max(time.perf_counter() - t_read_start, 1e-6)
    conn.close()
    speed_mbs = (received / (1024 * 1024)) / elapsed
    return resp.status, ttfb, received, speed_mbs, ""


def main():
    parser = argparse.ArgumentParser(description="探测夸克 CDN 尾片 Range 限速边界")
    parser.add_argument("--url", required=True, help="OpenList 302 链接或夸克 CDN 直链")
    parser.add_argument("--window-mb", type=int, default=16, help="单次有界 Range 窗口大小 (MB)")
    parser.add_argument("--sample-mb", type=int, default=4, help="每次测试最多读取多少 MB 即停止计时")
    args = parser.parse_args()

    direct_url = resolve_direct_url(args.url)
    parsed = urlparse(direct_url)
    print(f"[INFO] 命中直链域名: {parsed.hostname}")

    file_size = probe_file_size(direct_url)
    print(f"[INFO] 文件大小: {file_size:,} bytes ({file_size / (1024 * 1024):.2f} MB)\n")

    win = args.window_mb * 1024 * 1024
    cap = args.sample_mb * 1024 * 1024

    cases = [
        ("前部有界分片 (0..16MB)", 0, min(win - 1, file_size - 2)),
        ("距 EOF 差 1 字节 (S-2)", max(0, file_size - win - 1), file_size - 2),
        ("距 EOF 差 64 KB", max(0, file_size - win - 65536), max(0, file_size - 1 - 65536)),
        ("距 EOF 差 1 MB", max(0, file_size - win - 1048576), max(0, file_size - 1 - 1048576)),
        ("直接命中 EOF (S-1)", max(0, file_size - win), file_size - 1),
    ]

    for name, start, end in cases:
        if start > end:
            print(f"[SKIP] {name}: 文件过小")
            continue
        status, ttfb, got, speed, err = bench_range(direct_url, start, end, cap)
        if err:
            print(f"[FAIL] {name:24s} | HTTP {status} | {err}")
        else:
            print(f"[OK]   {name:24s} | HTTP {status} | TTFB {ttfb:.2f}s | 读取 {got / (1024*1024):.2f} MB | 速率 {speed:.2f} MB/s")


if __name__ == "__main__":
    main()
