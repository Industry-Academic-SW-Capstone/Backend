# WebSocket 설계

실시간 시세/호가 스트리밍과 KIS WebSocket 연동 구조를 설명합니다.
관련 코드는 `global/websocket`, `global/config/WebSocketConfig` 에 있습니다.

## 설계 모델: 서버 주도 스트리밍

클라이언트는 서버로 명령(메시지)을 보내지 않고 **구독만** 하며, 실시간 데이터(시세, 체결량 등)를
**받기만** 합니다. 서버는 클라이언트의 구독/해제 이벤트에 반응해 KIS 구독을 제어합니다.

통신 방식으로 WebSocket을 택한 이유:
- Polling — 잦은 체결 정보를 놓쳐 실시간 경험 제공이 어려움
- SSE — 서버→클라이언트 단방향
- WebSocket — 지속적 양방향, 헤더 오버헤드가 작아 HTTP보다 효율적

## STOMP 브로커 설정 (`WebSocketConfig`)

`@EnableWebSocketMessageBroker` 기반.

| 항목 | 값 |
|------|-----|
| 연결 엔드포인트 | `/ws` (SockJS 지원) |
| 클라이언트 구독 prefix | `/topic`, `/queue` (인메모리 SimpleBroker 브로드캐스트) |
| 서버 수신 prefix | `/app` |

시세 토픽은 종목별로 `/topic/stock/{종목코드}` 형태를 사용합니다.

## @MessageMapping 대신 @EventListener

클라이언트가 서버에 명령을 보내는 구조가 아니라 **구독에 반응해 서버 로직을 실행**하는 구조라,
`@MessageMapping`(STOMP 표준 명령 처리) 대신 STOMP 세션 이벤트를 구독합니다.
이로써 KIS 구독을 효율적으로 관리합니다.

## 구독 관리 (`WebSocketSubscriptionManager`)

종목별 구독자를 참조 카운팅으로 관리해 **첫 구독자일 때만 KIS에 구독**하고 **마지막 구독자가 나갈 때만
해제**합니다. 불필요한 외부 연결/구독을 줄이는 핵심입니다.

필드 (모두 `ConcurrentHashMap`):

| 필드 | 의미 |
|------|------|
| `viewerCounts: Map<String, AtomicInteger>` | 종목별 화면(체결가) 구독자 수 |
| `orderBookViewerCounts: Map<String, Integer>` | 종목별 호가 구독자 수 |
| `openOrders: Map<String, Set<Long>>` | 종목별 오더북에 열린 주문 번호 |
| `sessionSubscriptions: Map<String, Set<String>>` | 세션ID → 구독 종목 집합 |
| `subscriptionIds: Map<String, Map<String, String>>` | 세션ID → (구독ID → 종목코드). 구독ID 는 세션 안에서만 유일해서 세션별로 둔다 |

- 화면 구독자 수는 `AtomicInteger.incrementAndGet()` / `decrementAndGet()`로 원자 처리 (레이스 컨디션 방지).
- 열린 주문은 수가 아니라 **주문 번호 집합**입니다. 같은 통보가 두 번 와도(최소 한 번 전달) 결과가 같습니다.
- `hasActiveReason(stockCode)` — 화면 구독자 또는 열린 주문이 하나라도 있으면 구독 유지.
  즉 화면을 닫아도 미체결 주문이 있으면 시세 구독을 유지합니다.

## 열린 주문 따라가기 (`OpenOrderReportConsumer` → `OrderSubscriptionCoordinator`)

시세는 증권사·거래소가 부르지 않고, 거래소 결과 통보(`exchange.reports`, 그룹 `market`, 스레드 1)를 직접 읽습니다.

- `ACCEPTED` → `orderOpened` — 열린 주문 등록, 그 종목의 첫 이유면 KIS 구독
- 남은 수량 0 인 `FILL`, `CANCELED`·`EXPIRED`·`REJECTED` → `orderClosed` — 제거, 이유가 모두 없어지면 KIS 해제
- 열린 주문은 메모리에만 있어, 기동하면 거래소에 열린 주문을 물어(`contract.ExchangeQueryClient`) 되살린 **뒤에** 리스너를 시작합니다.
  먼저 받으면 되살리기 전에 처리한 "닫힘"이 뒤늦은 "열림"에 덮여 구독이 남을 수 있습니다.
- 시세는 KIS 웹소켓 연결 수 제한 때문에 인스턴스 하나로 운영합니다.

## 세션 이벤트 처리 (`StockSubscriptionEventListener`)

`@EventListener`로 STOMP 세션 이벤트를 구독합니다.

- **`SessionSubscribeEvent`** — 구독자 수 증가, 첫 구독자면 KIS 구독 요청, 세션-종목 매핑 갱신
- **`SessionUnsubscribeEvent`** — 구독자 수 감소, 마지막 구독자면 KIS 구독 해제
- **`SessionDisconnectEvent`** — 세션이 구독하던 모든 종목을 정리, 각 종목이 0이 되면 KIS 해제
- 호가(`/topic/stock/{code}/orderbook`)도 구독자 수를 세서 첫 구독자일 때 KIS 호가를 구독하고 0이 되면 해제한다.
  수를 세고 KIS 를 부르는 사이에 다른 세션이 끼어들면 구독이 어긋나므로 `orderBookLock` 안에서 함께 처리한다.

## KIS WebSocket 클라이언트 (`KisWebSocketClient`)

`TextWebSocketHandler`를 확장해 KIS 실시간 서버와 연결합니다.

- 접속 URL: `kis.api.websocket-url`(기본 `ws://ops.koreainvestment.com:21000`). 부하 측정 때는 가짜 KIS 를 가리키게 한다
- 처음 연결 시에만 세션을 열고 구독을 진행, 구독 종목은 동기화된 `Set`으로 추적
- **메시지 처리** (`handleTextMessage`):
  - 실시간 데이터 — 파이프 구분 (`0|TR|건수|데이터`) → 파싱 후 시세 DTO 생성.
    한 프레임에 여러 건이 `^` 로 이어 올 수 있어 `KisRealtimeRecords` 가 건수만큼 나눠 모두 처리한다
  - JSON 응답 — 구독 성공, 핑퐁 등
- **브로드캐스트** — `SimpMessagingTemplate.convertAndSend("/topic/stock/{code}", dto)`로 내부 브로커에 전달,
  `SimpleBrokerMessageHandler`가 해당 토픽 구독 세션들에 STOMP MESSAGE 프레임을 팬아웃
- **체결 이벤트 발행** — 체결 데이터를 파싱해 `LimitOrderFillEventMessage`를 발행 → 매칭 엔진과 연동.
  수신 스레드는 Kafka 기록 확인을 기다리지 않는다(다음 틱이 늦어지지 않게)
  ([matching-engine.md](matching-engine.md))
- **재연결** — 연결 끊김 시 `MAX_RECONNECT_ATTEMPTS`까지 지수적으로 재시도

## 브로드캐스트 플로우 (요약)

```
1. 클라이언트가 /topic/stock/{code} SUBSCRIBE
2. StockSubscriptionEventListener가 이벤트 수신 → 세션-종목 매핑 갱신
3. 첫 구독자일 때만 KisWebSocketClient가 KIS에 구독
4. KIS 콜백 메시지 → 파싱 → 시세 DTO
5. SimpMessagingTemplate.convertAndSend()
6. SimpleBrokerMessageHandler가 구독 세션들에 팬아웃
```

## 느린 클라이언트 보호 (`stockit.websocket.outbound.*`)

사용자 전달은 `clientOutboundChannel` 스레드 풀(코어 수 × 2)이 모든 세션에 나눠 쓰고, Tomcat 은 소켓에 블로킹으로 쓴다.
읽지 않는 클라이언트가 있으면 그 쓰기에서 스레드가 묶이고, 기본값으로는 출력 대기열에 상한이 없어 메시지가 힙에 쌓인다.
기본값을 아래처럼 바꿔 둔다.

| 설정 | 값 | 기본값 | 하는 일 |
|------|-----|--------|---------|
| `blocking-send-timeout` | 1s | Tomcat 20s | 소켓에 자리가 날 때까지 기다리는 시간. 세션 연결 시 Tomcat 세션 속성으로 넣는다(`BlockingSendTimeoutDecorator`) |
| `send-time-limit` | 2s | Spring 10s | 한 세션에 보내는 데 이 시간을 넘으면 세션을 닫는다 |
| `send-buffer-size-limit` | 64KB | Spring 512KB | 한 세션에 쌓인 미전송 메시지가 이 크기를 넘으면 세션을 닫는다 |
| `queue-capacity` | 100000 | 무제한 | 출력 대기열 상한. 넘치면 가장 오래된 메시지부터 버린다(`BoundedOutboundExecutor`, `websocket.outbound.dropped`) |

- 대기열이 넘칠 때 새 메시지를 거절하지 않는 이유: 거절은 메시지를 만든 KIS 수신 스레드로 예외가 돌아간다.
- 운영 이미지는 `-XX:+ExitOnOutOfMemoryError` 로 OOM 이면 종료해 재시작되게 한다(좀비 방지).

## 제약 / 참고

- KIS WebSocket은 하나의 토큰으로 **최대 100개 종목 구독** 가능 → 참조 카운팅으로 중복/불필요 구독을 줄여 대응.
- 동시성: 구독 상태는 `ConcurrentHashMap` + `AtomicInteger`로 관리(락프리).

## 관련 파일

- `global/config/WebSocketConfig.java` — STOMP 설정, 느린 클라이언트 보호
- `global/config/WebSocketOutboundProperties.java` — 보호 설정값
- `global/websocket/outbound/BlockingSendTimeoutDecorator.java` — Tomcat 블로킹 전송 대기 시간
- `global/websocket/outbound/BoundedOutboundExecutor.java` — 상한 있는 출력 대기열
- `global/websocket/client/KisRealtimeRecords.java` — 묶음 프레임 나누기
- `global/websocket/client/KisFeedMetrics.java` — KIS 프레임 처리 지표
- `global/websocket/manager/WebSocketSubscriptionManager.java` — 구독 참조 카운팅
- `global/websocket/manager/OrderSubscriptionCoordinator.java` — 주문 기반 구독 조정
- `global/websocket/listener/OpenOrderReportConsumer.java` — 거래소 통보로 열린 주문 따라가기, 기동 시 복구
- `global/websocket/listener/StockSubscriptionEventListener.java` — 세션 이벤트 처리
- `global/websocket/client/KisWebSocketClient.java` — KIS 연결·수신·브로드캐스트
- `global/websocket/monitor/WebSocketConnectionMonitor.java` — 연결 모니터링

> 참고: 이 문서는 코드 기준으로 작성되었습니다. 설계 배경 설명은
> [WebSocket 블로그](https://hwanheee.tistory.com/18)를 함께 참고하세요.
