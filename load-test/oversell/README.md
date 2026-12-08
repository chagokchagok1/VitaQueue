# 재고 초과 판매 재현

재고 N개 상품을 만들고 재고 차감 요청과 상품 조회를 동시에 보내, 차감 성공 건수가 재고를 넘는지 확인한다.

```bash
# product-service(8082), product-db, Redis만 띄운 뒤
python3 oversell_check.py http://localhost:8082 100 1000 20   # base_url stock orders readers
```

결과 정리: [docs/experiments/2026-12-08-stock-oversell.md](../../docs/experiments/2026-12-08-stock-oversell.md)
