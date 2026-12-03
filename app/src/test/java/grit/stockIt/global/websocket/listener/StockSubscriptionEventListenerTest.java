package grit.stockIt.global.websocket.listener;

import grit.stockIt.global.websocket.client.KisWebSocketClient;
import grit.stockIt.global.websocket.manager.WebSocketSubscriptionManager;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.messaging.Message;
import org.springframework.messaging.simp.stomp.StompCommand;
import org.springframework.messaging.simp.stomp.StompHeaderAccessor;
import org.springframework.messaging.support.MessageBuilder;
import org.springframework.web.socket.CloseStatus;
import org.springframework.web.socket.messaging.SessionDisconnectEvent;
import org.springframework.web.socket.messaging.SessionSubscribeEvent;
import org.springframework.web.socket.messaging.SessionUnsubscribeEvent;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.spy;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;

@DisplayName("STOMP 구독 → KIS 구독 — 마지막 구독자가 나갈 때만 KIS 구독을 닫는다")
class StockSubscriptionEventListenerTest {

    private static final String STOCK = "005930";
    private static final String OTHER = "000660";
    private static final String ORDER_BOOK = "/topic/stock/" + STOCK + "/orderbook";
    private static final String PRICE = "/topic/stock/" + STOCK;

    private final WebSocketSubscriptionManager subscriptionManager = new WebSocketSubscriptionManager();
    private final KisWebSocketClient kis = mock(KisWebSocketClient.class);
    private final StockSubscriptionEventListener listener = new StockSubscriptionEventListener(kis, subscriptionManager);

    @Test
    @DisplayName("호가: 여러 명이 구독해도 KIS 구독은 한 번만 연다")
    void orderBook_manyViewers_subscribeOnce() {
        subscribe("s1", "sub-0", ORDER_BOOK);
        subscribe("s2", "sub-0", ORDER_BOOK);
        subscribe("s3", "sub-0", ORDER_BOOK);

        verify(kis, times(1)).subscribeOrderBook(STOCK);
        assertThat(subscriptionManager.getOrderBookViewerCount(STOCK)).isEqualTo(3);
    }

    @Test
    @DisplayName("호가: 한 명이 구독을 끊어도 남은 사람이 있으면 KIS 호가를 닫지 않는다")
    void orderBook_oneUnsubscribes_keepsOthers() {
        subscribe("s1", "sub-0", ORDER_BOOK);
        subscribe("s2", "sub-0", ORDER_BOOK);

        unsubscribe("s1", "sub-0");

        verify(kis, never()).unsubscribeOrderBook(anyString());
        assertThat(subscriptionManager.getOrderBookViewerCount(STOCK)).isEqualTo(1);
    }

    @Test
    @DisplayName("호가: 한 명의 연결이 끊겨도 남은 사람이 있으면 KIS 호가를 닫지 않는다")
    void orderBook_oneDisconnects_keepsOthers() {
        subscribe("s1", "sub-0", ORDER_BOOK);
        subscribe("s2", "sub-0", ORDER_BOOK);

        disconnect("s1");

        verify(kis, never()).unsubscribeOrderBook(anyString());
    }

    @Test
    @DisplayName("호가: 마지막 사람이 나가면 KIS 호가를 닫고, 다시 들어오면 다시 연다")
    void orderBook_lastLeaves_unsubscribes_thenResubscribes() {
        subscribe("s1", "sub-0", ORDER_BOOK);
        subscribe("s2", "sub-0", ORDER_BOOK);

        unsubscribe("s1", "sub-0");
        disconnect("s2");

        verify(kis, times(1)).unsubscribeOrderBook(STOCK);
        assertThat(subscriptionManager.getOrderBookViewerCount(STOCK)).isZero();

        subscribe("s3", "sub-0", ORDER_BOOK);

        verify(kis, times(2)).subscribeOrderBook(STOCK);
    }

    @Test
    @DisplayName("구독 해제 뒤 같은 세션이 연결을 끊어도 두 번 빼지 않는다")
    void orderBook_unsubscribeThenDisconnect_countsOnce() {
        subscribe("s1", "sub-0", ORDER_BOOK);
        subscribe("s2", "sub-0", ORDER_BOOK);

        unsubscribe("s1", "sub-0");
        disconnect("s1");

        verify(kis, never()).unsubscribeOrderBook(anyString());
        assertThat(subscriptionManager.getOrderBookViewerCount(STOCK)).isEqualTo(1);
    }

    @Test
    @DisplayName("세션마다 sub-0 이 겹쳐도 다른 세션의 구독으로 착각하지 않는다")
    void sameSubscriptionIdAcrossSessions_resolvesPerSession() {
        subscribe("s1", "sub-0", "/topic/stock/" + STOCK);
        subscribe("s2", "sub-0", "/topic/stock/" + OTHER);

        unsubscribe("s1", "sub-0");

        verify(kis).unsubscribe(STOCK);
        verify(kis, never()).unsubscribe(OTHER);
        assertThat(subscriptionManager.getSubscriberCount(OTHER)).isEqualTo(1);
    }

    @Test
    @DisplayName("체결가: 한 명이 나가도 남은 사람이 있으면 KIS 구독을 닫지 않는다")
    void price_oneLeaves_keepsOthers() {
        subscribe("s1", "sub-0", PRICE);
        subscribe("s2", "sub-0", PRICE);

        unsubscribe("s1", "sub-0");

        verify(kis, times(1)).subscribe(STOCK);
        verify(kis, never()).unsubscribe(anyString());
    }

    @Test
    @DisplayName("호가: 마지막 사람이 수를 0 으로 줄이고 KIS 해제를 보내기 전에 새 사람이 들어와도 KIS 호가는 열린 채로 끝난다")
    void orderBook_joinWhileLastLeaves_endsSubscribed() throws InterruptedException {
        WebSocketSubscriptionManager manager = spy(new WebSocketSubscriptionManager());
        StockSubscriptionEventListener raceListener = new StockSubscriptionEventListener(kis, manager);
        subscribe(raceListener, "s1", "sub-0", ORDER_BOOK);

        List<String> kisCalls = Collections.synchronizedList(new ArrayList<>());
        CountDownLatch countedDown = new CountDownLatch(1);
        CountDownLatch joined = new CountDownLatch(1);
        // 수를 0 으로 줄인 직후, KIS 해제를 부르기 전에 멈춰 새 구독이 끼어들 틈을 연다.
        doAnswer(invocation -> {
            Object count = invocation.callRealMethod();
            countedDown.countDown();
            joined.await(500, TimeUnit.MILLISECONDS);
            return count;
        }).when(manager).decrementOrderBookViewers(STOCK);
        doAnswer(invocation -> {
            kisCalls.add("sub");
            joined.countDown();
            return null;
        }).when(kis).subscribeOrderBook(STOCK);
        doAnswer(invocation -> kisCalls.add("unsub")).when(kis).unsubscribeOrderBook(STOCK);

        Thread leaver = new Thread(() -> disconnect(raceListener, "s1"));
        leaver.start();
        assertThat(countedDown.await(5, TimeUnit.SECONDS)).isTrue();
        subscribe(raceListener, "s2", "sub-0", ORDER_BOOK);
        leaver.join(5_000);

        assertThat(manager.getOrderBookViewerCount(STOCK)).isEqualTo(1);
        assertThat(kisCalls).containsExactly("unsub", "sub");
    }

    private void subscribe(String sessionId, String subscriptionId, String destination) {
        subscribe(listener, sessionId, subscriptionId, destination);
    }

    private void subscribe(StockSubscriptionEventListener target, String sessionId, String subscriptionId,
                           String destination) {
        StompHeaderAccessor accessor = StompHeaderAccessor.create(StompCommand.SUBSCRIBE);
        accessor.setSessionId(sessionId);
        accessor.setSubscriptionId(subscriptionId);
        accessor.setDestination(destination);
        target.handleSubscribe(new SessionSubscribeEvent(this, message(accessor)));
    }

    private void unsubscribe(String sessionId, String subscriptionId) {
        StompHeaderAccessor accessor = StompHeaderAccessor.create(StompCommand.UNSUBSCRIBE);
        accessor.setSessionId(sessionId);
        accessor.setSubscriptionId(subscriptionId);
        listener.handleUnsubscribe(new SessionUnsubscribeEvent(this, message(accessor)));
    }

    private void disconnect(String sessionId) {
        disconnect(listener, sessionId);
    }

    private void disconnect(StockSubscriptionEventListener target, String sessionId) {
        StompHeaderAccessor accessor = StompHeaderAccessor.create(StompCommand.DISCONNECT);
        accessor.setSessionId(sessionId);
        target.handleDisconnect(new SessionDisconnectEvent(this, message(accessor), sessionId, CloseStatus.NORMAL));
    }

    private static Message<byte[]> message(StompHeaderAccessor accessor) {
        return MessageBuilder.createMessage(new byte[0], accessor.getMessageHeaders());
    }
}
