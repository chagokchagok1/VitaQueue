"""
한 사람이 선착순 상품을 몇 개까지 살 수 있는지 확인하는 스크립트 (Python 표준 라이브러리만 사용).

재고 10개인 선착순 상품마다 아래를 시도하고, 한 사람이 가져간 수량을 센다.
[1] 한 번에 10개를 주문한다.
[2] 1개씩 10번 나눠 주문한다.
[3] 한 사람이 동시에 30번 요청하고, 그 사이 다른 손님 20명이 1번씩 주문한다.
[4] 산 주문을 취소하고 다시 주문한다. 다시 살 수 있어야 한다.
[5] 판매 중에 관리자가 제한을 1 → 2 → 1로 바꾼다. 다음 주문부터 바로 적용되어야 한다.

사용법 (JWT_SECRET_KEY는 게이트웨이와 같은 값):
    JWT_SECRET_KEY=... python3 purchase_limit_check.py [gateway_url]
"""
import os
import sys
import time
from concurrent.futures import ThreadPoolExecutor
from datetime import datetime, timedelta
from threading import Barrier

sys.path.insert(0, os.path.join(os.path.dirname(os.path.abspath(__file__)), "..", "flash-sale-open"))
from open_time_check import KST, register  # noqa: E402
from stock_leak_check import ADMIN, call, stock, token  # noqa: E402

STOCK = 10
LIMIT = 1   # 기대하는 1인당 구매 수량
RUN = int(time.time()) * 100


def user(n):
    return token(RUN + n, "ROLE_USER")


def buy(product_id, auth, quantity=1):
    """주문에 성공한 수량과 응답 코드를 돌려준다."""
    status, res = call("POST", "/order-service/orders", [{
        "productId": product_id, "quantity": quantity,
        "address": "서울시 테스트구 테스트로 1길 1", "phone": "010-1234-5678"}], auth)
    return (quantity if status == 200 else 0), f"{status} {res.get('resultCode')}"


def set_limit(product_id, limit):
    status, _ = call("PATCH", f"/product-service/products/{product_id}", {"purchaseLimit": limit}, ADMIN)
    assert status == 200, status


def open_product():
    product_id, _ = register((datetime.now(KST) + timedelta(seconds=1)).isoformat(), STOCK)
    time.sleep(1.5)
    return product_id


def main():
    worst = 0

    a = open_product()
    taken, code = buy(a, user(1), STOCK)
    print(f"[1] 한 번에 {STOCK}개 주문: {code}, 가져간 수량 {taken}, 재고 {stock(a)} → 다른 손님: {buy(a, user(2))[1]}")
    worst = max(worst, taken)

    b = open_product()
    taken = sum(buy(b, user(1))[0] for _ in range(STOCK))
    print(f"[2] 1개씩 {STOCK}번 주문: 가져간 수량 {taken}, 재고 {stock(b)} → 다른 손님: {buy(b, user(2))[1]}")
    worst = max(worst, taken)

    c = open_product()
    greedy = user(1)
    buyers = [greedy] * 30 + [user(n) for n in range(2, 22)]
    buyers = [buyers[i * 7 % 50] for i in range(50)]   # 두 부류를 고르게 섞는다
    barrier = Barrier(len(buyers))

    def run(auth):
        barrier.wait()
        return auth, buy(c, auth)[0]
    with ThreadPoolExecutor(max_workers=len(buyers)) as pool:
        results = list(pool.map(run, buyers))
    taken = sum(q for auth, q in results if auth == greedy)
    others = sum(q for _, q in results) - taken
    print(f"[3] 30번 동시에 요청한 사람: {taken}개, 1번씩 주문한 20명: 모두 합쳐 {others}개, 재고 {stock(c)}")
    worst = max(worst, taken)

    d = open_product()
    status, res = call("POST", "/order-service/orders", [{
        "productId": d, "quantity": 1, "address": "서울시 테스트구 테스트로 1길 1", "phone": "010-1234-5678"}], user(1))
    assert status == 200, res
    blocked = buy(d, user(1))[1]
    canceled = call("POST", f"/order-service/orders/{res['result']['orderId']}/cancel", auth=user(1))[0]
    again, code = buy(d, user(1))
    print(f"[4] 산 뒤 또 주문: {blocked} → 취소: {canceled} → 다시 주문: {code}, 재고 {stock(d)}")
    ok = again == 1 and stock(d) == STOCK - 1

    e = open_product()
    log = []
    for limit in (1, 2, 1):
        set_limit(e, limit)
        log.append(f"제한 {limit}개일 때 2번 주문해 {sum(buy(e, user(1))[0] for _ in range(2))}개 구매")
    print(f"[5] 같은 사람이 이어서: {', '.join(log)}, 재고 {stock(e)}")
    ok &= stock(e) == STOCK - 2

    ok &= worst <= LIMIT
    print("\n결과:", "정상" if ok else f"문제 있음 (한 사람이 최대 {worst}개를 가져감)")
    sys.exit(0 if ok else 1)


if __name__ == "__main__":
    main()
