# 재고 초과 판매 재현

재고 N개 상품을 만들고 재고 차감 요청과 상품 조회를 동시에 보내, 차감 성공 건수가 재고를 넘는지 확인한다.

```bash
# product-service, product-db, Redis를 띄운 뒤 같은 Docker 네트워크의 컨테이너에서 실행
# 인자: base_url stock orders readers
docker run --rm --network vitaqueue_commerce-network -v $PWD/load-test/oversell:/w python:3-slim \
  python /w/oversell_check.py http://product-service:8082 100 1000 20
```

결과 정리: [docs/experiments/2026-12-08-stock-oversell.md](../../docs/experiments/2026-12-08-stock-oversell.md)
