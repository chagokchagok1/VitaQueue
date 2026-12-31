"""
여러 상품 주문이 중간에 실패할 때 재고가 새는지 확인하는 스크립트 (Python 표준 라이브러리만 사용).

순차: A(재고 10)와 B(재고 0)를 한 주문에 담는다. 주문은 실패하고 A의 재고는 10 그대로여야 한다.
동시: A(재고 100)와 B(재고 50)를 담은 주문 200건을 동시에 보낸다. 50건만 성공하고 A는 50이 남아야 한다.
     (재고 확인을 통과한 직후 다른 주문이 B를 사 가는 경우까지 확인한다)

사용법 (JWT_SECRET_KEY는 게이트웨이와 같은 값):
    JWT_SECRET_KEY=... python3 stock_leak_check.py [gateway_url]
"""
import base64
import hashlib
import hmac
import json
import os
import sys
import time
import urllib.error
import urllib.request
from concurrent.futures import ThreadPoolExecutor

BASE = sys.argv[1] if len(sys.argv) > 1 else "http://localhost:8000"
SECRET = base64.b64decode(os.environ["JWT_SECRET_KEY"])
STOCK_A = 10


def token(user_id, role):
    def b64(raw):
        return base64.urlsafe_b64encode(raw).rstrip(b"=")
    now = int(time.time())
    head = b64(json.dumps({"alg": "HS256", "typ": "JWT"}).encode())
    body = b64(json.dumps({"sub": str(user_id), "auth": role, "iat": now, "exp": now + 3600}).encode())
    sign = b64(hmac.new(SECRET, head + b"." + body, hashlib.sha256).digest())
    return (head + b"." + body + b"." + sign).decode()


# 주문 내역이 쌓이면 조회가 느려지므로 실행마다 다른 사용자를 쓴다
ADMIN, USER = token(1, "ROLE_ADMIN"), token(int(time.time()), "ROLE_USER")


def call(method, path, body=None, auth=USER):
    req = urllib.request.Request(BASE + path, method=method,
                                 data=json.dumps(body).encode() if body is not None else None,
                                 headers={"Content-Type": "application/json", "Authorization": "Bearer " + auth})
    try:
        with urllib.request.urlopen(req, timeout=10) as r:
            return r.status, json.loads(r.read() or b"null")
    except urllib.error.HTTPError as e:
        raw = e.read()
        try:
            return e.code, json.loads(raw)
        except ValueError:
            return e.code, raw.decode(errors="replace")


def create_product(label, stock):
    name = f"leak-{label}-{time.time_ns()}"
    status, res = call("POST", "/product-service/products/post", {
        "name": name, "price": 1000, "descript": "재고 누수 재현용", "category": "test",
        "stock": stock, "isFlashSale": False}, ADMIN)
    assert status == 200, f"상품 등록 실패: {status} {res}"
    product = call("GET", "/product-service/products?cursorId=0&size=1&event=false")[1]["result"][0]
    assert product["name"] == name, product
    return product["id"]


def stock(product_id):
    return call("GET", f"/product-service/products/{product_id}")[1]["result"]["stock"]


def order(*product_ids):
    status, res = call("POST", "/order-service/orders", [
        {"productId": p, "quantity": 1, "address": "서울시 테스트구 테스트로 1길 1", "phone": "010-1234-5678"}
        for p in product_ids])
    return status, res.get("resultCode") if isinstance(res, dict) else res


def order_count():
    return len(call("GET", "/order-service/orders")[1]["result"])


def report(total, sold, remain):
    leaked = total - sold - remain
    print(f"전체 A {total} = 주문된 A {sold} + 남은 재고 {remain} + 사라진 재고 {leaked}")
    print("결과:", "재고 누수 발생" if leaked else "정상")


def concurrent_orders():
    a, b = create_product("A", 100), create_product("B", 50)
    with ThreadPoolExecutor(max_workers=50) as pool:
        statuses = [status for status, _ in pool.map(lambda _: order(a, b), range(200))]
    counts = {s: statuses.count(s) for s in sorted(set(statuses))}
    print(f"\n[동시] A 100개, B 50개에 A+B 주문 200건: 응답 {counts} → A 재고 {stock(a)}, B 재고 {stock(b)}")
    report(100, statuses.count(200), stock(a))


def main():
    a, b = create_product("A", STOCK_A), create_product("B", 0)
    before = order_count()
    print(f"상품 A(id={a}) 재고 {stock(a)}, 상품 B(id={b}) 재고 {stock(b)}")

    print("\n[1] A, B 순서로 한 번 주문:", *order(a, b), "→ A 재고", stock(a))
    print("[2] B, A 순서로 한 번 주문:", *order(b, a), "→ A 재고", stock(a))

    results = [order(a, b)[0] for _ in range(STOCK_A - 1)]
    print(f"[3] A, B 순서로 {len(results)}번 더 주문: 응답 {sorted(set(results))} → A 재고 {stock(a)}")
    print("[4] 이제 A만 한 번 주문:", *order(a), "→ A 재고", stock(a))

    print()
    report(STOCK_A, order_count() - before, stock(a))
    concurrent_orders()


if __name__ == "__main__":
    main()
