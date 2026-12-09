package grit.stockIt.socket.feed;

import grit.stockIt.contract.MarketFeedViewers;
import grit.stockIt.socket.session.FeedKey;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import jakarta.annotation.PreDestroy;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.redis.core.ReactiveStringRedisTemplate;
import org.springframework.stereotype.Component;
import reactor.core.publisher.Mono;

import java.time.Duration;
import java.util.HashMap;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

// 이 서버에 구독자가 있는 종목을 Redis 해시에 적는다. 시세 서버는 모든 소켓 서버의 해시를 모아 KIS 구독을 정한다.
// 서버가 죽으면 키 TTL 이 지나 그 몫이 사라진다. 그래서 주기적으로 다시 쓴다.
@Slf4j
@Component
public class ViewerCountReporter {

    private static final String PRESENT = "1";

    private final ReactiveStringRedisTemplate redis;
    private final String instanceId = UUID.randomUUID().toString();
    private final String key = MarketFeedViewers.key(instanceId);
    private final Counter failures;

    public ViewerCountReporter(ReactiveStringRedisTemplate redis, MeterRegistry meterRegistry) {
        this.redis = redis;
        this.failures = Counter.builder("socket.viewers.report.failures").register(meterRegistry);
    }

    public void viewerAppeared(FeedKey feed) {
        run(redis.opsForHash().put(key, field(feed), PRESENT)
                .then(redis.expire(key, MarketFeedViewers.KEY_TTL))
                .then(notifyChanged()));
    }

    public void viewerGone(FeedKey feed) {
        run(redis.opsForHash().remove(key, field(feed)).then(notifyChanged()));
    }

    // 지금 구독자가 있는 종목으로 해시를 맞추고 TTL 을 늘린다. 지운 필드가 남아 있으면(알림 실패 등) 여기서 정리된다.
    public void refresh(Set<FeedKey> current) {
        Map<String, String> fields = new HashMap<>();
        current.forEach(feed -> fields.put(field(feed), PRESENT));
        Mono<Void> write = fields.isEmpty() ? Mono.empty() : redis.opsForHash().putAll(key, fields).then();
        Mono<Void> removeStale = redis.<String, String>opsForHash().keys(key)
                .filter(field -> !fields.containsKey(field))
                .collectList()
                .flatMap(stale -> stale.isEmpty() ? Mono.empty() : redis.opsForHash().remove(key, stale.toArray()).then());
        run(write.then(removeStale).then(redis.expire(key, MarketFeedViewers.KEY_TTL)).then());
    }

    @PreDestroy
    public void unregister() {
        redis.delete(key).then(notifyChanged()).block(Duration.ofSeconds(2));
    }

    private Mono<Void> notifyChanged() {
        return redis.convertAndSend(MarketFeedViewers.CHANGED_CHANNEL, instanceId).then();
    }

    private void run(Mono<?> operation) {
        operation.subscribe(ignored -> { }, error -> {
            failures.increment();
            log.warn("구독자 수 보고 실패: {}", error.toString());
        });
    }

    private static String field(FeedKey feed) {
        return feed.type().viewerField(feed.stockCode());
    }
}
