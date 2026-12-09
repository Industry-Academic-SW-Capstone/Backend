# AGENTS.md

이 파일은 이 저장소에서 작업하는 AI 코딩 에이전트(Claude Code, Cursor, Copilot 등)를 위한 가이드입니다. 벤더 중립적인 단일 진실 공급원(source of truth)이며, 도구별 파일(예: `CLAUDE.md`)은 이 문서를 가리키기만 합니다.

## 프로젝트 개요

stockIt은 Spring Boot로 구축된 한국 주식 거래 시뮬레이션 플랫폼입니다. 한국투자증권(KIS) API와 연동해 실시간 주식 데이터를 제공하고, WebSocket 기반 실시간 호가창을 지원하며, 대회·미션·랭킹·AI 기반 종목 분석(Gemini) 같은 기능을 포함합니다.

## 상세 문서 (필요 시 참고)

이 파일은 항상 로드되는 오리엔테이션 문서입니다. 깊은 내용은 필요할 때만 해당 `docs/` 파일을 읽으세요:

- `docs/architecture.md` — 패키지/도메인 구조, 이벤트 흐름, 캐싱
- `docs/matching-engine.md` — 매칭 엔진 내부 구조 (거래소 오더북과 Kafka 명령·통보, 종목 파티션 단일 작성자, 워터마크, 아웃박스, 취소·만료, 정산, 실패 처리)
- `docs/websocket.md` — 실시간 스트리밍 설계 (시세 서버 → Redis Pub/Sub → 소켓 서버, KIS 구독 대조, 소켓 서버의 STOMP·느린 사용자 처리)
- `docs/deployment.md`: CI, 서비스별 이미지, 스테이징 구성, 서버 환경변수(샤드 포함), 모니터링. 운영(`toss/main`)과의 관계
- `docs/development.md` — 로컬 설정, 프로파일, 테스트, 마이그레이션
- `docs/conventions.md` — **코드 작성 전 필독**: 네이밍 규칙(DTO 접미사, record), 길이 가이드라인, Spring/JPA 규칙, Checkstyle/ArchUnit/JaCoCo 사용법과 baseline

### `docs/`에 무엇을 넣는가

`docs/`는 **다음 작업자가 작업 전에 참고할 상시 문서**만 담습니다. 현재는 위 6개입니다. 새 파일을 만들기 전에 그 문서가 6개월 뒤에도 유효한지 자문하고, 추가한다면 위 목록에도 함께 올리세요.

**넣지 마세요:**

- **특정 PR·작업의 변경 기록** — 리팩토링 요약, 마이그레이션 후기, 작업 로그. 시간이 지나면 코드와 어긋나고, 읽는 사람에게 현재 상태를 알려주지 못합니다. 정본은 **PR 본문**과 git 이력입니다
- **사용자 판단이 필요한 미결 항목** — 발견한 결함, 보류한 결정, 후속 제안. 애초에 저장소에 쌓지 마세요. 저장소는 **합의된 현재 상태**를 담는 곳이지 미결 목록을 담는 곳이 아닙니다

작업 중 발견한 결함·편차·판단 요청은 **PR 본문에 적습니다.** 리뷰어가 PR 하나만 열면 다 보이고, 머지되면 그 시점의 기록으로 굳고, 저장소에는 남지 않습니다.

## 빌드 & 실행 명령

```bash
# 빌드
./gradlew build              # 테스트 포함 전체 빌드
./gradlew build -x test      # 테스트 제외 빌드
./gradlew clean build        # 클린 빌드

# 실행
./gradlew :app:bootRun       # 네 서비스를 한 프로세스로
./gradlew :broker:bootRun    # 서비스 하나만 (market·exchange·broker·extra·socket, docs/development.md)

# 테스트
./gradlew test                                    # 전체 테스트 실행
./gradlew test --tests "ClassName"                 # 특정 테스트 클래스 실행
./gradlew test --tests "ClassName.methodName"      # 특정 테스트 메서드 실행

# Docker (개발)
docker-compose up -d          # 전체 서비스 시작 (Traefik, PostgreSQL, Redis, Kafka, Backend)
docker-compose down           # 전체 서비스 중지
docker-compose build          # 백엔드 이미지 재빌드

# 부하 테스트 (k6) — 스크립트는 저장소에 없다. 로컬 k6/scripts/ 에 둘 것
docker-compose --profile load-test run --rm k6 run /scripts/matching-engine-test.js
```

## 아키텍처

**Java 21 / Spring Boot 3.5.6 / Gradle**, PostgreSQL 17, Redis 7, Kafka 3.9(KRaft), Flyway 마이그레이션 사용.

### Gradle 모듈

한 저장소 멀티 모듈입니다: `contract`(서비스 사이 계약) · `common`(공통 인프라·설정 리소스·마이그레이션) · `market`(시세) · `exchange`(거래소) · `broker`(증권사) · `extra`(부가) · `socket`(사용자 웹소켓만 받는 소켓 서버, WebFlux, `contract` 에만 의존) · `app`(네 서비스를 한 프로세스로 띄우는 실행 모듈, 서비스를 넘나드는 테스트. 소켓 서버는 넣지 않는다). 네 서비스는 각자 실행 클래스(`grit.launch.<서비스>`)와 실행 jar 가 있고, 각 모듈 테스트는 그 서비스가 혼자 뜨는지 확인합니다. 서비스 모듈끼리는 의존할 수 없습니다(빌드 실패). 패키지 이름은 모듈과 무관하게 `grit.stockIt.…` 그대로입니다. 자세한 배치는 `docs/architecture.md`.

### 패키지 구조 (`grit.stockIt`)

- **`domain/`** — 비즈니스 모듈. 각 모듈은 controller/service/repository/dto/entity 계층으로 구성:
  - `matching` — 지정가·시장가 매칭 엔진 (핵심 거래 로직). 체결·취소·만료 명령을 Kafka 종목 파티션 워커가 처리
  - `order` / `execution` — 주문 접수 및 체결 추적, 이벤트 기반 처리(`LimitOrderFillEvent`)
  - `account` — 포트폴리오 및 현금 관리
  - `stock` — 주식 데이터 및 KIS API 연동
  - `contest` — 거래 대회
  - `ranking` — 성과 랭킹 (Caffeine 캐시, 60초 TTL)
  - `member` / `auth` — 사용자 계정, 카카오 OAuth, 로컬 인증
  - `notification` — FCM 푸시 알림
  - `llm` — Gemini AI 기업 분석
  - `mission` / `title` / `industry` — 게이미피케이션 및 분류

- **`global/`** — 횡단 관심사(cross-cutting) 인프라:
  - `config/` — Security, Redis, JPA, Cache, Flyway, Swagger, 외부 API 프로퍼티
  - `jwt/` — JWT 필터 및 토큰 서비스
  - `exception/` — GlobalExceptionHandler와 커스텀 예외(BadRequestException, ForbiddenException, UntradeableStockException)
  - `websocket/` — KIS WebSocket 클라이언트, 시세 publish(Redis), KIS 구독 관리

- **`job/`** — 배치 작업 (KIS 마스터 파일 다운로드/파싱)

### 핵심 아키텍처 패턴

- **명령 큐**: 체결·취소·만료는 Kafka `matching.commands`(종목 키) → 종목 파티션 워커, 체결 결과는 `exchange.reports`(계좌 키) → 정산 워커
- **이벤트 기반**: 체결·정산과 미션·알림은 Kafka 이벤트(`exchange.reports`, `member.events`, `extra.events`)와 아웃박스로 디커플링
- **3단계 캐싱**: Redis(분산) + Caffeine(로컬 랭킹) + `@Cacheable`
- **WebSocket**: 소켓 서버(`socket`)의 `/ws`에서 순수 WebSocket 위 STOMP, 토픽은 `/topic/stock/{code}`·`/topic/stock/{code}/orderbook`. 시세 서버가 Redis Pub/Sub 으로 한 번 보내고 소켓 서버들이 팬아웃
- **JSON 컨벤션**: Jackson SNAKE_CASE — Java camelCase가 API 응답에서 snake_case로 자동 변환
- **모니터링**: Spring Actuator + Micrometer → Prometheus 메트릭; PostgreSQL 슬로우 쿼리 모니터링은 `pg_stat_statements` 사용(`monitoring/` 참고)

## 환경 & 프로파일

세 가지 Spring 프로파일: `local`(로컬 DB/Redis), `dev`(Docker 서비스, **기본값**), `prod`(외부 DB). 활성 프로파일은 `SPRING_PROFILES_ACTIVE`를 통해 기본적으로 `dev`로 설정됩니다.

필수 환경변수(`.env`에 설정):
- `POSTGRES_DB`, `POSTGRES_USER`, `POSTGRES_PASSWORD`, `POSTGRES_URL`
- `KIS_API_APPKEY`, `KIS_API_APPSECRET`
- `KAKAO_REST_API_KEY`, `KAKAO_REDIRECT_URI`
- `JWT_SECRET`, `GEMINI_API_KEY`, `CLAUDE_API_KEY`, `DART_API_KEY`, `PYTHON_ANALYSIS_URL`
- `APP_CORS_ALLOWED_ORIGINS` — CORS 허용 오리진(쉼표 구분). 로컬은 기본값으로 충분하지만 **배포 시 미설정이면 애플리케이션이 기동에 실패합니다(fail-fast)**
- `APP_ADMIN_EMAILS` — 관리자 API(`/api/admin/**`, `/api/batch-jobs/**`) 허용 이메일(쉼표 구분). 비어 있으면 아무도 통과하지 못합니다(fail-closed)

> 프로덕션 전용 시크릿(예: `KAKAO_CLIENT_SECRET`, `FIREBASE_CREDENTIALS_BASE64`)은 로컬 `.env`가 아니라 배포 시점에 GitHub Actions Secrets와 Docker Compose 환경변수로 주입됩니다. `docs/deployment.md` 참고.

## 테스트

- **단위/통합**: JUnit 5 + Testcontainers(PostgreSQL, Kafka) — 외부 DB·브로커 불필요
- **매칭 테스트**: `LimitOrderFillCoordinatorConcurrencyTest`(재전달, 좀비 워커), `MatchingQueueFlowIntegrationTest`(Kafka 입구 -> 체결 -> 정산, 취소·만료 순서)
- **부하 테스트**: k6 스크립트(`k6/`)와 측정 보조 스크립트(`benchmark/`)는 개인 측정용이라 저장소에 올리지 않습니다(`.gitignore`). 부하 진입점 `POST /api/test/mock-execution`(`LoadTestController`, prod 제외)만 코드에 있습니다

## 데이터베이스 마이그레이션

Flyway SQL 스크립트는 `common/src/main/resources/db/migration/`에 있습니다(V2, V6–V22). V20 부터 서비스마다 DB 가 나뉩니다 — 거래소·증권사·부가는 각자 인스턴스(서비스 이름의 schema), 시세는 DB 없음(`docs/development.md`). Flyway 자동 실행은 비활성화돼 있으며, 초기화는 `FlywayConfig.java`가 담당합니다.

## CI/CD

`develop`이 주 개발 브랜치이고, **실제 운영은 `toss/main` 브랜치**입니다(Kafka와 Redis 없는 단일 서버 구성, 배포 절차는 그 브랜치의 `docs/deployment.md`). `main`은 더 이상 쓰지 않습니다. `develop`에서는 GitHub Actions(`.github/workflows/ci-cd.yml`)가 PR을 JDK 21 Temurin으로 빌드하고 테스트하며, 배포는 일어나지 않습니다. `docs/deployment.md` 참고.

## 코드 컨벤션

전체 규칙은 `docs/conventions.md`에 있습니다 — **코드 작성·이름 변경 전 반드시 읽으세요**. 위반 시 빌드가 실패합니다(`./gradlew build`에서 Checkstyle + ArchUnit 실행). 핵심 사항:

- **Lombok**: `@Getter`, `@Builder`, `@NoArgsConstructor(access = PROTECTED)`, `@Slf4j`; 생성자 주입만 사용(`@RequiredArgsConstructor`, 필드 `@Autowired` 금지); 엔티티에 `@Setter` 금지
- **DTO**: `dto/` 패키지에 `{Action}Request` / `{Domain}Response`; Java record 선호; `Dto` 접미사 절대 금지. DTO **필드** 이름 변경은 API 계약을 바꿉니다(전역 SNAKE_CASE Jackson) — 클래스 이름 변경은 안전하지만 필드 이름 변경은 프론트엔드 협의 필요
- **아키텍처**: 컨트롤러는 레포지토리를 직접 참조하면 안 됩니다(서비스를 경유)
- **REST 경로**: `/api/{domain}` (예: `/api/members`, `/api/orders`)
- **주석**: 코드로 표현할 수 없는 제약만 `//` 한 줄로. 클래스·메서드 위 설명 블록과 javadoc 형식(`@param`, `{@link}`, `<p>`) 금지 — 배경·트레이드오프는 PR 본문에
- **검증**: 요청 바디에 JSR-303 `@Valid`
- **API 문서**: SpringDoc OpenAPI 애노테이션(`@Operation`, `@Tag`) — Swagger UI는 `/swagger-ui/`
- **Baseline**: 기존 위반은 억제돼 있습니다(`config/checkstyle/suppressions.xml`, `app/src/test/resources/archunit_store/`) — 여기에 신규 항목을 절대 추가하지 마세요
