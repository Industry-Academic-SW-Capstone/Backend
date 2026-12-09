package grit.stockIt.socket.feed;

import grit.stockIt.contract.MarketFeedType;
import grit.stockIt.socket.fanout.FeedFanout;
import grit.stockIt.socket.session.FeedKey;
import grit.stockIt.socket.session.FeedSubscriptions;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import jakarta.annotation.PostConstruct;
import jakarta.annotation.PreDestroy;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.redis.connection.ReactiveRedisConnectionFactory;
import org.springframework.data.redis.listener.PatternTopic;
import org.springframework.data.redis.listener.ReactiveRedisMessageListenerContainer;
import org.springframework.stereotype.Component;
import reactor.core.Disposable;
import reactor.core.Disposables;
import reactor.util.retry.Retry;

import java.time.Duration;
import java.util.EnumMap;
import java.util.Map;

// 시세 채널을 종류별 패턴 하나로 받는다. 종목은 KIS 연결당 수십 개라 다 받아도 적고, 종목마다 구독·해제를 맞출 일이 없다.
// 받은 메시지는 Lettuce 이벤트 루프에서 오므로 팬아웃으로 넘기기만 한다.
@Slf4j
@Component
public class MarketFeedListener {

    private final ReactiveRedisMessageListenerContainer container;
    private final FeedSubscriptions subscriptions;
    private final FeedFanout fanout;
    private final Map<MarketFeedType, Counter> received = new EnumMap<>(MarketFeedType.class);
    private final Counter resubscribed;
    private final Disposable.Composite listening = Disposables.composite();

    public MarketFeedListener(ReactiveRedisConnectionFactory connectionFactory, FeedSubscriptions subscriptions,
                              FeedFanout fanout, MeterRegistry meterRegistry) {
        this.container = new ReactiveRedisMessageListenerContainer(connectionFactory);
        this.subscriptions = subscriptions;
        this.fanout = fanout;
        for (MarketFeedType type : MarketFeedType.values()) {
            received.put(type, Counter.builder("socket.feed.received").tag("type", type.name()).register(meterRegistry));
        }
        this.resubscribed = Counter.builder("socket.feed.resubscribed").register(meterRegistry);
    }

    @PostConstruct
    public void start() {
        for (MarketFeedType type : MarketFeedType.values()) {
            listening.add(container.receive(PatternTopic.of(type.channelPattern()))
                    .doOnNext(message -> onMessage(type, message.getChannel(), message.getMessage()))
                    // 연결이 끊기면 다시 구독한다. 그사이 시세는 버린다(지난 시세는 쓸모가 없다).
                    .retryWhen(Retry.backoff(Long.MAX_VALUE, Duration.ofSeconds(1))
                            .maxBackoff(Duration.ofSeconds(10))
                            .doBeforeRetry(signal -> {
                                resubscribed.increment();
                                log.warn("시세 채널 다시 구독: {} ({})", type, signal.failure().toString());
                            }))
                    .subscribe());
        }
    }

    private void onMessage(MarketFeedType type, String channel, String jsonBody) {
        received.get(type).increment();
        FeedKey key = new FeedKey(type, type.stockCodeOfChannel(channel));
        if (subscriptions.hasSubscribers(key)) {
            fanout.dispatch(key, jsonBody);
        }
    }

    @PreDestroy
    public void stop() {
        listening.dispose();
        container.destroy();
    }
}
