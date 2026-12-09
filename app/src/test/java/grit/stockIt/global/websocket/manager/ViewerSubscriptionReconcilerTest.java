package grit.stockIt.global.websocket.manager;

import grit.stockIt.contract.MarketFeedType;
import grit.stockIt.contract.MarketFeedViewers;
import grit.stockIt.global.websocket.client.KisWebSocketClient;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.data.redis.connection.ReactiveRedisConnectionFactory;
import org.springframework.data.redis.core.Cursor;
import org.springframework.data.redis.core.HashOperations;
import org.springframework.data.redis.core.ScanOptions;
import org.springframework.data.redis.core.StringRedisTemplate;

import java.util.HashMap;
import java.util.Iterator;
import java.util.Map;
import java.util.Set;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.clearInvocations;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@DisplayName("소켓 서버 구독자 수로 KIS 구독 맞추기")
class ViewerSubscriptionReconcilerTest {

    private static final String SAMSUNG = "005930";
    private static final String HYNIX = "000660";

    private final StringRedisTemplate redis = mock(StringRedisTemplate.class);
    @SuppressWarnings("unchecked")
    private final HashOperations<String, Object, Object> hashes = mock(HashOperations.class);
    private final WebSocketSubscriptionManager subscriptionManager = new WebSocketSubscriptionManager();
    private final KisWebSocketClient kis = mock(KisWebSocketClient.class);
    private final ViewerSubscriptionReconciler reconciler = new ViewerSubscriptionReconciler(
            redis, mock(ReactiveRedisConnectionFactory.class), subscriptionManager, kis);
    // 소켓 서버 ID -> 구독자가 있는 필드들
    private final Map<String, Set<String>> servers = new HashMap<>();

    @BeforeEach
    void setUp() {
        when(redis.opsForHash()).thenReturn(hashes);
        when(redis.scan(any(ScanOptions.class))).thenAnswer(invocation -> cursor(servers.keySet().iterator()));
        when(hashes.keys(anyString())).thenAnswer(invocation -> {
            String key = invocation.getArgument(0);
            return Set.copyOf(servers.getOrDefault(key.substring(MarketFeedViewers.KEY_PREFIX.length()), Set.of()));
        });
    }

    @Test
    @DisplayName("어느 소켓 서버든 구독자가 생기면 구독하고, 모두 사라지면 해제한다")
    void followsViewersAcrossServers() {
        servers.put("a", Set.of(trade(SAMSUNG)));
        servers.put("b", Set.of(trade(SAMSUNG), orderBook(HYNIX)));

        reconciler.reconcile();

        verify(kis, times(1)).subscribe(SAMSUNG);
        verify(kis, times(1)).subscribeOrderBook(HYNIX);

        servers.put("b", Set.of());
        reconciler.reconcile();

        verify(kis, never()).unsubscribe(SAMSUNG);
        verify(kis, times(1)).unsubscribeOrderBook(HYNIX);

        servers.remove("a");
        reconciler.reconcile();

        verify(kis, times(1)).unsubscribe(SAMSUNG);
    }

    @Test
    @DisplayName("이미 열린 주문 때문에 구독 중이면 다시 구독하지 않고, 구독자가 사라져도 해제하지 않는다")
    void openOrderKeepsSubscription() {
        subscriptionManager.addOpenOrder(SAMSUNG, 1L);
        servers.put("a", Set.of(trade(SAMSUNG)));

        reconciler.reconcile();
        servers.clear();
        reconciler.reconcile();

        verify(kis, never()).subscribe(SAMSUNG);
        verify(kis, never()).unsubscribe(SAMSUNG);
    }

    @Test
    @DisplayName("바뀐 것이 없으면 KIS 에 아무것도 보내지 않는다")
    void noChangeNoCall() {
        servers.put("a", Set.of(trade(SAMSUNG)));
        reconciler.reconcile();
        clearInvocations(kis);

        reconciler.reconcile();

        verify(kis, never()).subscribe(anyString());
        verify(kis, never()).unsubscribe(anyString());
    }

    private static String trade(String stockCode) {
        return MarketFeedType.TRADE.viewerField(stockCode);
    }

    private static String orderBook(String stockCode) {
        return MarketFeedType.ORDER_BOOK.viewerField(stockCode);
    }

    @SuppressWarnings("unchecked")
    private static Cursor<String> cursor(Iterator<String> serverIds) {
        Cursor<String> cursor = mock(Cursor.class);
        when(cursor.hasNext()).thenAnswer(invocation -> serverIds.hasNext());
        when(cursor.next()).thenAnswer(invocation -> MarketFeedViewers.key(serverIds.next()));
        org.mockito.Mockito.doAnswer(invocation -> {
            java.util.function.Consumer<String> action = invocation.getArgument(0);
            while (serverIds.hasNext()) {
                action.accept(MarketFeedViewers.key(serverIds.next()));
            }
            return null;
        }).when(cursor).forEachRemaining(any());
        return cursor;
    }
}
