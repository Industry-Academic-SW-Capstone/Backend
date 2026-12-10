package grit.stockIt.socket.session;

import grit.stockIt.socket.config.SocketProperties;
import grit.stockIt.socket.feed.ViewerCountReporter;
import io.micrometer.core.instrument.Gauge;
import io.micrometer.core.instrument.MeterRegistry;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

// 종목·종류별 구독자 표. 넣고 빼는 건 웹소켓 이벤트 루프, 읽는 건 팬아웃 스레드다.
// 구독자를 세션으로 묶음(shard)에 나눠 둔다 — 한 종목 구독자가 많아도 팬아웃 스레드 여럿이 나눠 보내고, 한 세션은 늘 같은 묶음이라 받는 순서가 지켜진다.
@Component
public class FeedSubscriptions {

    private final Map<FeedKey, List<Set<FeedSubscriber>>> subscribers = new ConcurrentHashMap<>();
    private final ViewerCountReporter viewerCountReporter;
    private final int shardCount;

    public FeedSubscriptions(ViewerCountReporter viewerCountReporter, SocketProperties properties, MeterRegistry meterRegistry) {
        this.viewerCountReporter = viewerCountReporter;
        this.shardCount = properties.resolvedFanoutThreads();
        Gauge.builder("socket.subscriptions", subscribers, map -> map.values().stream().mapToInt(FeedSubscriptions::size).sum())
                .register(meterRegistry);
    }

    // 이 서버에서 그 종목의 첫 구독자면 시세 서버가 KIS 구독을 걸 수 있게 알린다. compute 안에서 알려 0↔1 순서가 뒤바뀌지 않는다.
    public void add(FeedKey key, FeedSubscriber subscriber) {
        subscribers.compute(key, (k, current) -> {
            List<Set<FeedSubscriber>> shards = current != null ? current : newShards();
            if (shards.get(shardOf(subscriber.session())).add(subscriber) && size(shards) == 1) {
                viewerCountReporter.viewerAppeared(k);
            }
            return shards;
        });
    }

    public void remove(FeedKey key, FeedSubscriber subscriber) {
        subscribers.computeIfPresent(key, (k, shards) -> {
            if (shards.get(shardOf(subscriber.session())).remove(subscriber) && size(shards) == 0) {
                viewerCountReporter.viewerGone(k);
                return null;
            }
            return shards;
        });
    }

    public int shardCount() {
        return shardCount;
    }

    public int shardOf(FeedSession session) {
        return Math.floorMod(session.id().hashCode(), shardCount);
    }

    public Set<FeedSubscriber> subscribersOf(FeedKey key, int shard) {
        List<Set<FeedSubscriber>> shards = subscribers.get(key);
        return shards != null ? shards.get(shard) : Set.of();
    }

    public boolean hasSubscribers(FeedKey key) {
        return subscribers.containsKey(key);
    }

    public Set<FeedKey> keys() {
        return Set.copyOf(subscribers.keySet());
    }

    private List<Set<FeedSubscriber>> newShards() {
        List<Set<FeedSubscriber>> shards = new ArrayList<>(shardCount);
        for (int i = 0; i < shardCount; i++) {
            shards.add(ConcurrentHashMap.newKeySet());
        }
        return shards;
    }

    private static int size(List<Set<FeedSubscriber>> shards) {
        return shards.stream().mapToInt(Set::size).sum();
    }
}
