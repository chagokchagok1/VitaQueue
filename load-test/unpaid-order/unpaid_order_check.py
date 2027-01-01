"""
결제하지 않은 주문의 재고가 결제 기한 뒤에 돌아오는지 확인하는 스크립트 (Python 표준 라이브러리만 사용).

[1] 재고 10개를 세 부류가 나눠 주문한다: 주문만 하고 떠남 4명, 결제 화면까지만 감 3명, 결제에 실패하고 떠남 3명
[2] 결제하지 않은 주문을 직접 취소해 본다.
[3] 기한이 지난 뒤 새 손님이 주문한다. 실제로 팔린 상품이 없으므로 재고는 10이고 살 수 있어야 한다.
[4] 재고 30개를 모두 주문하고 기한 앞뒤로 나눠 결제한다. 마지막에 결제 완료 + 남은 재고가 30이어야 한다.

order-service의 결제 기한을 짧게 띄우고, 같은 값을 TIMEOUT(초)으로 준다. 만료 대상은 10초마다 찾으므로 그만큼 더 기다린다.
    ORDER_PAYMENT_TIMEOUT=20s docker compose up -d order-service
    JWT_SECRET_KEY=... TIMEOUT=20 python3 unpaid_order_check.py [gateway_url]
"""
import os
import sys
import time
from collections import Counter
from concurrent.futures import ThreadPoolExecutor

sys.path.insert(0, os.path.join(os.path.dirname(os.path.abspath(__file__)), "..", "duplicate-cancel"))
from duplicate_cancel_check import call, cancel, create_product, new_order, stock  # noqa: E402

TIMEOUT = int(os.environ.get("TIMEOUT", "20"))
WAIT = TIMEOUT + 15


def step(order_id, name):
    return call("POST", f"/order-service/orders/{order_id}/{name}")[0]


def enter(order_id):
    while step(order_id, "enter") != 200:   # 20% 확률의 결제 진입 실패는 다시 시도
        pass


def order_until_payment_fails(product_id):
    """결제가 실패(402)한 주문을 만든다. 결제에 성공한 주문은 취소해 재고를 돌려놓고 다시 시도한다."""
    while True:
        order_id = new_order(product_id)
        enter(order_id)
        if step(order_id, "pay") == 402:
            return order_id
        assert cancel(order_id)[0] == 200


def pay_around_deadline(total=30):
    """주문을 모두 결제 진입시킨 뒤, 기한 3초 전부터 12초 뒤까지 고르게 나눠 결제한다."""
    product_id = create_product("unpaid-race", total)
    orders = []
    for _ in range(total):
        orders.append((new_order(product_id), time.time()))
        enter(orders[-1][0])

    def pay(i):
        order_id, ordered_at = orders[i]
        time.sleep(max(0, ordered_at + TIMEOUT - 3 + 15 * i / total - time.time()))
        while True:
            status, res = call("POST", f"/order-service/orders/{order_id}/pay")
            if status != 402:   # 20% 확률의 결제 실패는 다시 시도
                return "결제 완료" if status == 200 else res.get("resultCode")
    with ThreadPoolExecutor(max_workers=total) as pool:
        results = Counter(pool.map(pay, range(total)))
    time.sleep(12)
    left = stock(product_id)
    print(f"[4] 기한 앞뒤로 결제: {dict(results)} → 재고 {left}, 결제 완료 + 재고 = {results['결제 완료'] + left} (정상 {total})")
    return results["결제 완료"] + left == total


def main():
    product_id = create_product("unpaid", 10)
    failed = [order_until_payment_fails(product_id) for _ in range(3)]
    created = [new_order(product_id) for _ in range(4)]
    entered = [new_order(product_id) for _ in range(3)]
    for order_id in entered:
        enter(order_id)
    print(f"[1] 상품 {product_id}: 주문만 4건, 결제 진입 3건, 결제 실패 3건, 결제 완료 0건 → 재고 {stock(product_id)}")

    for label, order_id in (("주문만 함", created[0]), ("결제 진입", entered[0]), ("결제 실패", failed[0])):
        print(f"[2] {label} 주문 취소: {cancel(order_id)} → 재고 {stock(product_id)}")

    with ThreadPoolExecutor(max_workers=1) as pool:
        race = pool.submit(pay_around_deadline)
        time.sleep(WAIT)
        left = stock(product_id)
        bought = new_order(product_id) is not None
        print(f"[3] {WAIT}초 뒤 재고 {left} (정상 10), 새 손님 주문: {'성공' if bought else '품절로 거절'}")
        ok = race.result() and bought and left == 10
    print("\n결과:", "정상" if ok else "비정상")
    sys.exit(0 if ok else 1)


if __name__ == "__main__":
    main()
