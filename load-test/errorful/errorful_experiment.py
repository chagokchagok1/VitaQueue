"""/errorful-test 적용 전후 비교 실험: 초당 RPS건씩 DURATION초 동안 호출하고 결과를 요약한다."""
import os
import json, sys, time, threading, urllib.request, urllib.error, statistics
from concurrent.futures import ThreadPoolExecutor

BASE = os.environ.get("BASE_URL", "http://order-service:8083") + "/errorful-test"
RPS = int(sys.argv[3]) if len(sys.argv) > 3 else 5
DURATION = int(sys.argv[4]) if len(sys.argv) > 4 else 70
case_no, resilient = int(sys.argv[1]), sys.argv[2] == "true"

results, lock = [], threading.Lock()

def call(sent_at):
    url = f"{BASE}/case{case_no}?resilient={'true' if resilient else 'false'}"
    t0 = time.time()
    try:
        with urllib.request.urlopen(url, timeout=120) as r:
            body, status = json.loads(r.read()), r.status
    except urllib.error.HTTPError as e:
        status = e.code
        try: body = json.loads(e.read())
        except Exception: body = {"outcome": f"HTTP_{e.code}"}
    except Exception as e:
        status, body = 0, {"outcome": type(e).__name__}
    with lock:
        results.append({"sec": time.localtime(sent_at).tm_sec, "status": status,
                        "outcome": body.get("outcome"), "client_ms": int((time.time() - t0) * 1000),
                        "cb": body.get("circuitState")})

start = time.time()
with ThreadPoolExecutor(max_workers=400) as pool:
    for i in range(RPS * DURATION):
        target = start + i / RPS
        time.sleep(max(0, target - time.time()))
        pool.submit(call, time.time())

def summarize(rows):
    if not rows: return {}
    lat = sorted(r["client_ms"] for r in rows)
    out = {}
    for r in rows: out[r["outcome"]] = out.get(r["outcome"], 0) + 1
    return {"n": len(rows), "success_rate": round(100 * out.get("SUCCESS", 0) / len(rows), 1),
            "avg_ms": int(statistics.mean(lat)), "p95_ms": lat[int(len(lat) * 0.95) - 1], "max_ms": lat[-1],
            "outcomes": out}

summary = {"case": case_no, "resilient": resilient, "rps": RPS, "duration_s": DURATION,
           "all": summarize(results),
           "in_window_0_10s": summarize([r for r in results if r["sec"] < 10]),
           "outside_window": summarize([r for r in results if r["sec"] >= 10]),
           "cb_states_seen": sorted({r["cb"] for r in results if r["cb"]})}
print(json.dumps(summary, ensure_ascii=False))
