# stockIt

한국투자증권(KIS) Open API의 실시간 체결 틱에 맞춰 사용자 주문을 체결하는 **한국 주식 모의투자 플랫폼**입니다.
증권사(주문, 정산)와 거래소(오더북, 체결)를 서비스로 나누고 Kafka 메시지로만 주고받게 해, 종목마다 작성자가 하나인 매칭 엔진을 만들었습니다.
대회, 미션, 랭킹, AI 종목 분석 같은 부가 기능을 함께 제공합니다.

> **브랜치**: `develop` 이 주 개발 브랜치입니다(이 문서가 설명하는 구조).
> 실제 운영은 `toss/main` 으로, 비용을 줄이려고 Kafka와 Redis 없이 서버 한 대에서 RDB 체결로 돌립니다.

## 아키텍처

![전체 아키텍처](docs/images/architecture-overview.png)

스테이징에서 측정할 때의 구성입니다(소켓 서버 3대, 거래소 서버 6대, 샤드 4개). 서비스 사이 메시지는 [docs/architecture.md](docs/architecture.md) 의 그림에 있습니다.

| 서비스 | 하는 일 | 데이터 |
|--------|---------|--------|
| `market` 시세 | KIS 실시간 시세와 호가 수신, Redis Pub/Sub 으로 한 번 publish, 체결 틱 → FILL 명령, 구독자나 열린 주문이 있는 종목 구독 | 없음 (현재가는 Redis) |
| `exchange` 거래소 | 오더북, 주문 접수, 체결, 취소, 만료, 결과 통보 | 거래소 DB (샤드 가능) |
| `broker` 증권사 | 주문 접수와 홀딩, 정산, 계좌와 포트폴리오, 회원, 인증, 대회, 랭킹, 종목 조회, 차트, AI 분석 | 증권사 DB |
| `extra` 부가 | 미션, 푸시 알림(FCM), 칭호 | 부가 DB |
| `socket` 소켓 서버 | 사용자 웹소켓(STOMP)만 받아 Redis 로 받은 시세를 구독자에게 팬아웃. 여러 대로 늘린다 | 없음 |

네 서비스는 각자 실행 jar 로 따로 띄울 수도 있고, `app` 모듈로 한 프로세스에 띄울 수도 있습니다(로컬 개발, 통합 테스트).
소켓 서버는 WebFlux 라 `app` 에 넣지 않고 늘 따로 띄웁니다.
서비스 모듈끼리는 서로 의존할 수 없고 빌드가 막습니다. 서비스 사이 계약(메시지, 조회 인터페이스)은 `contract`, 공통 인프라는 `common` 에 있습니다.

## 핵심 설계

- **종목마다 작성자 하나**: 오더북을 바꾸는 명령(주문, 체결, 취소, 만료)은 모두 종목 코드를 키로 같은 Kafka 파티션에 들어가고,
  그 파티션의 워커 하나가 도착 순서대로 처리합니다. 락으로 경합을 막는 대신 경합이 생기지 않게 했습니다.
- **결과는 통보로**: 거래소는 계좌를 모릅니다. 체결과 취소 결과를 FIX Execution Report 모양의 통보로 보내고, 계좌를 고치는 것은 증권사 정산 워커뿐입니다.
- **최소 한 번 전달, 한 번 반영**: 처리 위치(워터마크)를 업무 변경과 같은 트랜잭션에 기록해 재전달을 거르고,
  보낼 메시지는 아웃박스에 함께 적어 커밋된 것만 나갑니다. 정산과 홀딩 해제는 유니크 키로 멱등합니다.
- **샤드**: 한 종목은 한 파티션에만 들어가므로 파티션 묶음별로 거래소 DB 를 나눠도 종목 데이터가 한 DB 안에 머뭅니다.
  체결 번호는 시간, 파티션, 순번을 묶은 53비트 값이라 샤드를 넘어도 겹치지 않습니다.

- **시세는 한 번 보내고 소켓 서버가 나눠 보냄**: 시세 서버는 KIS 시세를 Redis Pub/Sub 에 종목마다 한 번 publish 하고, 소켓 서버들이 받아 자기 구독자에게 보냅니다.
  사용자가 늘면 소켓 서버만 늘립니다. 한 종목의 구독자는 세션으로 나눠 팬아웃 스레드 여러 개가 함께 보냅니다.
- **느린 사용자 격리**: 소켓에 논블로킹으로 쓰고, 막히면 세션별 상한 있는 대기열에만 쌓습니다. 대기열이 차면 그 세션만 닫아 다른 사용자는 영향을 받지 않습니다.

체결 흐름과 실패 처리는 [docs/matching-engine.md](docs/matching-engine.md), 실시간 시세는 [docs/websocket.md](docs/websocket.md) 에 있습니다.

## 기술 스택

| 구분 | 내용 |
|------|------|
| 언어 / 프레임워크 | Java 21, Spring Boot 3.5.6, Gradle 멀티 모듈 |
| 메시징 | Kafka 3.9 (KRaft) |
| 데이터 | PostgreSQL 17, Redis 7, Flyway |
| 실시간 | WebFlux 소켓 서버(WebSocket 위 STOMP), Redis Pub/Sub, KIS WebSocket |
| 외부 연동 | KIS Open API, Kakao OAuth, Firebase FCM, Gemini |
| 테스트 | JUnit 5, Testcontainers(PostgreSQL, Kafka), ArchUnit, Checkstyle |
| 관측 | Spring Actuator, Micrometer, Prometheus, Grafana |
| 인프라 | Docker Compose, Traefik, GitHub Actions |

## 빠르게 실행하기

```bash
docker-compose up -d db redis kafka kafka-init              # 의존 서비스
SPRING_PROFILES_ACTIVE=local ./gradlew :app:bootRun         # 네 서비스를 한 프로세스로 (8080)
./gradlew :socket:bootRun                                   # 소켓 서버 (8095, 사용자 웹소켓 /ws)
```

서비스별 실행, 프로파일, 환경 변수(`.env`)는 [docs/development.md](docs/development.md) 를 참고하세요.
API 문서는 실행 후 `/swagger-ui/` 에서 볼 수 있습니다.

```bash
./gradlew build    # 테스트 + Checkstyle + ArchUnit
./gradlew test     # 테스트만 (Testcontainers 사용, Docker 필요)
```

## 문서

| 문서 | 내용 |
|------|------|
| [docs/architecture.md](docs/architecture.md) | 모듈, 도메인 구조, 서비스 사이 이벤트와 동기 조회, 캐싱 |
| [docs/matching-engine.md](docs/matching-engine.md) | 매칭 엔진: 명령, 통보, 워터마크, 아웃박스, 정산, 샤드, 실패 처리, 지표 |
| [docs/websocket.md](docs/websocket.md) | 실시간 시세: 시세 서버 → Redis Pub/Sub → 소켓 서버, KIS 구독 대조, 느린 사용자 처리 |
| [docs/development.md](docs/development.md) | 로컬 설정, 프로파일, 환경 변수, 테스트, 마이그레이션 |
| [docs/deployment.md](docs/deployment.md) | CI, 서비스별 이미지, 스테이징 구성, 시크릿 |
| [docs/conventions.md](docs/conventions.md) | 코드 컨벤션과 정적 검사 |
| [AGENTS.md](AGENTS.md) | AI 코딩 에이전트용 가이드 (`CLAUDE.md` 는 이 파일을 가리킴) |
