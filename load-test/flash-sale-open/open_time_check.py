"""
선착순 상품이 오픈 시각 전에 팔리지 않고, 오픈 시각이 되면 바로 팔리는지 확인하는 스크립트 (Python 표준 라이브러리만 사용).

[1] 내일 오픈하는 상품을 10번 주문한다. 모두 거절되고 재고는 그대로여야 한다.
[2] 몇 초 뒤 오픈하는 상품을 오픈 전후로 계속 주문한다. 오픈 전에는 모두 거절되고, 오픈 직후부터 성공해야 한다.
[3] 오픈 시각이 없거나 시간대가 없는 선착순 상품은 등록이 거절되어야 한다.

사용법 (JWT_SECRET_KEY는 게이트웨이와 같은 값, 서버와 같은 PC에서 실행해야 [2]의 시계가 맞는다):
    JWT_SECRET_KEY=... python3 open_time_check.py [gateway_url]
"""
import os
import sys
import time
from concurrent.futures import ThreadPoolExecutor
from datetime import datetime, timedelta, timezone

sys.path.insert(0, os.path.join(os.path.dirname(os.path.abspath(__file__)), "..", "stock-leak"))
from stock_leak_check import ADMIN, call, order, stock  # noqa: E402

KST = timezone(timedelta(hours=9))


def register(start_at, amount=10, limit=None):
    body = {"name": f"open-{time.time_ns()}", "price": 1000, "descript": "오픈 시각 확인용", "category": "test",
            "stock": amount, "isFlashSale": True}
    if start_at:
        body["startAt"] = start_at
    if limit:
        body["purchaseLimit"] = limit
    status, res = call("POST", "/product-service/products/post", body, ADMIN)
    if status != 200:
        return None, f"{status} {res.get('resultCode')}"
    product = call("GET", "/product-service/products?cursorId=0&size=1&event=true")[1]["result"][0]
    assert product["name"] == body["name"], product
    return product["id"], product.get("startAt")


def counts(results):
    return {f"{s} {c}": results.count((s, c)) for s, c in sorted(set(results))}


def main():
    ok = True

    tomorrow = (datetime.now(KST) + timedelta(days=1)).isoformat(timespec="seconds")
    product_id, saved = register(tomorrow)
    results = [order(product_id) for _ in range(10)]
    remain = stock(product_id)
    print(f"[1] 요청한 오픈 시각 {tomorrow}, 저장된 값 {saved}")
    print(f"    주문 10번: {counts(results)} → 재고 {remain}")
    ok &= remain == 10

    open_at = time.time() + 4
    product_id, _ = register(datetime.fromtimestamp(open_at, KST).isoformat(), 100000, 100000)   # 한 사람이 계속 주문하므로 제한을 크게 둔다

    def keep_ordering(_):
        log = []
        while time.time() < open_at + 2:
            sent = time.time()
            status, code = order(product_id)
            log.append((sent - open_at, time.time() - open_at, status, code))
        return log

    with ThreadPoolExecutor(max_workers=10) as pool:
        logs = [entry for log in pool.map(keep_ordering, range(10)) for entry in log]
    # 응답까지 오픈 전에 끝난 요청은 거절, 오픈 후에 보낸 요청은 성공이어야 한다. 걸친 요청은 어느 쪽이든 맞다
    before = [(s, c) for sent, done, s, c in logs if done < 0]
    after = [(s, c) for sent, done, s, c in logs if sent >= 0]
    success = [entry for entry in logs if entry[2] == 200]
    print(f"[2] 오픈 전에 끝난 주문: {counts(before)}")
    print(f"    오픈 후에 보낸 주문: {counts(after)}")
    if success:
        print(f"    첫 성공 응답: 오픈 시각 기준 {min(done for _, done, *_ in success) * 1000:+.0f}ms")
    ok &= bool(before) and all(s != 200 for s, _ in before) and bool(after) and all(s == 200 for s, _ in after)

    for label, value in (("없음", None), ("시간대 없음", "2027-01-01T10:30:00")):
        product_id, res = register(value)
        print(f"[3] 오픈 시각 {label}: {'등록됨' if product_id else '거절 ' + res}")
        ok &= product_id is None

    print("\n결과:", "정상" if ok else "문제 있음")
    sys.exit(0 if ok else 1)


if __name__ == "__main__":
    main()
