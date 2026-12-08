# 보안 점검과 최소 수정

로컬 Docker 스택(게이트웨이, user/product/order, DB, Redis)을 띄우고 외부 사용자 입장에서 직접 요청을 보내 확인했다.
토큰은 테스트용 비밀키로 서명한 일반 사용자(ROLE_USER)·관리자(ROLE_ADMIN) JWT를 사용했다.

## 발견한 문제와 조치

| # | 문제 | 수정 전 확인 결과 | 조치 | 수정 후 |
|---|---|---|---|---|
| 1 | 재고 변경 API가 게이트웨이로 노출 | 일반 사용자 토큰으로 `POST /product-service/{id}/decrease-stock?quantity=100` → 200, `increase-stock?quantity=500` → 200 (재고 100 → 500) | 재고 변경 API를 `/internal/products/...`로 이동, 게이트웨이에서 차단 | 404 |
| 2 | 경로 변형으로 차단 우회 | 라우트 Path 패턴(`/*/internal/**`)으로 막았더니 `/product-service//internal/...`(빈 세그먼트)로 우회돼 재고 10 감소 | 게이트웨이 GlobalFilter가 백엔드처럼 경로를 정규화(디코딩, 빈 세그먼트, `./..`, `;파라미터`)한 뒤 세그먼트 검사 | 9가지 변형 모두 404, 재고 변화 없음 |
| 3 | 서비스 포트(8081~8084)가 호스트에 열림 | 게이트웨이를 거치지 않고 인증 없이 재고 차감 200, `X-User-Role: ROLE_ADMIN` 헤더 위조로 상품 등록 200, `X-User-Id: 999`로 남의 주문 목록 조회 200 | 호스트 포트 제거, 서비스 간 호출·메트릭 수집은 내부 네트워크로 | 연결 거부 |
| 4 | 다른 사용자의 주문 결제 | 사용자 8이 사용자 7의 주문을 결제 진입 → 200 | 결제 진입·결제에서 주문 소유자 확인 (조회·취소와 같은 방식) | 거부 |
| 5 | 게이트웨이 actuator 전체 노출 | `/actuator/env`, `/actuator/beans` 인증 없이 200 (비밀값은 마스킹돼 있었음) | `health,info,prometheus`만 노출, health 상세 숨김 | 404 |
| 6 | 서비스 actuator가 게이트웨이로 노출 | `/product-service/actuator/prometheus` 인증 없이 200, `/order-service/actuator/circuitbreakerevents` 일반 사용자 200 | 게이트웨이에서 `/actuator` 세그먼트 차단 | 404 |
| 7 | 비밀번호 없는 Redis가 LAN에 노출 | LAN IP로 `PING` → `PONG` | DB·Redis·Eureka·Prometheus·Grafana를 127.0.0.1에만 바인딩 | LAN에서 응답 없음, 로컬은 유지 |
| 8 | 클라이언트가 보낸 `X-User-*` 헤더가 그대로 전달 | 인증 라우트에서는 JWT 값으로 덮어써 실제 위조는 안 됐지만, 인증 필터가 없는 라우트에는 그대로 전달 | `default-filters`로 모든 라우트에서 제거 후 JWT 검증 시에만 채움 | 방어선 추가 |
| 9 | 라우트 id 중복 | `user-service` 5개, `product-service` 2개 같은 id | 고유 id로 변경 | |
| 10 | 설정 파일에 JWT 서명 키가 주석으로 커밋 | 게이트웨이 `application.yml` | 주석 제거 (git 이력에는 남아 있어, 사용한 적이 있다면 키 교체 필요) | |

수정 후에도 정상 기능(일반 사용자 주문, 본인 주문 결제·취소와 재고 복구, 관리자 상품 등록, 일반 사용자 상품 등록 거부, 로그인 라우팅)이 동작하는 것을 같은 스택에서 확인했다.
재고 변경 API를 옮긴 뒤 order-service → product-service 내부 호출(차감·복구)과 초과 판매 재현 스크립트(재고 100에 정확히 100건 성공)도 다시 확인했다.

## 자동화 테스트

- `InternalPathBlockFilterTest`: 우회 경로 10가지 차단, 일반 경로 4가지 통과
- `PaymentServiceTest`: 다른 사용자의 결제 진입·결제 거부, 주문 상태 변경 없음

## 범위 밖 (남은 작업)

| 항목 | 내용 |
|---|---|
| 권한 오류 상태 코드 | `INVALID_PERMISSION`이 401로 응답된다. 인증은 됐지만 권한이 없는 경우라 403이 맞다 |
| 요청 제한 | 게이트웨이에 사용자·IP별 요청 제한이 없다. 선착순 상황에서 한 사용자가 요청을 몰아 보낼 수 있다 |
| 1인 구매 제한 | 같은 사용자가 같은 선착순 상품을 여러 번 주문할 수 있다 |
| JWT | 만료 24시간, 갱신·폐기 수단 없음. jjwt 0.11의 폐기 예정 API 사용 |
| 서비스 간 인증 | 내부 네트워크 안에서는 `/internal` API를 인증 없이 호출할 수 있다 (네트워크 경계에만 의존) |
| 입력 검증 오류 | 일부 검증 실패가 400이 아니라 500으로 응답된다 |
