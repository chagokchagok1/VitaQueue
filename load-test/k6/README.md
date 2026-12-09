# k6 부하 테스트

k6는 Docker 이미지(`grafana/k6`)로 실행하고, 서비스와 같은 Docker 네트워크에 붙여 컨테이너 이름으로 호출한다.
(호스트에 k6를 설치하지 않아도 되고, 서비스 포트를 호스트에 열지 않아도 된다)

| 스크립트 | 대상 | 내용 |
|---|---|---|
| `flash-sale.js` | API Gateway | 서로 다른 사용자 1만 명 주문 → 80% 결제 진입 → 결제, 동시에 남은 수량 조회 |
| `stock-decrease.js` | product-service | 재고 차감 API만 반복 호출 (재고 차감 방식 비교용) |
| `lib/jwt.js` | | 게이트웨이가 검증하는 HS256 JWT를 테스트용 비밀키로 직접 서명 |

## 실행

```bash
# 1. 서비스 기동 (discovery, gateway, product, order, Redis, DB)
docker compose up -d --build discovery-service apigateway-service product-service order-service my-cache-server

# 2. 선착순 전체 흐름 (JWT_SECRET은 .env의 JWT_SECRET_KEY와 같은 값)
docker run --rm --network vitaqueue_commerce-network -v $PWD/load-test/k6:/scripts \
  -e JWT_SECRET="$JWT_SECRET_KEY" -e STOCK=10000 -e ORDERS=10000 -e VUS=200 -e READ_RPS=100 \
  grafana/k6 run /scripts/flash-sale.js

# 3. 재고 차감 경로만
docker run --rm --network vitaqueue_commerce-network -v $PWD/load-test/k6:/scripts \
  -e STOCK=30000 -e ORDERS=30000 -e VUS=100 \
  grafana/k6 run /scripts/stock-decrease.js
```

- 서비스 기동 직후에는 게이트웨이의 Eureka 캐시가 비어 있어 503이 날 수 있다. 첫 요청이 200이 될 때까지 기다린 뒤 실행한다.
- 처음 한 번은 작은 규모로 워밍업(JIT, 커넥션 풀)한 뒤 측정한다.
- `flash-sale.js`의 처리량은 `buyers_elapsed`의 max(마지막 구매가 끝난 시각)로 나눠 계산한다.
  조회 시나리오가 고정 시간 동안 돌기 때문에 k6 기본 `/s` 값은 구매 처리량이 아니다.

결과: [docs/experiments/2026-12-08-load-test.md](../../docs/experiments/2026-12-08-load-test.md)
