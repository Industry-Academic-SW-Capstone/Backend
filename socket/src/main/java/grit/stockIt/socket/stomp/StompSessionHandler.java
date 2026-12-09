package grit.stockIt.socket.stomp;

import grit.stockIt.socket.config.SocketProperties;
import grit.stockIt.socket.session.FeedKey;
import grit.stockIt.socket.session.FeedSession;
import grit.stockIt.socket.session.FeedSessions;
import grit.stockIt.socket.session.FeedSubscriber;
import grit.stockIt.socket.session.FeedSubscriptions;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;
import org.springframework.web.reactive.socket.WebSocketHandler;
import org.springframework.web.reactive.socket.WebSocketMessage;
import org.springframework.web.reactive.socket.WebSocketSession;
import reactor.core.publisher.Mono;

import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;

// 프론트가 쓰는 STOMP 만 받는다: CONNECT, SUBSCRIBE, UNSUBSCRIBE, DISCONNECT, 하트비트. 사용자가 보내는 메시지(SEND)는 없다.
@Slf4j
@Component
public class StompSessionHandler implements WebSocketHandler {

    private final SocketProperties properties;
    private final FeedSessions sessions;
    private final FeedSubscriptions subscriptions;
    private final Counter protocolErrors;

    public StompSessionHandler(SocketProperties properties, FeedSessions sessions, FeedSubscriptions subscriptions,
                               MeterRegistry meterRegistry) {
        this.properties = properties;
        this.sessions = sessions;
        this.subscriptions = subscriptions;
        this.protocolErrors = Counter.builder("socket.session.closed").tag("reason", "protocol").register(meterRegistry);
    }

    @Override
    public Mono<Void> handle(WebSocketSession webSocket) {
        FeedSession session = new FeedSession(webSocket, properties.sessionQueueCapacity());
        sessions.add(session);
        // 끊긴 연결에 쓰던 흐름은 오류로 끝난다. 정리는 그 흐름을 기다리지 않고 받는 쪽이 끝날 때 한다.
        Mono<Void> outbound = webSocket.send(session.outbound().map(webSocket::textMessage))
                .onErrorResume(error -> Mono.empty());
        Mono<Void> inbound = webSocket.receive()
                .map(WebSocketMessage::getPayloadAsText)
                .doOnNext(text -> onText(session, text))
                .then()
                .onErrorResume(error -> Mono.empty())
                .doFinally(signal -> {
                    session.completeOutbound();
                    cleanUp(session);
                });
        return inbound.and(outbound);
    }

    private void onText(FeedSession session, String text) {
        session.markReceived();
        try {
            for (StompFrame frame : StompCodec.decode(text)) {
                onFrame(session, frame);
            }
        } catch (StompException e) {
            rejectAndClose(session, e.getMessage());
        }
    }

    private void onFrame(FeedSession session, StompFrame frame) {
        switch (frame.command()) {
            case "CONNECT", "STOMP" -> connect(session, frame);
            case "SUBSCRIBE" -> subscribe(session, frame);
            case "UNSUBSCRIBE" -> unsubscribe(session, frame);
            case "DISCONNECT" -> disconnect(session, frame);
            default -> throw new StompException("지원하지 않는 프레임: " + frame.command());
        }
    }

    private void connect(FeedSession session, StompFrame frame) {
        long server = properties.heartbeat().toMillis();
        long[] client = parseHeartbeat(frame.header("heart-beat"));
        // STOMP 하트비트 협상: 한쪽이 0 이면 그 방향은 끈다. 받는 쪽은 약간 늦어도 끊지 않게 두 배까지 기다린다.
        Duration sendInterval = Duration.ofMillis(server > 0 && client[1] > 0 ? Math.max(server, client[1]) : 0);
        Duration receiveTimeout = Duration.ofMillis(server > 0 && client[0] > 0 ? Math.max(server, client[0]) * 2 : 0);
        session.markConnected(sendInterval, receiveTimeout);
        Map<String, String> headers = new LinkedHashMap<>();
        headers.put("version", "1.2");
        headers.put("heart-beat", server + "," + server);
        session.offer(StompCodec.encode("CONNECTED", headers, ""));
    }

    private void subscribe(FeedSession session, StompFrame frame) {
        requireConnected(session);
        String subscriptionId = frame.header("id");
        if (subscriptionId == null) {
            throw new StompException("SUBSCRIBE 에 id 가 없다");
        }
        Optional<FeedKey> key = FeedKey.fromDestination(frame.header("destination"));
        if (key.isEmpty()) {
            throw new StompException("받지 않는 목적지: " + frame.header("destination"));
        }
        if (session.putSubscription(subscriptionId, key.get()) == null) {
            subscriptions.add(key.get(), new FeedSubscriber(session, StompCodec.escape(subscriptionId)));
        }
    }

    private void unsubscribe(FeedSession session, StompFrame frame) {
        requireConnected(session);
        String subscriptionId = frame.header("id");
        FeedKey key = subscriptionId != null ? session.removeSubscription(subscriptionId) : null;
        if (key != null) {
            subscriptions.remove(key, new FeedSubscriber(session, StompCodec.escape(subscriptionId)));
        }
    }

    private void disconnect(FeedSession session, StompFrame frame) {
        String receipt = frame.header("receipt");
        if (receipt != null) {
            session.offer(StompCodec.encode("RECEIPT", Map.of("receipt-id", receipt), ""));
        }
        session.completeOutbound();
    }

    private void requireConnected(FeedSession session) {
        if (!session.isConnected()) {
            throw new StompException("CONNECT 전에 보낸 프레임");
        }
    }

    private void rejectAndClose(FeedSession session, String reason) {
        log.debug("STOMP 오류, 세션 {} 종료: {}", session.id(), reason);
        session.offer(StompCodec.encode("ERROR", Map.of("message", reason), ""));
        if (session.close(FeedSession.PROTOCOL_ERROR)) {
            protocolErrors.increment();
        }
    }

    private void cleanUp(FeedSession session) {
        session.subscriptions().forEach((subscriptionId, key) ->
                subscriptions.remove(key, new FeedSubscriber(session, StompCodec.escape(subscriptionId))));
        sessions.remove(session);
    }

    private static long[] parseHeartbeat(String header) {
        if (header == null) {
            return new long[] {0, 0};
        }
        String[] parts = header.split(",");
        try {
            return new long[] {Long.parseLong(parts[0].trim()), Long.parseLong(parts[1].trim())};
        } catch (RuntimeException e) {
            throw new StompException("heart-beat 헤더 형식이 틀렸다: " + header);
        }
    }
}
