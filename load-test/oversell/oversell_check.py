"""
재고 초과 판매 재현 스크립트 (Python 표준 라이브러리만 사용).

재고 N개짜리 상품을 만들고, 재고 차감 요청 M건과 상품 조회 요청을 동시에 보낸 뒤
차감 성공 건수가 N을 넘는지(초과 판매) 확인한다.

사용법:
    python3 oversell_check.py [base_url] [stock] [orders] [readers]
    기본값: http://product-service:8082 100 1000 20 (서비스와 같은 Docker 네트워크에서 실행)
"""
import json
import sys
import threading
import time
import urllib.error
import urllib.request
from concurrent.futures import ThreadPoolExecutor

BASE = sys.argv[1] if len(sys.argv) > 1 else "http://product-service:8082"
STOCK = int(sys.argv[2]) if len(sys.argv) > 2 else 100
ORDERS = int(sys.argv[3]) if len(sys.argv) > 3 else 1000
READERS = int(sys.argv[4]) if len(sys.argv) > 4 else 20


def call(method, path, body=None, headers=None):
    data = json.dumps(body).encode() if body is not None else None
    req = urllib.request.Request(BASE + path, data=data, method=method, headers=headers or {})
    if data is not None:
        req.add_header("Content-Type", "application/json")
    try:
        with urllib.request.urlopen(req, timeout=10) as r:
            return r.status, json.loads(r.read() or b"null")
    except urllib.error.HTTPError as e:
        return e.code, None


def create_product():
    name = f"oversell-{int(time.time())}"
    status, _ = call("POST", "/products/post", {
        "name": name, "price": 1000, "descript": "초과 판매 재현용 상품",
        "category": "test", "stock": STOCK, "isFlashSale": False,
    }, {"X-User-Id": "1", "X-User-Role": "ROLE_ADMIN"})
    assert status == 200, f"상품 등록 실패: {status}"
    _, res = call("GET", "/products?cursorId=0&size=1&event=false")
    product = res["result"][0]
    assert product["name"] == name
    return product["id"]


def main():
    product_id = create_product()
    print(f"상품 {product_id} 등록 (재고 {STOCK})")

    stop = threading.Event()
    reads = [0]

    def reader():
        while not stop.is_set():
            call("GET", f"/products/{product_id}")
            reads[0] += 1

    reader_threads = [threading.Thread(target=reader) for _ in range(READERS)]
    for t in reader_threads:
        t.start()

    def order(i):
        status, _ = call("POST", "/internal/products/decrease-stock",
                         {"userId": i + 1, "items": [{"productId": product_id, "quantity": 1}]})
        return status

    start = time.time()
    with ThreadPoolExecutor(max_workers=50) as pool:
        statuses = list(pool.map(order, range(ORDERS)))
    elapsed = time.time() - start
    stop.set()
    for t in reader_threads:
        t.join()

    success = statuses.count(200)
    others = {s: statuses.count(s) for s in set(statuses) if s != 200}
    _, res = call("GET", f"/products/{product_id}")
    remain = res["result"].get("stock") if res else None

    print(f"차감 요청 {ORDERS}건 / 동시 조회 {reads[0]}건 / {elapsed:.1f}s")
    print(f"성공 {success}건, 그 외 {others}, 남은 재고 {remain}")
    print("결과:", "초과 판매 발생" if success > STOCK else "정상 (성공 건수 <= 재고)")


if __name__ == "__main__":
    main()
