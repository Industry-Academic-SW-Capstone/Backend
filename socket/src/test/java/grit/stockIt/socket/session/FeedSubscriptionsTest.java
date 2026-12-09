package grit.stockIt.socket.session;

import grit.stockIt.contract.MarketFeedType;
import grit.stockIt.socket.feed.ViewerCountReporter;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.web.reactive.socket.WebSocketSession;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;

@DisplayName("구독자 표")
class FeedSubscriptionsTest {

    private final ViewerCountReporter reporter = mock(ViewerCountReporter.class);
    private final FeedSubscriptions subscriptions = new FeedSubscriptions(reporter, new SimpleMeterRegistry());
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
        assertThat(subscriptions.subscribersOf(samsung)).containsExactly(second);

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

        assertThat(subscriptions.subscribersOf(samsung)).hasSize(1);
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
