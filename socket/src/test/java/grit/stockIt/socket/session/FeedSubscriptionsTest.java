package grit.stockIt.socket.session;

import grit.stockIt.contract.MarketFeedType;
import grit.stockIt.socket.config.SocketProperties;
import grit.stockIt.socket.feed.ViewerCountReporter;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.web.reactive.socket.WebSocketSession;

import java.time.Duration;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;
import java.util.stream.IntStream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;

@DisplayName("구독자 표")
class FeedSubscriptionsTest {

    private final ViewerCountReporter reporter = mock(ViewerCountReporter.class);
    private final FeedSubscriptions subscriptions = new FeedSubscriptions(reporter,
            new SocketProperties("/ws", List.of("*"), Duration.ofSeconds(6), 4, 4, 1000), new SimpleMeterRegistry());
    private final FeedKey samsung = new FeedKey(MarketFeedType.TRADE, "005930");

    @Test
    @DisplayName("첫 구독자가 생길 때와 마지막 구독자가 나갈 때만 알린다")
    void reportsOnlyFirstAndLast() {
        FeedSubscriber first = subscriber("a");
        FeedSubscriber second = subscriber("b");

        subscriptions.add(samsung, first);
        subscriptions.add(samsung, second);
        subscriptions.remove(samsung, first);

        verify(reporter, times(1)).viewerAppeared(samsung);
        verify(reporter, times(0)).viewerGone(samsung);
        assertThat(all(samsung)).containsExactly(second);

        subscriptions.remove(samsung, second);

        verify(reporter, times(1)).viewerGone(samsung);
        assertThat(subscriptions.hasSubscribers(samsung)).isFalse();
    }

    @Test
    @DisplayName("같은 세션·같은 구독 ID 를 두 번 넣어도 한 명이다")
    void sameSubscriberOnce() {
        FeedSession session = session("a");

        subscriptions.add(samsung, new FeedSubscriber(session, "sub-0"));
        subscriptions.add(samsung, new FeedSubscriber(session, "sub-0"));

        assertThat(all(samsung)).hasSize(1);
    }

    @Test
    @DisplayName("한 종목 구독자를 세션에 따라 여러 묶음에 나누고, 한 세션은 늘 같은 묶음이다")
    void spreadsSubscribersOfOneStockAcrossShards() {
        for (int i = 0; i < 100; i++) {
            subscriptions.add(samsung, subscriber("s" + i));
        }
        FeedSession same = session("s7");
        subscriptions.add(new FeedKey(MarketFeedType.ORDER_BOOK, "005930"), new FeedSubscriber(same, "sub-1"));

        long usedShards = IntStream.range(0, subscriptions.shardCount())
                .filter(shard -> !subscriptions.subscribersOf(samsung, shard).isEmpty())
                .count();
        assertThat(usedShards).isGreaterThan(1);
        assertThat(all(samsung)).hasSize(100);
        int shard = subscriptions.shardOf(same);
        assertThat(subscriptions.subscribersOf(samsung, shard)).anyMatch(s -> s.session().id().equals("s7"));
    }

    private Set<FeedSubscriber> all(FeedKey key) {
        return IntStream.range(0, subscriptions.shardCount())
                .boxed()
                .flatMap(shard -> subscriptions.subscribersOf(key, shard).stream())
                .collect(Collectors.toSet());
    }

    private FeedSubscriber subscriber(String sessionId) {
        return new FeedSubscriber(session(sessionId), "sub-0");
    }

    static FeedSession session(String id) {
        WebSocketSession webSocket = mock(WebSocketSession.class);
        org.mockito.Mockito.when(webSocket.getId()).thenReturn(id);
        return new FeedSession(webSocket, 4);
    }
}
