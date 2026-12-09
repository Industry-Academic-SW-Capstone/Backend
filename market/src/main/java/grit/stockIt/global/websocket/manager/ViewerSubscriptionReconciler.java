package grit.stockIt.global.websocket.manager;

import grit.stockIt.contract.MarketFeedType;
import grit.stockIt.contract.MarketFeedViewers;
import grit.stockIt.global.websocket.client.KisWebSocketClient;
import jakarta.annotation.PostConstruct;
import jakarta.annotation.PreDestroy;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.redis.connection.ReactiveRedisConnectionFactory;
import org.springframework.data.redis.core.Cursor;
import org.springframework.data.redis.core.ScanOptions;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.listener.ChannelTopic;
import org.springframework.data.redis.listener.ReactiveRedisMessageListenerContainer;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import reactor.core.Disposable;
import reactor.util.retry.Retry;

import java.time.Duration;
import java.util.HashSet;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicBoolean;

// 소켓 서버들이 Redis 에 적은 "구독자가 있는 종목"을 모아 KIS 구독·해제를 맞춘다.
// 소켓 서버가 바뀜을 알리면 바로, 알림을 놓쳐도 10초마다 다시 맞춘다. 맞추는 일은 한 스레드에서 차례로 한다.
@Slf4j
@Component
public class ViewerSubscriptionReconciler {

    private final StringRedisTemplate redis;
    private final ReactiveRedisMessageListenerContainer listenerContainer;
    private final WebSocketSubscriptionManager subscriptionManager;
    private final KisWebSocketClient kisWebSocketClient;
    private final ExecutorService executor = Executors.newSingleThreadExecutor(runnable -> {
        Thread thread = new Thread(runnable, "viewer-reconciler");
        thread.setDaemon(true);
        return thread;
    });
    private final AtomicBoolean pending = new AtomicBoolean();
    private Disposable changes;

    public ViewerSubscriptionReconciler(StringRedisTemplate redis, ReactiveRedisConnectionFactory connectionFactory,
                                        WebSocketSubscriptionManager subscriptionManager,
                                        KisWebSocketClient kisWebSocketClient) {
        this.redis = redis;
        this.listenerContainer = new ReactiveRedisMessageListenerContainer(connectionFactory);
        this.subscriptionManager = subscriptionManager;
        this.kisWebSocketClient = kisWebSocketClient;
    }

    @PostConstruct
    public void listenForChanges() {
        changes = listenerContainer.receive(ChannelTopic.of(MarketFeedViewers.CHANGED_CHANNEL))
                .doOnNext(message -> requestReconcile())
                .retryWhen(Retry.backoff(Long.MAX_VALUE, Duration.ofSeconds(1)).maxBackoff(Duration.ofSeconds(10)))
                .subscribe();
    }

    // MarketFeedViewers.REFRESH_INTERVAL 과 같게 둔다.
    @Scheduled(fixedDelay = 10_000, initialDelay = 5_000)
    public void reconcilePeriodically() {
        requestReconcile();
    }

    // 알림이 몰려도 대기 중인 맞추기는 하나면 된다(맞출 때 Redis 를 새로 읽는다).
    public void requestReconcile() {
        if (pending.compareAndSet(false, true)) {
            executor.execute(() -> {
                pending.set(false);
                reconcile();
            });
        }
    }

    void reconcile() {
        Set<String> trade = new HashSet<>();
        Set<String> orderBook = new HashSet<>();
        try {
            readViewers(trade, orderBook);
        } catch (RuntimeException e) {
            log.warn("소켓 서버 구독자 수 읽기 실패, 다음에 다시 맞춘다: {}", e.toString());
            return;
        }
        synchronized (subscriptionManager) {
            applyTrade(trade);
            applyOrderBook(orderBook);
        }
    }

    private void readViewers(Set<String> trade, Set<String> orderBook) {
        ScanOptions options = ScanOptions.scanOptions().match(MarketFeedViewers.KEY_PATTERN).count(100).build();
        try (Cursor<String> keys = redis.scan(options)) {
            keys.forEachRemaining(key -> redis.<String, String>opsForHash().keys(key).forEach(field -> {
                if (MarketFeedType.TRADE.isViewerField(field)) {
                    trade.add(MarketFeedType.TRADE.stockCodeOfViewerField(field));
                } else if (MarketFeedType.ORDER_BOOK.isViewerField(field)) {
                    orderBook.add(MarketFeedType.ORDER_BOOK.stockCodeOfViewerField(field));
                }
            }));
        }
    }

    private void applyTrade(Set<String> wanted) {
        for (String stockCode : wanted) {
            boolean alreadyActive = subscriptionManager.hasActiveReason(stockCode);
            if (subscriptionManager.addTradeViewer(stockCode) && !alreadyActive) {
                log.info("종목 {} 실시간 구독 시작 (소켓 서버 구독자)", stockCode);
                kisWebSocketClient.subscribe(stockCode);
            }
        }
        for (String stockCode : subscriptionManager.getTradeViewerStocks()) {
            if (!wanted.contains(stockCode) && subscriptionManager.removeTradeViewer(stockCode)
                    && !subscriptionManager.hasActiveReason(stockCode)) {
                log.info("종목 {} 실시간 구독 해제 (구독자·열린 주문 없음)", stockCode);
                kisWebSocketClient.unsubscribe(stockCode);
            }
        }
    }

    private void applyOrderBook(Set<String> wanted) {
        for (String stockCode : wanted) {
            if (subscriptionManager.addOrderBookViewer(stockCode)) {
                log.info("종목 {} 호가 구독 시작", stockCode);
                kisWebSocketClient.subscribeOrderBook(stockCode);
            }
        }
        for (String stockCode : subscriptionManager.getOrderBookViewerStocks()) {
            if (!wanted.contains(stockCode) && subscriptionManager.removeOrderBookViewer(stockCode)) {
                log.info("종목 {} 호가 구독 해제 (구독자 없음)", stockCode);
                kisWebSocketClient.unsubscribeOrderBook(stockCode);
            }
        }
    }

    @PreDestroy
    public void stop() {
        if (changes != null) {
            changes.dispose();
        }
        listenerContainer.destroy();
        executor.shutdownNow();
    }
}
