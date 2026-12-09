# **🌟VitaQueue 프로젝트 소개**
**📅MVP 개발기간**: 2024.12.18 - 2025.02.20  
**🔧개선**: 2026.12 (장애 대응 실제 적용, 재고 초과 판매 수정, 부하 테스트, 보안 점검)

- VitaQueue는 한정된 재고를 가진 상품을 보다 공정한 방식으로 제공하기 위한 이커머스 플랫폼입니다.  
본 프로젝트는 고성능 트래픽 처리 및 동시성 문제 해결에 초점을 맞춰 설계되었으며 대량의 사용자 요청이 발생하는 환경에서도 원활한 서비스 제공이 가능하도록 아키텍처를 구성합니다.  
- 목표는 트랜잭션 일관성과 응답 속도를 보장하는 동시에, 사용자의 구매 경험을 최적화하는 것이며, 이를 위해 분산 시스템 설계, 캐싱 전략, 성능테스트를 활용하여 성능을 극대화 했습니다.

## 프로젝트 실행 방법

```bash
git clone https://github.com/junghwan97/VitaQueue.git
cd VitaQueue

# 1. 환경변수 파일 생성 후 값 채우기 (DB 계정, JWT 키 등. .env는 커밋되지 않음)
cp .env.example .env

# 2. 서비스별 jar 빌드 (Dockerfile이 build/libs의 jar를 복사함)
for m in discovery-service apigateway-service user-service product-service order-service wishlist-service; do
  (cd $m && bash gradlew bootJar -x test)
done

# 3. 실행 (compose가 외부 네트워크를 사용하므로 처음 한 번 생성)
docker network create vitaqueue_commerce-network
docker compose up -d --build
```

- 외부 요청은 API Gateway(`localhost:8000`)로만 받는다. 각 서비스 포트는 호스트에 열지 않는다.
- DB·Redis·Eureka·Prometheus(9090)·Grafana(3000)는 로컬(127.0.0.1)에서만 접근할 수 있다.
- 기동 직후 약 30초는 게이트웨이의 서비스 목록이 비어 있어 503이 날 수 있다.

---
## 🛠️개발 환경 및 기술 스택

### 🖥️언어
- **Java**: 17
- **Gradle**: 8.11.1

### 🚀프레임워크
- **Spring Boot**: 3.3.6

### 📚라이브러리
- **Spring Data JPA(Hibernate)**
- **Spring Security**
- **Spring Cloud Gateway**
- **Spring Cloud Netflix Eureka**
- **Spring Cloud OpenFeign**
- **Resilience4j** 2.3.0 (Circuit Breaker, Retry)
- **Redisson**

### 🗄️DB
- **MySQL**
- **Redis** (재고 기준 데이터, Lua 스크립트, AOF)

### 🛳️Infrastructure
- **Docker Compose**
- **Prometheus + Grafana**

### 🧪테스트
- **JUnit 5, Mockito**
- **Testcontainers** (실제 Redis로 동시성 테스트)
- **k6** (부하 테스트)


### **📑API 문서**
[API 문서 바로가기](https://documenter.getpostman.com/view/30963150/2sAYJ3DfzK)

---

# **📝VitaQueue 프로젝트 설명**


## **🏗️아키텍처**
![아키텍처 구조](https://github.com/user-attachments/assets/748f0819-9e1d-418a-a531-e8c3f7ffbe37)

## **⚙️주요 기능**
1. 한정 수량 상품 구매
- Redis를 재고 기준 데이터로 두고 Lua 스크립트로 확인·차감을 원자적으로 처리 (DB는 1분 주기 반영)
- 상품 등록 시 Redis 재고 적재, 조회는 읽기만 (덮어쓰기로 인한 초과 판매 방지)
- 스케줄러를 활용한 주문 상태 자동 관리

2. MSA 아키텍처 기반 서비스 모듈 통신
- Open Feign을 활용한 마이크로서비스 간 연동
- Resilience4j로 상품 서비스 호출에 Circuit Breaker·Retry·타임아웃 적용 (조회만 재시도, 재고 차감은 재시도하지 않음)
- API Gateway를 통한 JWT 인증 및 요청 라우팅

3. 보안 및 인증 시스템
- Spring Security 기반 회원 가입 및 사용자 인증
- JWT 로그인 및 인증 처리, 게이트웨이에서 사용자 헤더 위조 차단
- 서비스 간 내부 API(`/internal`)는 게이트웨이에서 외부 접근 차단
- Google SMTP 이메일 인증

4. 운영 및 모니터링
- Prometheus + Grafana 기반 모니터링 (내부 네트워크로 메트릭 수집)

## Sequence Diagram
<details>
<summary>🏗 Sequence Diagram</summary>
<div markdown="1">

![Sequence Diagram](https://github.com/user-attachments/assets/042b3277-51ec-4748-b260-83cfc496ba73)
- alt == 분기 처리
</div>
</details>

---

# 성능·정합성 측정

측정 환경: Apple M5 노트북 한 대의 Docker Compose (서비스 각 1대), k6. 부하 발생기와 서비스가 같은 장비라 절대값보다 같은 조건의 상대 비교로 본다.

### 선착순 주문 (API Gateway·JWT 인증 포함, 서로 다른 사용자 1만 명)

| 시나리오 | 결과 |
|---|---|
| 재고 10,000 / 1만 명 주문 → 80% 결제 진행, 동시에 남은 수량 조회 | 1만 건 주문 약 9~10초(약 1,000건/s), 주문 p95 170~195ms, 조회 p95 약 5ms, 남은 재고 정확히 0 (3회) |
| 재고 1,000 / 1만 명 주문 | 정확히 1,000건 성공, 9,000건 재고 부족(409) |

### 재고 차감 방식 비교 (같은 상품에 요청 30,000건)

| 방식 | 처리량 | p95 | 정합성 |
|:---|---:|---:|:---:|
| Redisson 분산 락 + 요청마다 DB 반영 (이전 방식) | 약 1,500건/s | 약 100ms | ✅ |
| 분산 락만 (비교용) | 약 2,350건/s | 약 46ms | ✅ |
| **Lua 스크립트 + DB 주기 반영 (현재)** | **약 25,000건/s** | **약 11ms** | ✅ |

- 이전 방식 대비 처리량 약 17배. 락 → Lua만의 효과를 분리하면 약 10배, p95 약 1/4.
- 락 방식은 같은 상품 요청이 락 하나에 줄을 서고, 락을 잡은 동안 Redis 왕복이 여러 번이라 처리량이 락 보유 시간에 묶인다.
  Lua는 확인·차감을 Redis 안에서 한 번에 끝내 락 대기가 없다.

### 장애 대응 (상품 서비스 장애 연출, Circuit Breaker·Retry 적용 전후)

| 장애 유형 | 적용 전 | 적용 후 |
|---|---|---|
| 간헐적 5% 오류 | 성공률 95.4% | 100% (Retry) |
| 10초간 응답 지연 | 장애 구간 평균 응답 10초 | 1.7초 (타임아웃 + CB) |
| 10초간 즉시 실패 | 성공률 84.6% | 76.3% (CB가 반열림까지 정상 요청도 막음. 대신 장애 서비스 호출을 줄임) |

자세한 내용: [부하 테스트](docs/experiments/2026-12-08-load-test.md) · [초과 판매 재현과 수정](docs/experiments/2026-12-08-stock-oversell.md) · [장애 연출 실험](docs/experiments/2026-12-08-errorful-resilience.md) · [보안 점검](docs/security/2026-12-08-security-check.md) · [설계 결정 기록(ADR)](docs/adr/README.md)

---

# **트러블슈팅**

**1. 재고 관리 동시성 문제**
- 문제:
- MSA 환경에서 Feign Client 호출 시 재고 차감 트랜잭션 유지 실패
- 주문 서비스와 상품 서비스 간 통신 과정에서 재고 정합성 깨짐
- 원인: 
- 비관적 락이 서비스 경계를 넘어 전파되지 않음
- 분산 트랜잭션 미적용으로 인한 데이터 불일치
- 해결: 
- Redis를 사용한 재고 관리로 전환
- 스케줄러를 통해 Redis의 재고 데이터를 주기적으로 DB와 동기화
- 실시간 재고는 Redis에서 관리하고, DB는 최종 정합성 보장
- 개선 효과: 
- Redis의 빠른 처리 속도로 성능 향상
- 주기적 동기화로 안정적인 데이터 관리

**2. 모니터링 시스템 부재**
- 문제: 시스템 장애 감지 및 분석 어려움
- 원인: 모니터링 도구 부재
- 해결: Prometheus와 Grafana를 활용한 모니터링 시스템 구축  

**3. 조회할 때마다 재고가 되살아나는 초과 판매**
- 문제: 재고 100개 상품에 주문 1,000건과 상품 조회를 동시에 보내면 292~414건이 판매됨
- 원인: 재고 차감은 Lua로 원자적이었지만, 상품 조회가 Redis 재고를 GET한 뒤 같은 값을 다시 SET하고 있었다. 그 사이의 차감이 옛 값으로 덮여 사라졌다 (lost update)
- 해결: 조회는 읽기만 하고, 키가 없을 때만 DB 값을 `SET NX`로 채움. 상품 등록 시 Redis 재고 적재. Testcontainers 동시성 테스트로 회귀 방지
- 결과: 같은 조건에서 정확히 100건 판매

**4. Circuit Breaker가 동작하지 않던 문제**
- 문제: `@CircuitBreaker`·`@Retry`가 붙어 있었지만 상품 서비스를 내려도 Circuit Breaker가 열리지 않음
- 원인: 애노테이션이 private 메서드·같은 클래스 내부 호출에 붙어 Spring AOP 프록시가 개입하지 못함. 애스펙트 순서도 CB가 Retry 바깥이라 Retry의 fallback이 실패를 삼킴
- 해결: Feign 호출을 별도 빈의 public 메서드로 분리, 애스펙트 순서를 Retry(바깥)·CB(안쪽)로 정정, 4xx는 장애 집계에서 제외
- 결과: 상품 서비스 중단 시 재시도 후 503, CB OPEN 이후 즉시 503, 복구 시 자동 CLOSED 확인

**5. 게이트웨이 차단 우회**
- 문제: 재고 변경 API가 게이트웨이로 노출돼 일반 사용자가 재고를 바꿀 수 있었고, 경로 패턴으로 막은 뒤에도 `/product-service//internal/...`(빈 세그먼트)로 우회됨
- 원인: 게이트웨이의 경로 패턴은 빈 세그먼트를 다르게 보지만, 백엔드(Spring MVC)는 경로를 정규화해 같은 API로 처리
- 해결: 게이트웨이 필터에서 백엔드와 같은 방식으로 경로를 정규화(디코딩, 빈 세그먼트, `./..`)한 뒤 검사
