# Architecture Decision Records

되돌리기 어렵거나 다른 설계에 영향을 주는 결정을 기록한다. 새 ADR은 [`0000-template.md`](0000-template.md)를 복사해 다음 번호로 만든다.
결정을 바꿀 때는 기존 ADR을 고치지 않고 새 ADR을 쓴 뒤 기존 ADR의 상태를 "대체됨"으로 바꾼다.

| 번호 | 제목 | 상태 |
|---|---|---|
| [0001](0001-redis-as-stock-source-of-truth.md) | 재고의 기준 데이터를 Redis에 두고 DB는 주기적으로 반영한다 | 채택 |
| [0002](0002-resilience-scope.md) | Circuit Breaker·Retry는 상품 서비스 호출과 Redis 캐시에만 적용하고 결제에는 적용하지 않는다 | 채택 |
| [0003](0003-redis-lua-stock-decrease.md) | 재고 차감은 분산 락 대신 Redis Lua 스크립트로 원자적으로 처리한다 | 채택 |
| [0005](0005-all-or-nothing-stock-decrease.md) | 한 주문의 재고는 Lua 스크립트로 전부 차감하거나 전부 거절한다 | 채택 |
| [0006](0006-check-open-time-on-order.md) | 선착순 상품의 오픈 여부는 저장하지 않고 차감할 때 시각을 비교한다 | 채택 |
| [0007](0007-idempotent-stock-restore.md) | 취소는 조건부 UPDATE로, 재고 복구는 주문별 기록으로 한 번만 처리한다 | 채택 |
| [0008](0008-expire-unpaid-orders.md) | 결제 기한이 지난 주문은 스케줄러가 만료시키고, 결제와의 경합은 조건부 UPDATE로 가린다 | 채택 |
| [0009](0009-purchase-limit-in-stock-script.md) | 1인당 구매 제한은 재고 차감 스크립트에서 함께 확인하고, 제한 수량은 상품마다 바꿀 수 있게 한다 | 채택 |
