#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""
把多个公开直播源合并进 assets/iptv.m3u，给每个频道补备用源。

做法：
  1. assets/iptv.base.m3u 是手工维护的主源表（唯一可信的频道名单和排序）；
  2. 从下面 UPSTREAM 里的公开仓库拉候选 url，按 tvg-id / 台名对齐到主源表的频道；
  3. 逐个探测候选 url，只保留当前能打开的，同一台最多补 MAX_BACKUP 条，且尽量换域名；
  4. 生成 assets/iptv.m3u = 主源表 + 追加的备用源行（同名同 group-title，App 里自动并成一个频道的多源）。

用法：
  python3 tools/build_sources.py            # 联网拉取 + 探测，输出 assets/iptv.m3u
  python3 tools/build_sources.py --no-probe # 只合并不探测（离线看看候选有多少）
"""

import os
import re
import sys
import time
import socket
import urllib.request
import urllib.error
import concurrent.futures as futures

ROOT = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
BASE = os.path.join(ROOT, "assets", "iptv.base.m3u")
OUT = os.path.join(ROOT, "assets", "iptv.m3u")
CACHE = os.path.join(ROOT, "tools", ".cache")

# 只给这两个分组补源：4K8K 和历年春晚在 App 里默认隐藏，补了也用不上
GROUPS = ("央视IPV4", "卫视IPV4")
MAX_BACKUP = 3
PROBE_TIMEOUT = 6.0
PROBE_WORKERS = 16   # 并发太高会被 CDN 限流，误判成死源
UA = "Mozilla/5.0 (Linux; Android 4.3) JianYue"

UPSTREAM = [
    ("frankwuzp", "https://raw.githubusercontent.com/frankwuzp/iptv-cn/main/tv-ipv4-cn.m3u", "m3u"),
    ("frankwuzp-2204", "https://raw.githubusercontent.com/frankwuzp/iptv-cn/main/tv-ipv4-2204.m3u", "m3u"),
    ("BurningC4", "https://raw.githubusercontent.com/BurningC4/Chinese-IPTV/master/TV-IPV4.m3u", "m3u"),
    ("hujingguang", "https://raw.githubusercontent.com/hujingguang/ChinaIPTV/main/cnTV1_ALL.m3u8", "m3u"),
    ("xisohi", "https://raw.githubusercontent.com/xisohi/CHINA-IPTV/main/TV/live.txt", "txt"),
]


def norm(s):
    s = (s or "").strip().replace(" ", "").replace("-", "").upper()
    return s.replace("PLUS", "+")


def fetch(name, url, kind):
    os.makedirs(CACHE, exist_ok=True)
    path = os.path.join(CACHE, name + "." + kind)
    try:
        req = urllib.request.Request(url, headers={"User-Agent": UA})
        data = urllib.request.urlopen(req, timeout=30).read()
        open(path, "wb").write(data)
        print("  fetched %-16s %6d bytes" % (name, len(data)))
        return path
    except Exception as e:
        print("  fetch %-16s FAILED: %s" % (name, e))
        return path if os.path.exists(path) else None


def parse_file(path, kind):
    """返回 [(台名, tvg-id, url)]"""
    out = []
    if not path:
        return out
    text = open(path, encoding="utf-8", errors="ignore").read().splitlines()
    if kind == "m3u":
        pend = None
        for line in text:
            line = line.strip()
            if line.startswith("#EXTINF"):
                tid = re.search(r'tvg-id="([^"]*)"', line)
                pend = (line.split(",")[-1].strip(), tid.group(1) if tid else "")
            elif line and not line.startswith("#") and pend:
                out.append((pend[0], pend[1], line))
                pend = None
    else:
        for line in text:
            line = line.strip()
            if not line or line.endswith("#genre#") or "," not in line:
                continue
            name, url = line.split(",", 1)
            if url.strip().startswith("http"):
                out.append((name.strip(), "", url.strip()))
    return out


# cztvcloud 的 lantian 频道是浙江各县市台，上游常把它挂到别的卫视名下（如黑龙江卫视→余姚台）
BLACKLIST = ("cztvcloud.com/channels/lantian/",)


URL_OK = re.compile(r"^https?://[A-Za-z0-9._~:/?#\[\]@!&'()*+,;=%-]+$")


def usable(url):
    if not url.startswith("http"):
        return False
    if not URL_OK.match(url):        # 挡掉 "...$LR•IPV4『线路20』" 这类拼接垃圾
        return False
    for bad in BLACKLIST:
        if bad in url:
            return False
    if "[" in url or "]" in url:      # IPv6 字面量，老机器没路由
        return False
    if "rtp://" in url or "udp://" in url:
        return False
    return True


def host(url):
    m = re.match(r"https?://([^/:]+)", url)
    return m.group(1) if m else ""


def probe(url):
    """打开取前 1KB，失败再等 0.6s 重试一次（限流造成的假死很常见）"""
    r = probe_once(url)
    if not r[2]:
        time.sleep(0.6)
        r = probe_once(url)
    return r


def probe_once(url):
    t0 = time.time()
    try:
        req = urllib.request.Request(url, headers={"User-Agent": UA, "Range": "bytes=0-1024"})
        r = urllib.request.urlopen(req, timeout=PROBE_TIMEOUT)
        body = r.read(1024)
        ctype = (r.headers.get("Content-Type") or "").lower()
        code = r.getcode()
        r.close()
        if code not in (200, 206):
            return url, time.time() - t0, False
        if "text/html" in ctype or body.lstrip()[:15].lower().startswith(b"<!doctype"):
            return url, time.time() - t0, False
        if b"#EXTM3U" not in body and "mpegurl" not in ctype and "octet-stream" not in ctype:
            # 直播多是 TS/ m3u8，这里只挡明显返回网页的
            pass
        return url, time.time() - t0, True
    except Exception:
        return url, time.time() - t0, False


def load_base():
    text = open(BASE, encoding="utf-8").read().splitlines()
    chans = []
    pending = None
    for line in text:
        line = line.strip()
        if line.startswith("#EXTINF"):
            m = re.search(r'group-title="([^"]*)"', line)
            tid = re.search(r'tvg-id="([^"]*)"', line)
            pending = {
                "group": m.group(1) if m else "",
                "tvg": tid.group(1) if tid else "",
                "name": line.split(",")[-1].strip(),
            }
        elif line and not line.startswith("#") and pending:
            ch = dict(pending)
            ch["url"] = line
            chans.append(ch)
            pending = None
    return text, chans


def main():
    do_probe = "--no-probe" not in sys.argv
    text, chans = load_base()
    print("主源表 %d 个频道（补源范围 %s）" % (len(chans), "/".join(GROUPS)))

    print("拉取候选源：")
    entries = []
    for name, url, kind in UPSTREAM:
        entries += parse_file(fetch(name, url, kind), kind)
    print("候选条目 %d 条" % len(entries))

    by_id, by_name = {}, {}
    for n, tid, u in entries:
        if not usable(u):
            continue
        if tid:
            by_id.setdefault(norm(tid), []).append(u)
        by_name.setdefault(norm(n), []).append(u)

    plan = []
    for ch in chans:
        if ch["group"] not in GROUPS:
            continue
        cands = []
        if ch["tvg"]:
            cands += by_id.get(norm(ch["tvg"]), [])
        cands += by_name.get(norm(ch["name"]), [])
        cands = [u for u in dict.fromkeys(cands) if u != ch["url"]]
        if cands:
            plan.append((ch, cands))

    print("有候选的频道 %d 个" % len(plan))

    urls = sorted({u for _, c in plan for u in c})
    print("待探测 url %d 条" % len(urls))
    results = {}
    if do_probe and urls:
        t0 = time.time()
        with futures.ThreadPoolExecutor(PROBE_WORKERS) as ex:
            for u, cost, ok in ex.map(probe, urls):
                results[u] = (ok, cost)
        print("探测完成 %.1fs，可用 %d / %d" % (time.time() - t0,
              sum(1 for v in results.values() if v[0]), len(urls)))
    else:
        results = {u: (True, 0.0) for u in urls}

    # 逐台挑备用源：可用 + 域名尽量别重复（主源域名先占坑）
    lines = []
    stats = []
    for ch, cands in plan:
        keep = []
        hosts = {host(ch["url"])}
        for u in sorted(cands, key=lambda x: results.get(x, (False, 9e9))[1]):
            if not results.get(u, (False, 0))[0]:
                continue
            h = host(u)
            if h in hosts:
                continue
            hosts.add(h)
            keep.append(u)
            if len(keep) >= MAX_BACKUP:
                break
        if not keep:
            continue
        stats.append((ch["name"], len(keep)))
        for u in keep:
            lines.append('#EXTINF:-1 tvg-id="%s" group-title="%s",%s' % (ch["tvg"], ch["group"], ch["name"]))
            lines.append(u)
        lines.append("")

    body = "\n".join(text).rstrip() + "\n\n# ---- 以下为自动补充的备用源（tools/build_sources.py 生成，勿手改）----\n"
    body += "\n".join(lines).rstrip() + "\n"
    open(OUT, "w", encoding="utf-8").write(body)

    have = sum(1 for s in stats)
    print("\n补到备用源的频道 %d / %d" % (have, len([c for c in chans if c["group"] in GROUPS])))
    print("共追加 %d 条备用 url，输出 %s (%d bytes)" % (len(lines) // 2, OUT, len(body)))
    zero = [c["name"] for c in chans if c["group"] in GROUPS and c["name"] not in {s[0] for s in stats}]
    print("没补到的：", "、".join(zero))


if __name__ == "__main__":
    main()
