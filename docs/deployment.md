# 배포

`develop` 의 구조(서비스 넷 + Kafka)를 띄우는 방법을 설명한다. **실제 운영은 `toss/main` 브랜치**로,
Kafka와 Redis 없이 서버 한 대에서 돈다. 운영 배포 절차는 그 브랜치의 `docs/deployment.md` 에 있다.

## CI

`.github/workflows/ci-cd.yml`: `develop` 으로 가는 PR 에서 JDK 21(Temurin)으로 빌드하고 테스트한다.
같은 파일의 CD 잡은 `main` push 에만 도는데 `main` 은 더 이상 쓰지 않으므로 `develop` 에서는 배포가 일어나지 않는다.

## 서버 환경변수

서버에 띄울 때 주는 값이다. 저장소나 이미지에 비밀값을 커밋하지 않는다.

| 분류 | 환경변수 |
|------|--------|
| DB | `POSTGRES_DB`, `POSTGRES_USER`, `POSTGRES_PASSWORD`, `POSTGRES_URL` — 서비스별로 띄우면 거래소·증권사·부가가 각자 자기 RDS 인스턴스와 계정(`stockit_<서비스>`, `db/service-role.sql`)을 받는다(`<서비스>_DB_URL`·`<서비스>_DB_PASSWORD`). 시세는 DB 가 없다 |
| Redis | `SPRING_REDIS_HOST`, `SPRING_REDIS_PORT` |
| Kafka | `KAFKA_BOOTSTRAP_SERVERS` |
| KIS | `KIS_API_APPKEY`, `KIS_API_APPSECRET` |
| Kakao | `KAKAO_REST_API_KEY`, `KAKAO_CLIENT_SECRET`, `KAKAO_REDIRECT_URI` |
| 기타 | `JWT_SECRET`, `FIREBASE_CREDENTIALS_BASE64`, `GEMINI_API_KEY`, `PYTHON_ANALYSIS_URL` |
| 시큐리티 | `APP_CORS_ALLOWED_ORIGINS`, `APP_ADMIN_EMAILS` |

> `APP_CORS_ALLOWED_ORIGINS`는 배포 필수입니다. 와일드카드 오리진을 더 이상 허용하지
> 않으므로(자격증명 동반 요청과 함께 쓸 수 없음) 도메인을 명시해야 하며, **미설정 시
> 애플리케이션이 기동에 실패합니다(fail-fast)**. 빈 목록은 모든 오리진 차단이라 조용히
> 뜨면 원인 추적이 어려워 의도적으로 기동을 막습니다. 값은 스킴 포함·끝 슬래시 없이
> 작성합니다(`https://foo.com` ⭕ / `https://foo.com/` ❌).
>
> `APP_ADMIN_EMAILS`가 비면 관리자 API에 아무도 접근할 수 없습니다(fail-closed).
> **허용목록에 넣는 주소는 반드시 이미 가입된 계정이어야 합니다** — 회원가입에 이메일
> 소유 검증이 없어(`LocalMemberService.signup`은 중복만 검사), 아직 가입하지 않은 주소를
> 넣으면 그 주소로 먼저 가입한 사람이 관리자 권한을 갖습니다. 관리자를 추가할 때는
> 해당 계정의 가입 여부를 먼저 확인하세요. 근본 해법은 `Member.role` 승격입니다(#212).

> `CLAUDE_API_KEY`, `DART_API_KEY`는 로컬 개발 전용이다.

## 거래소 샤드 환경변수

거래소 DB 를 나눌 때 **거래소 서버에만** 준다(설정 의미와 제약은 `docs/matching-engine.md` 의 "샤드"). 증권사·부가·시세와 `app` 에는 주지 않는다. 단 `MATCHING_HOT_STOCKS` 는 예외로 모든 서비스에 같은 값을 준다.
`STOCKIT_EXCHANGE_SHARDING_ENABLED` 가 없으면 기존 `POSTGRES_*` 로 DB 하나를 쓴다.

| 환경변수 | 뜻 |
|----------|----|
| `STOCKIT_EXCHANGE_SHARDING_ENABLED` | `true` 면 샤드를 켠다 |
| `STOCKIT_EXCHANGE_SHARDING_PARTITION_COUNT` | `matching.commands` 의 실제 파티션 수와 같게. 다르거나 토픽이 없으면 기동에 실패하므로 토픽을 먼저 만든다 |
| `STOCKIT_EXCHANGE_SHARDING_SHARDS_<n>_URL` · `_USERNAME` · `_PASSWORD` | 샤드 n 의 접속 정보(n 은 0 부터, 비밀번호는 시크릿) |
| `STOCKIT_EXCHANGE_SHARDING_SHARDS_<n>_POOL_SIZE` | 샤드별 풀 크기. 서버 수 × 풀 크기 ≤ 그 RDS 의 `max_connections` |
| `STOCKIT_EXCHANGE_SHARDING_SHARDS_<n>_PARTITIONS` | 담당 파티션(쉼표 구분). 모든 샤드에서 비우면 연속 구간 |
| `SPRING_JPA_OPEN_IN_VIEW=false` | 샤드를 켜면 필수 |
| `MATCHING_HOT_STOCKS` | `005930:3,000660:7` 형식의 바쁜 종목 표. **모든 서비스에 같은 값** |

샤드 DB 는 기동 때 `db/shard/exchange-schema.sql` 로 스키마가 만들어진다. 기존 거래소 DB 를 샤드로 쓰려면 V22 를 먼저 적용한다.

## Compose 구성

- 개발: `docker-compose.yml` — Traefik, PostgreSQL(`db`), Redis, Backend, k6, 모니터링(prometheus/grafana/exporters)
- 스테이징 부하 측정(호스트 분리): `docker-compose.staging-app.yml`(측정 대상 — 시세·거래소·증권사·부가 네 컨테이너, 소켓 서버, 경로로 나눠 주는 게이트웨이, `traefik/staging-routes.yml`. DB 는 거래소·증권사·부가 RDS 인스턴스 셋) · `docker-compose.staging-ops.yml`(k6·Prometheus·Grafana) · `docker-compose.staging-kafka.yml`(체결 큐 브로커 1대). 각 파일 머리 주석에 필요한 `.env` 와 보안 그룹이 있다
- `docker-compose.prod.yml`, `traefik/dynamic_conf.yml`: 옛 단일 이미지 운영 구성(Kafka 없음)이라 지금 코드로는 뜨지 않는다. 운영은 `toss/main` 이 따로 가진다

## 모니터링

- **Prometheus**: 애플리케이션은 Actuator + Micrometer로 `/actuator/prometheus` 메트릭을 노출한다.
- **Grafana**: `monitoring/grafana/dashboards/` 의 대시보드를 프로비저닝으로 자동 로드한다. 매칭 엔진 지표는 `mixed-load-dashboard.json`.
- **PostgreSQL 슬로우 쿼리** — `pg_stat_statements` (init SQL: `monitoring/postgres/init-pg-stat-statements.sql`).

## 게이트웨이

Traefik 이 경로를 서비스로 나눈다. 스테이징은 `traefik/staging-routes.yml` 기준으로 `/ws`는 소켓 서버, 부하 진입점은 시세, 미션과 알림은 부가,
나머지 `/api/**` 는 증권사로 보내고 `/internal/**` 은 막는다(서비스 사이 동기 조회는 compose 네트워크 안에서만 오간다).

## 서비스별 이미지

`Dockerfile` 하나로 실행 jar 여섯 개를 모두 만들고(`./gradlew bootJar`), 빌드 인자 `MODULE` 로 담을 jar 를 고른다.

```bash
docker build --build-arg MODULE=broker -t stockit-broker .   # market · exchange · broker · extra · socket
docker build -t stockit .                                     # 기본 MODULE=app — 넷을 한 프로세스로
```

빌드 단계는 `MODULE` 을 쓰지 않아 다섯 이미지가 같은 빌드 캐시를 쓴다.

