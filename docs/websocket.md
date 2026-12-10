# WebSocket 설계

실시간 시세/호가 스트리밍과 KIS WebSocket 연동 구조를 설명합니다.
시세를 받는 쪽은 시세 서버(`market`의 `global/websocket`), 사용자에게 보내는 쪽은 소켓 서버(`socket` 모듈)입니다.

## 설계 모델: 서버 주도 스트리밍

클라이언트는 서버로 명령(메시지)을 보내지 않고 **구독만** 하며, 실시간 데이터(시세, 체결량 등)를
**받기만** 합니다. 서버는 구독자가 있는 종목만 KIS 에 구독합니다.

통신 방식으로 WebSocket을 택한 이유:
- Polling — 잦은 체결 정보를 놓쳐 실시간 경험 제공이 어려움
- SSE — 서버→클라이언트 단방향
- WebSocket — 지속적 양방향, 헤더 오버헤드가 작아 HTTP보다 효율적

## 구조: 시세 서버 1대 + Redis Pub/Sub + 소켓 서버 N대

```
KIS ──▶ 시세 서버 (market, 1대) ─┬─▶ Kafka matching.commands (체결 명령)
                                 └─▶ Redis PUBLISH md:trade:{code} / md:orderbook:{code}
                                          │
                                          ▼
                                 소켓 서버 (socket, N대) ──▶ 사용자 (STOMP)
                                          │
        KIS 구독 대조 ◀── Redis 해시 md:viewers:{소켓 서버 ID} (구독자가 있는 종목)
```

- **시세 서버**는 사용자 연결을 받지 않습니다. 시세를 종목 채널에 **한 번** publish 하고, 구독자 수만큼 나눠 보내는 일은 하지 않습니다.
  KIS 연결 수 제한과 체결 명령 중복 때문에 한 대로 운영합니다.
- **소켓 서버**는 사용자 웹소켓만 받습니다. 한 서버가 맡는 구독자가 많아지면 서버를 늘립니다.
- 시세는 최신 값만 의미가 있어 저장하지 않는 Redis Pub/Sub 으로, 체결 명령은 빠지면 안 되므로 Kafka 로 보냅니다.
- 채널·키 이름은 `contract` 의 `MarketFeedType`·`MarketFeedViewers` 에 있습니다.

## 시세 서버: 시세 발행 (`MarketFeedPublisher`)

- KIS 체결가·호가(와 구독 직후의 체결가 초기 응답)를 사용자에게 갈 JSON 그대로(전역 SNAKE_CASE 매퍼) 직렬화해 publish 합니다.
- KIS 수신 스레드가 부르므로 Redis 응답을 기다리지 않습니다. 지표 `market.feed.published{type}`, `market.feed.publish.failures`.

## 시세 서버: KIS 구독 이유 (`WebSocketSubscriptionManager`)

| 이유 | 어디서 오나 | KIS 구독 |
|------|-------------|----------|
| 체결가 구독자 | 소켓 서버들이 Redis 에 적은 `trade:{code}` | 체결가 |
| 호가 구독자 | 소켓 서버들이 Redis 에 적은 `orderbook:{code}` | 호가 |
| 열린 주문 (`openOrders: Map<String, Set<Long>>`) | 거래소 결과 통보 | 체결가 |

- `hasActiveReason(stockCode)` — 체결가 구독자 또는 열린 주문이 하나라도 있으면 체결가 구독 유지.
  화면을 닫아도 미체결 주문이 있으면 시세 구독을 유지합니다(체결 틱이 와야 체결된다).
- 열린 주문은 수가 아니라 **주문 번호 집합**입니다. 같은 통보가 두 번 와도(최소 한 번 전달) 결과가 같습니다.
- 구독 이유를 확인하고 KIS 를 부르는 일은 `subscriptionManager` 를 잠그고 합니다. 대조기와 열린 주문 처리가 엇갈려 구독이 남거나 빠지지 않게 합니다.

## 시세 서버: 구독자 대조 (`ViewerSubscriptionReconciler`)

- 모든 `md:viewers:*` 해시를 읽어 구독자가 있는 종목을 모으고, 지난번과 달라진 종목만 KIS 에 구독·해제합니다.
- 소켓 서버가 `md:viewers-changed` 로 바뀜을 알리면 바로, 알림을 놓쳐도 10초마다 다시 맞춥니다. 맞추는 일은 한 스레드에서 차례로 합니다.
- 소켓 서버가 죽으면 그 해시의 TTL(30초)이 지나 사라지고, 다음 대조에서 그 몫의 구독이 풀립니다.

## 시세 서버: 열린 주문 따라가기 (`OpenOrderReportConsumer` → `OrderSubscriptionCoordinator`)

시세는 증권사·거래소가 부르지 않고, 거래소 결과 통보(`exchange.reports`, 그룹 `market`, 스레드 1)를 직접 읽습니다.

- `ACCEPTED` → `orderOpened` — 열린 주문 등록, 그 종목의 첫 이유면 KIS 구독
- 남은 수량 0 인 `FILL`, `CANCELED`·`EXPIRED`·`REJECTED` → `orderClosed` — 제거, 이유가 모두 없어지면 KIS 해제
- 열린 주문은 메모리에만 있어, 기동하면 거래소에 열린 주문을 물어(`contract.ExchangeQueryClient`) 되살린 **뒤에** 리스너를 시작합니다.
  먼저 받으면 되살리기 전에 처리한 "닫힘"이 뒤늦은 "열림"에 덮여 구독이 남을 수 있습니다.

## 시세 서버: KIS WebSocket 클라이언트 (`KisWebSocketClient`)

`TextWebSocketHandler`를 확장해 KIS 실시간 서버와 연결합니다.

- 접속 URL: `kis.api.websocket-url`(기본 `ws://ops.koreainvestment.com:21000`). 부하 측정 때는 가짜 KIS 를 가리키게 한다
- 처음 연결 시에만 세션을 열고 구독을 진행, 구독 종목은 KIS 가 성공을 알린 뒤 동기화된 `Set`에 넣는다
- **메시지 처리** (`handleTextMessage`):
  - 실시간 데이터 — 파이프 구분 (`0|TR|건수|데이터`) → 파싱 후 시세 DTO 생성 → `MarketFeedPublisher`.
    한 프레임에 여러 건이 `^` 로 이어 올 수 있어 `KisRealtimeRecords` 가 건수만큼 나눠 모두 처리한다
  - JSON 응답 — 구독 성공, 핑퐁 등
- **체결 이벤트 발행** — 체결 데이터를 파싱해 `LimitOrderFillEventMessage`를 발행 → 매칭 엔진과 연동.
  수신 스레드는 Kafka 기록 확인을 기다리지 않는다(다음 틱이 늦어지지 않게)
  ([matching-engine.md](matching-engine.md))
- **재연결** — 연결 끊김 시 `MAX_RECONNECT_ATTEMPTS`까지 지수적으로 재시도, 구독 이유가 있는 종목을 모두 다시 구독
- 지표 `market.kis.frame{type}` — 프레임 하나를 수신 스레드가 붙잡은 시간. 사용자 수와 무관해야 한다

## 소켓 서버 (`socket` 모듈)

WebFlux(Reactor Netty) 위의 순수 WebSocket 입니다. Spring 의 STOMP 브로커는 Servlet 에서만 동작하고 쓰기가 블로킹이라,
쓰는 만큼의 STOMP 를 직접 처리합니다. `common` 에 의존하지 않습니다(servlet·JPA·Security 를 끌고 와 WebFlux 서버로 뜨지 않는다).
`app` 에도 넣지 않으므로 로컬에서는 `./gradlew :socket:bootRun` 으로 따로 띄웁니다(`docs/development.md`).

```
Redis ─▶ ① 시세 구독 (Lettuce 이벤트 루프, 읽어서 넘기기만)
           └▶ ② 팬아웃 실행기 (스레드 1개짜리 여럿, 구독자를 세션으로 나눠 묶음마다 하나 → 한 세션이 받는 순서 유지)
                 └▶ ③ 세션별 대기열 → Reactor Netty 가 소켓이 쓸 수 있을 때 꺼내 씀 (논블로킹)
```

### STOMP (`StompSessionHandler`, `StompCodec`)

| 항목 | 값 |
|------|-----|
| 엔드포인트 | `/ws` (`stockit.socket.path`). SockJS 는 받지 않는다 |
| 받는 프레임 | `CONNECT`/`STOMP`, `SUBSCRIBE`, `UNSUBSCRIBE`, `DISCONNECT`, 하트비트 |
| 구독 목적지 | `/topic/stock/{code}`(체결가), `/topic/stock/{code}/orderbook`(호가). 그 밖은 `ERROR` 후 닫음 |
| 하트비트 | 서버 `stockit.socket.heartbeat`(6초)와 클라이언트 값 중 큰 값으로 보내고, 받는 쪽은 그 두 배 동안 아무것도 안 오면 닫는다 |

구독자는 세션 ID 해시로 묶음(= 팬아웃 스레드 수)에 나눠 둡니다(`FeedSubscriptions`). 시세 하나가 오면 구독자가 있는 묶음마다 그 묶음의 스레드에 넘기므로,
한 종목에 구독자가 몰려도 여러 스레드가 나눠 보냅니다. 한 세션은 늘 같은 스레드가 보내서 그 세션이 받는 순서는 지켜지고, 서로 다른 세션 사이의 순서는 지키지 않습니다.

`MESSAGE` 프레임은 세션마다 다른 `subscription` 헤더만 붙이고 나머지(목적지, 본문)는 시세마다 한 번만 만듭니다(`MessageFrames`).
본문은 시세 서버가 만든 JSON 을 읽지 않고 그대로 씁니다.

### 느린 사용자

- 세션마다 상한 있는 대기열(`session-queue-capacity`, 기본 1000)을 둡니다. 소켓이 막히면 스레드는 기다리지 않고 그 세션의 대기열에만 쌓입니다.
- 대기열이 차면 **그 세션만** 닫습니다(close 4001 `slow consumer`, 지표 `socket.session.closed{reason=slow}`). 다른 사용자에게 보내는 스레드는 묶이지 않습니다.
- 팬아웃 실행기 대기열(`fanout-queue-capacity`)이 넘치면 가장 오래된 시세부터 버립니다(`socket.fanout.dropped`).
- Redis 를 읽는 스레드에서 팬아웃을 하지 않는 이유: 늦게 읽으면 Redis 의 pub/sub 출력 버퍼가 차고, 한도(기본 32MB, 또는 8MB 60초)를 넘으면 Redis 가 연결을 끊습니다. 끊기면 다시 구독하고(`socket.feed.resubscribed`), 그사이 시세는 버립니다.

### 구독자 보고 (`ViewerCountReporter`)

- 이 서버에서 어떤 종목의 구독자가 0↔1 로 바뀌면 `md:viewers:{서버 ID}` 해시에 필드를 넣고 빼고 `md:viewers-changed` 로 알립니다.
- 10초마다 해시 전체를 다시 쓰고 TTL 을 30초로 늘립니다. 종료할 때 해시를 지웁니다.

### 설정 (`stockit.socket.*`)

| 설정 | 기본값 | 하는 일 |
|------|--------|---------|
| `path` | `/ws` | 웹소켓 엔드포인트 |
| `allowed-origin-patterns` | `APP_CORS_ALLOWED_ORIGINS` 또는 `*` | 핸드셰이크 Origin 허용 |
| `heartbeat` | 6s | 서버 하트비트 |
| `session-queue-capacity` | 1000 | 세션별 대기열. 차면 그 세션을 닫는다 |
| `fanout-threads` | 0(코어 수) | 팬아웃 실행기 수 = 구독자 묶음 수 |
| `fanout-queue-capacity` | 100000 | 실행기 대기열 합 |

## 제약 / 참고

- KIS WebSocket은 하나의 토큰으로 **최대 100개 종목 구독** 가능 → 구독자가 있는 종목만 구독해 대응.
- 시세 서버는 여전히 한 대입니다(이중화 없음).

## 관련 파일

- `contract/.../MarketFeedType.java`, `MarketFeedViewers.java` — Redis 채널·키 이름
- `market/.../global/websocket/feed/MarketFeedPublisher.java` — 시세 publish
- `market/.../global/websocket/manager/WebSocketSubscriptionManager.java` — KIS 구독 이유
- `market/.../global/websocket/manager/ViewerSubscriptionReconciler.java` — 소켓 서버 구독자로 KIS 구독 맞추기
- `market/.../global/websocket/manager/OrderSubscriptionCoordinator.java` — 주문 기반 구독 조정
- `market/.../global/websocket/listener/OpenOrderReportConsumer.java` — 거래소 통보로 열린 주문 따라가기, 기동 시 복구
- `market/.../global/websocket/client/KisWebSocketClient.java` — KIS 연결·수신·publish
- `market/.../global/websocket/client/KisRealtimeRecords.java` — 묶음 프레임 나누기
- `market/.../global/websocket/client/KisFeedMetrics.java` — KIS 프레임 처리 지표
- `market/.../global/websocket/monitor/WebSocketConnectionMonitor.java` — KIS 연결 모니터링
- `socket/.../stomp/StompSessionHandler.java` — 사용자 STOMP 세션
- `socket/.../stomp/StompCodec.java`, `MessageFrames.java` — STOMP 프레임
- `socket/.../session/FeedSession.java` — 세션별 대기열, 느린 세션 닫기
- `socket/.../session/FeedSubscriptions.java` — 종목별 구독자 표
- `socket/.../fanout/FeedFanout.java` — 팬아웃 실행기
- `socket/.../feed/MarketFeedListener.java` — Redis 시세 구독
- `socket/.../feed/ViewerCountReporter.java` — 구독자 보고

> 참고: 이 문서는 코드 기준으로 작성되었습니다. 설계 배경 설명은
> [WebSocket 블로그](https://hwanheee.tistory.com/18)를 함께 참고하세요.
