# 장애 연출 비교 실험 (Circuit Breaker·Retry 적용 전후)

order-service의 `/errorful-test/case{1|2|3}?resilient=false|true`를 초당 N건씩 일정 시간 호출하고 결과를 요약한다.

```bash
# 1) jar 빌드 후 장애 연출 기능을 켜고 기동 (.env는 .env.example 참고)
bash gradlew bootJar
ERRORFUL_ENABLED=true docker compose up -d --build discovery-service apigateway-service product-db order-db my-cache-server product-service order-service

# 2) 케이스·모드별 실행: <case> <resilient> [초당 요청 수=5] [초=70]
python3 load-test/errorful/errorful_experiment.py 2 false 5 70
python3 load-test/errorful/errorful_experiment.py 2 true 5 70
```

출력은 JSON 한 줄이며, 전체·장애 구간(매분 0~10초)·정상 구간으로 나눠 성공률과 지연(평균, p95, 최대)을 보여준다.
결과 해석은 `docs/experiments/2026-12-08-errorful-resilience.md` 참고.
