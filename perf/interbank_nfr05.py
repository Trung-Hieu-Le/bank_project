#!/usr/bin/env python3
"""Đo NFR-05: p95 của `POST /interbank/transfers` theo kịch bản của đối tác giả lập.

Chỉ dùng thư viện chuẩn; chỉ chạy với môi trường compose cục bộ (profile app + interbank).
  PERF_PASSWORD=<mật khẩu> python3 -I perf/interbank_nfr05.py [--base ...] [--sim ...]
Mỗi lần chạy đăng ký người dùng mới và nạp tiền bằng lệnh đến giả (`/demo/inbound`).
"""

import argparse
import concurrent.futures
import http.client
import json
import os
import pathlib
import random
import sys
import threading
import time
import uuid
from urllib.parse import urlsplit

LOCAL = {"127.0.0.1", "localhost", "::1"}
local = threading.local()


def call(base, method, path, body=None, token=None, headers=None):
    """Trả (status, json, giây). Giữ kết nối theo từng thread."""
    url = urlsplit(base)
    pool = local.__dict__.setdefault("pool", {})
    head = {"Content-Type": "application/json", **(headers or {})}
    if token:
        head["Authorization"] = "Bearer " + token
    data = None if body is None else json.dumps(body)
    conn = pool.get(base) or http.client.HTTPConnection(url.hostname, url.port, timeout=60)
    pool[base] = conn
    start = time.perf_counter()
    try:
        conn.request(method, url.path + path, data, head)
        response = conn.getresponse()
        raw = response.read()
    except (OSError, http.client.HTTPException) as e:
        conn.close()
        pool.pop(base, None)
        return 0, {"code": type(e).__name__}, time.perf_counter() - start
    elapsed = time.perf_counter() - start
    try:
        return response.status, json.loads(raw) if raw else None, elapsed
    except ValueError:
        return response.status, None, elapsed


def must(result, *statuses):
    status, body, _ = result
    if status not in statuses:
        sys.exit(f"Chuẩn bị dữ liệu thất bại: HTTP {status} {(body or {}).get('code')}")
    return body


def setup_user(args, password, phone):
    must(call(args.base, "POST", "/auth/register",
              {"phone": phone, "password": password, "displayName": "Perf User"}), 201)
    token = login(args, password, phone)
    accounts = must(call(args.base, "GET", "/accounts", token=token), 200)
    if not accounts:
        must(call(args.base, "POST", "/accounts", token=token,
                  headers={"Idempotency-Key": uuid.uuid4().hex}), 201)
        accounts = must(call(args.base, "GET", "/accounts", token=token), 200)
    account = accounts[0]["accountId"]
    number = must(call(args.base, "GET", f"/accounts/{account}/number", token=token), 200)
    inbound = must(call(args.sim, "POST", "/demo/inbound",
                        {"bankCode": "DEMOB", "accountNumber": number["accountNumber"],
                         "amount": "1000000", "note": "nap tien do tai"}), 200)
    if inbound["attempts"][0].get("result") != "ACCEPTED":
        sys.exit("Nạp tiền bị từ chối hoặc gateway chưa sẵn sàng; đợi các service healthy rồi chạy lại")
    return {"phone": phone, "account": account}


def login(args, password, phone):
    return must(call(args.base, "POST", "/auth/login", {"phone": phone, "password": password}), 200)[
        "accessToken"]


def create(args, user):
    status, body, elapsed = call(
        args.base, "POST", "/interbank/transfers",
        {"sourceAccountId": user["account"], "bankCode": "DEMOB", "accountNumber": "123456789",
         "amount": "1000", "note": "do tai"},
        token=user["token"], headers={"Idempotency-Key": uuid.uuid4().hex})
    code = (body or {}).get("code") or (body or {}).get("status")
    return status, code, elapsed


def percentile(sorted_ms, p):
    """Nearest-rank."""
    return sorted_ms[max(0, -(-len(sorted_ms) * p // 100) - 1)]


def run(args, users, count):
    with concurrent.futures.ThreadPoolExecutor(args.concurrency) as pool:
        start = time.perf_counter()
        results = list(pool.map(lambda i: create(args, users[i % len(users)]), range(count)))
        return results, time.perf_counter() - start


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("--base", default="http://127.0.0.1:18081/api")
    ap.add_argument("--sim", default="http://127.0.0.1:18083")
    ap.add_argument("--users", type=int, default=100)
    ap.add_argument("--requests", type=int, default=600, help="số mẫu mỗi kịch bản")
    ap.add_argument("--concurrency", type=int, default=10)
    ap.add_argument("--scenarios", default="SUCCESS,DELAY,NO_REPLY")
    args = ap.parse_args()
    if any(urlsplit(u).hostname not in LOCAL for u in (args.base, args.sim)):
        sys.exit("Chỉ chạy với máy cục bộ")
    password = os.environ.get("PERF_PASSWORD") or sys.exit("Đặt PERF_PASSWORD")
    scenarios = args.scenarios.split(",")
    # 1 mẫu làm nóng + mẫu đo trong một cửa sổ rate limit (mặc định 10 lệnh/phút/người).
    if 1 + -(-args.requests // args.users) > 10:
        print("Cảnh báo: số mẫu mỗi người có thể vượt rate limit; tăng --users", file=sys.stderr)

    prefix = f"09{random.randrange(10, 99)}{random.randrange(100, 999)}"
    set_scenario(args, "SUCCESS")
    with concurrent.futures.ThreadPoolExecutor(4) as pool:
        users = list(pool.map(lambda i: setup_user(args, password, f"{prefix}{i:03d}"),
                              range(args.users)))
    print(f"Đã chuẩn bị {len(users)} người dùng")

    summary = []
    try:
        for n, scenario in enumerate(scenarios):
            for user in users:
                user["token"] = login(args, password, user["phone"])
            if n == 0:
                run(args, users, len(users))  # làm nóng JVM, không tính
            print("Chờ 61 giây cho cửa sổ rate limit")
            time.sleep(61)
            local.__dict__.clear()  # server đã đóng kết nối keep-alive trong lúc chờ
            set_scenario(args, scenario)
            results, wall = run(args, users, args.requests)
            set_scenario(args, "SUCCESS")
            ms = sorted(r[2] * 1000 for r in results)
            codes = {}
            for status, code, _ in results:
                codes[f"{status} {code}"] = codes.get(f"{status} {code}", 0) + 1
            row = {
                "scenario": scenario, "samples": len(results), "concurrency": args.concurrency,
                "rps": round(len(results) / wall, 1),
                "p50_ms": round(percentile(ms, 50)), "p95_ms": round(percentile(ms, 95)),
                "p99_ms": round(percentile(ms, 99)), "max_ms": round(ms[-1]),
                "errors": sum(1 for r in results if r[0] not in (200, 202)), "responses": codes,
            }
            summary.append(row)
            print(json.dumps(row, ensure_ascii=False), flush=True)
    finally:
        set_scenario(args, "SUCCESS")

    out = pathlib.Path(__file__).resolve().parent / "results" / time.strftime("%Y%m%d-%H%M%S")
    out.mkdir(parents=True, exist_ok=True)
    (out / "interbank-nfr05.json").write_text(json.dumps(summary, indent=2))
    print(f"Kết quả: {out}/interbank-nfr05.json")


def set_scenario(args, scenario):
    must(call(args.sim, "POST", "/demo/scenario", {"scenario": scenario}), 200)


if __name__ == "__main__":
    main()
