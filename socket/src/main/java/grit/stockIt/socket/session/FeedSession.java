package grit.stockIt.socket.session;

import grit.stockIt.socket.config.ChannelCapturingWebSocketService;
import io.netty.channel.Channel;
import org.springframework.web.reactive.socket.CloseStatus;
import org.springframework.web.reactive.socket.WebSocketSession;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Sinks;
import reactor.util.concurrent.Queues;

import java.time.Duration;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

// 사용자 연결 하나. 보낼 프레임은 이 세션의 대기열에만 쌓이고, 소켓이 쓸 수 있을 때 Netty 가 꺼내 간다 — 막혀도 스레드는 기다리지 않는다.
public class FeedSession {

    public static final CloseStatus SLOW = new CloseStatus(4001, "slow consumer");
    public static final CloseStatus HEARTBEAT_TIMEOUT = new CloseStatus(4002, "heartbeat timeout");
    public static final CloseStatus PROTOCOL_ERROR = new CloseStatus(4003, "protocol error");

    private final WebSocketSession webSocket;
    private final Sinks.Many<String> outbound;
    // 구독 ID -> 구독 대상. 구독 ID 는 클라이언트가 매기고 세션 안에서만 유일하다.
    private final Map<String, FeedKey> subscriptions = new ConcurrentHashMap<>();

    private volatile boolean connected;
    private volatile long sendIntervalNanos;
    private volatile long receiveTimeoutNanos;
    private volatile long lastSentNanos = System.nanoTime();
    private volatile long lastReceivedNanos = System.nanoTime();
    private volatile boolean closing;

    public FeedSession(WebSocketSession webSocket, int queueCapacity) {
        this.webSocket = webSocket;
        this.outbound = Sinks.many().unicast().onBackpressureBuffer(Queues.<String>get(queueCapacity).get());
    }

    public String id() {
        return webSocket.getId();
    }

    public Flux<String> outbound() {
        return outbound.asFlux();
    }

    // 여러 팬아웃 스레드(종목마다 다름)와 하트비트가 한 세션에 넣는다. 대기열이 한 생산자용이라 넣는 순간만 줄 세운다.
    public synchronized Sinks.EmitResult offer(String frame) {
        Sinks.EmitResult result = outbound.tryEmitNext(frame);
        if (result.isSuccess()) {
            lastSentNanos = System.nanoTime();
        }
        return result;
    }

    // 처음 닫는 호출만 true. 닫는 동안에도 팬아웃·하트비트가 넘침을 다시 볼 수 있다.
    public synchronized boolean close(CloseStatus status) {
        if (closing) {
            return false;
        }
        closing = true;
        webSocket.close(status).subscribe();
        return true;
    }

    // 읽지 않는 사용자에게는 close 프레임도 써지지 않아 정중한 종료가 끝나지 않는다. 쓰지 못한 데이터를 버리고 연결을 바로 닫는다.
    public synchronized boolean abort(CloseStatus status) {
        if (closing) {
            return false;
        }
        closing = true;
        if (webSocket.getAttributes().get(ChannelCapturingWebSocketService.CHANNEL) instanceof Channel channel) {
            channel.close();
        } else {
            webSocket.close(status).subscribe();
        }
        return true;
    }

    public synchronized void completeOutbound() {
        outbound.tryEmitComplete();
    }

    public void markConnected(Duration sendInterval, Duration receiveTimeout) {
        this.sendIntervalNanos = sendInterval.toNanos();
        this.receiveTimeoutNanos = receiveTimeout.toNanos();
        this.connected = true;
    }

    public boolean isConnected() {
        return connected;
    }

    public void markReceived() {
        lastReceivedNanos = System.nanoTime();
    }

    public boolean heartbeatDue(long now) {
        return sendIntervalNanos > 0 && now - lastSentNanos >= sendIntervalNanos;
    }

    public boolean receiveTimedOut(long now) {
        return receiveTimeoutNanos > 0 && now - lastReceivedNanos > receiveTimeoutNanos;
    }

    public FeedKey putSubscription(String subscriptionId, FeedKey key) {
        return subscriptions.putIfAbsent(subscriptionId, key);
    }

    public FeedKey removeSubscription(String subscriptionId) {
        return subscriptions.remove(subscriptionId);
    }

    public Map<String, FeedKey> subscriptions() {
        return subscriptions;
    }
}
