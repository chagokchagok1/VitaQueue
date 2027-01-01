"""
같은 주문의 취소 요청이 여러 번 와도 재고가 한 번만 복구되는지 확인하는 스크립트 (Python 표준 라이브러리만 사용).

[1] 취소가 끝난 뒤 한 번 더 취소한다. 두 번째는 거절되고 재고는 한 번만 복구되어야 한다.
[2] 재고 10개를 모두 판 뒤, 주문 10건을 각각 동시에 두 번씩 취소한다. 재고는 10이어야 한다.
[3] 이어서 품절될 때까지 다시 주문한다. 10건만 성공해야 한다.

사용법 (JWT_SECRET_KEY는 게이트웨이와 같은 값):
    JWT_SECRET_KEY=... python3 duplicate_cancel_check.py [gateway_url]
"""
import os
import sys
from concurrent.futures import ThreadPoolExecutor
from threading import Barrier

sys.path.insert(0, os.path.join(os.path.dirname(os.path.abspath(__file__)), "..", "stock-leak"))
from stock_leak_check import call, create_product, stock  # noqa: E402

STOCK = 10


def new_order(*product_ids):
    status, res = call("POST", "/order-service/orders", [
        {"productId": p, "quantity": 1, "address": "서울시 테스트구 테스트로 1길 1", "phone": "010-1234-5678"}
        for p in product_ids])
    return res["result"]["orderId"] if status == 200 else None


def pay(order_id):
    # 결제는 20% 확률로 실패(402)하도록 되어 있어 성공할 때까지 다시 시도한다
    for step in ("enter", "pay"):
        for _ in range(50):
            status, res = call("POST", f"/order-service/orders/{order_id}/{step}")
            if status == 200:
                break
            assert status == 402, (step, status, res)
        else:
            raise AssertionError(f"결제 실패가 계속됨: {order_id}")


def paid_order(*product_ids):
    order_id = new_order(*product_ids)
    assert order_id, "주문 실패"
    pay(order_id)
    return order_id


def cancel(order_id):
    status, res = call("POST", f"/order-service/orders/{order_id}/cancel")
    return status, res.get("resultCode")


def cancel_twice_at_once(order_id):
    barrier = Barrier(2)

    def run(_):
        barrier.wait()
        return cancel(order_id)
    with ThreadPoolExecutor(max_workers=2) as pool:
        return list(pool.map(run, range(2)))


def main():
    a = create_product("cancel-seq", STOCK)
    order_id = paid_order(a)
    before = stock(a)
    first, second = cancel(order_id), cancel(order_id)
    print(f"[1] 차례로 두 번 취소: {first}, {second} → 재고 {before} → {stock(a)}")
    ok = stock(a) == STOCK

    b = create_product("cancel-race", STOCK)
    orders = [paid_order(b) for _ in range(STOCK)]
    print(f"[2] {STOCK}개를 모두 판매한 뒤 재고 {stock(b)}")
    results = [cancel_twice_at_once(o) for o in orders]
    both = sum(all(s == 200 for s, _ in r) for r in results)
    restored = stock(b)
    print(f"    주문마다 동시에 두 번 취소: 두 번 다 성공한 주문 {both}/{STOCK}건 → 재고 {restored} (정상 {STOCK})")
    ok &= restored == STOCK

    sold = 0
    while new_order(b):
        sold += 1
    print(f"[3] 품절될 때까지 다시 주문: {sold}건 성공 (실제 상품은 {STOCK}개)")
    ok &= sold == STOCK

    print("\n결과:", "정상" if ok else "재고가 여러 번 복구됨")
    sys.exit(0 if ok else 1)


if __name__ == "__main__":
    main()
