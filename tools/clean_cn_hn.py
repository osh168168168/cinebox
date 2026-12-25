#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""
清理 docs/lists/cn-hn.m3u 中的广告源 / 假 4K-8K 源 / 已失效源。

背景：这些条目按频道名标成「4K / 8K 超高清」，实际打开是养生壶带货广告、
循环宣传片、NoSuchKey 报错或根本连不上；也有的标 4K 实际只有 720p。
只剔除确认有问题的条目，真实可播的 4K（如苏州 4K）和普通高清源一律保留。

用法：
    python3 tools/clean_cn_hn.py [--check]

    --check  只检查不写文件；若文件里仍有待剔除条目，退出码 1。
"""

import sys
from pathlib import Path

M3U_PATH = Path(__file__).resolve().parent.parent / "docs" / "lists" / "cn-hn.m3u"

# 已实测确认有问题的 URL（子串匹配）
BAD_URL_PARTS = [
    # CCTV-4K / 8K 中转：107.150.60.122 上的 cctv4ka 返回 503/超时，cctv8k 超时
    "107.150.60.122/live/cctv4ka",
    "107.150.60.122/live/cctv8k",
    # 打着 4K 名义实际是贵州卫视养生壶带货广告
    "gslb/dsdqbv/cctv4k",
    "20261203zbtest",
    # 标 4K 实际 720p
    "104.152.209.49:8181/720p/cctv4k",
    # 东方卫视 4K：bestv 返回 NoSuchKey
    "bp-resource-dfl.bestv.cn/148/3/video",
    # 河北 4K：宣传片循环占位
    "hebtv.com:443/live/live101",
    "hebtv.com/live/live101",
]


def is_bad(url: str) -> bool:
    return any(part in url for part in BAD_URL_PARTS)


def parse_pairs(lines):
    """把 m3u 拆成 (EXTINF 行, URL 行) 对，其余行（如 #EXTM3U）原样保留。"""
    out = []          # 元素为 ("raw", line) 或 ("pair", (extinf, url))
    i = 0
    while i < len(lines):
        line = lines[i]
        if line.startswith("#EXTINF") and i + 1 < len(lines):
            out.append(("pair", (line, lines[i + 1])))
            i += 2
            continue
        out.append(("raw", line))
        i += 1
    return out


def clean(text: str):
    lines = text.split("\n")
    trailing_newline = text.endswith("\n")
    if trailing_newline:
        lines = lines[:-1]

    kept, dropped = [], []
    for kind, item in parse_pairs(lines):
        if kind == "pair":
            extinf, url = item
            if is_bad(url):
                dropped.append((extinf, url))
                continue
            kept.append(extinf)
            kept.append(url)
        else:
            kept.append(item)

    result = "\n".join(kept)
    if trailing_newline:
        result += "\n"
    return result, dropped


def main() -> int:
    check_only = "--check" in sys.argv

    if not M3U_PATH.exists():
        print(f"找不到清单文件: {M3U_PATH}")
        return 2

    original = M3U_PATH.read_text(encoding="utf-8")
    cleaned, dropped = clean(original)

    for extinf, url in dropped:
        print(f"剔除: {extinf}  ->  {url}")

    if not dropped:
        print("清单已是清理后的状态，无需修改。")
        return 0

    if check_only:
        print(f"仍有 {len(dropped)} 条待剔除条目。")
        return 1

    M3U_PATH.write_text(cleaned, encoding="utf-8")
    pairs = cleaned.count("#EXTINF")
    print(f"已剔除 {len(dropped)} 条，剩余 {pairs} 个频道，写入 {M3U_PATH}")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
