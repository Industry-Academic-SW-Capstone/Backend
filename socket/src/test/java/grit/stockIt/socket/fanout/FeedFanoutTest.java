package grit.stockIt.socket.fanout;

import grit.stockIt.contract.MarketFeedType;
import grit.stockIt.socket.config.SocketProperties;
import grit.stockIt.socket.feed.ViewerCountReporter;
import grit.stockIt.socket.session.FeedKey;
import grit.stockIt.socket.session.FeedSession;
import grit.stockIt.socket.session.FeedSubscriber;
import grit.stockIt.socket.session.FeedSubscriptions;
import grit.stockIt.socket.stomp.StompCodec;
import grit.stockIt.socket.stomp.StompFrame;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.web.reactive.socket.WebSocketSession;
import reactor.core.publisher.Mono;
import reactor.test.StepVerifier;

import java.time.Duration;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.timeout;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@DisplayName("팬아웃")
class FeedFanoutTest {

    private final SimpleMeterRegistry meterRegistry = new SimpleMeterRegistry();
    private final SocketProperties properties = new SocketProperties("/ws", List.of("*"), Duration.ofSeconds(6), 4, 2, 1000);
    private final FeedSubscriptions subscriptions = new FeedSubscriptions(mock(ViewerCountReporter.class), properties, meterRegistry);
    private final FeedFanout fanout = new FeedFanout(subscriptions, properties, meterRegistry);
    private final FeedKey samsung = new FeedKey(MarketFeedType.TRADE, "005930");

    @AfterEach
    void tearDown() {
        fanout.shutdown();
    }

    @Test
    @DisplayName("구독자마다 자기 구독 ID 를 단 MESSAGE 를 순서대로 받는다")
    void deliversInOrderWithOwnSubscriptionId() {
        FeedSession first = session("a");
        FeedSession second = session("b");
        subscriptions.add(samsung, new FeedSubscriber(first, "sub-0"));
        subscriptions.add(samsung, new FeedSubscriber(second, "sub-7"));

        fanout.dispatch(samsung, "{\"n\":1}");
        fanout.dispatch(samsung, "{\"n\":2}");

        StepVerifier.create(first.outbound().map(text -> StompCodec.decode(text).get(0)).take(2))
                .assertNext(frame -> assertFrame(frame, "sub-0", "{\"n\":1}"))
                .assertNext(frame -> assertFrame(frame, "sub-0", "{\"n\":2}"))
                .verifyComplete();
        StepVerifier.create(second.outbound().map(text -> StompCodec.decode(text).get(0)).take(1))
                .assertNext(frame -> assertFrame(frame, "sub-7", "{\"n\":1}"))
                .verifyComplete();
    }

    @Test
    @DisplayName("대기열이 찬 세션만 끊고, 다른 세션은 계속 받는다")
    void closesOnlySlowSession() {
        WebSocketSession slowSocket = webSocket("slow");
        FeedSession slow = new FeedSession(slowSocket, 4);
        FeedSession normal = session("normal");
        subscriptions.add(samsung, new FeedSubscriber(slow, "sub-0"));
        subscriptions.add(samsung, new FeedSubscriber(normal, "sub-0"));
        // 읽지 않는 세션: 대기열(4)을 넘기면 끊긴다. 정상 세션은 읽어 가므로 끊기지 않는다.
        StepVerifier.create(normal.outbound().take(10))
                .then(() -> {
                    for (int i = 0; i < 10; i++) {
                        fanout.dispatch(samsung, "{\"n\":" + i + "}");
                    }
                })
                .expectNextCount(10)
                .verifyComplete();

        verify(slowSocket, timeout(1000)).close(FeedSession.SLOW);
        assertThat(meterRegistry.counter("socket.session.closed", "reason", "slow").count()).isEqualTo(1);
    }

    @Test
    @DisplayName("구독자가 없는 종목은 아무에게도 보내지 않는다")
    void noSubscribers() {
        WebSocketSession socket = webSocket("x");
        FeedSession other = new FeedSession(socket, 4);
        subscriptions.add(new FeedKey(MarketFeedType.ORDER_BOOK, "005930"), new FeedSubscriber(other, "sub-0"));

        fanout.dispatch(samsung, "{}");

        verify(socket, never()).close(any());
    }

    private static void assertFrame(StompFrame frame, String subscriptionId, String body) {
        assertThat(frame.command()).isEqualTo("MESSAGE");
        assertThat(frame.header("subscription")).isEqualTo(subscriptionId);
        assertThat(frame.body()).isEqualTo(body);
    }

    private static FeedSession session(String id) {
        return new FeedSession(webSocket(id), 1024);
    }

    private static WebSocketSession webSocket(String id) {
        WebSocketSession webSocket = mock(WebSocketSession.class);
        when(webSocket.getId()).thenReturn(id);
        when(webSocket.close(any())).thenReturn(Mono.empty());
        return webSocket;
    }
}
