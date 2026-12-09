package grit.stockIt.socket.session;

import grit.stockIt.socket.feed.ViewerCountReporter;
import io.micrometer.core.instrument.Gauge;
import io.micrometer.core.instrument.MeterRegistry;
import org.springframework.stereotype.Component;

import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

// 종목·종류별 구독자 표. 넣고 빼는 건 웹소켓 이벤트 루프, 읽는 건 팬아웃 스레드다.
@Component
public class FeedSubscriptions {

    private final Map<FeedKey, Set<FeedSubscriber>> subscribers = new ConcurrentHashMap<>();
    private final ViewerCountReporter viewerCountReporter;

    public FeedSubscriptions(ViewerCountReporter viewerCountReporter, MeterRegistry meterRegistry) {
        this.viewerCountReporter = viewerCountReporter;
        Gauge.builder("socket.subscriptions", subscribers, map -> map.values().stream().mapToInt(Set::size).sum())
                .register(meterRegistry);
    }

    // 이 서버에서 그 종목의 첫 구독자면 시세 서버가 KIS 구독을 걸 수 있게 알린다. compute 안에서 알려 0↔1 순서가 뒤바뀌지 않는다.
    public void add(FeedKey key, FeedSubscriber subscriber) {
        subscribers.compute(key, (k, current) -> {
            Set<FeedSubscriber> set = current != null ? current : ConcurrentHashMap.newKeySet();
            if (set.add(subscriber) && set.size() == 1) {
                viewerCountReporter.viewerAppeared(k);
            }
            return set;
        });
    }

    public void remove(FeedKey key, FeedSubscriber subscriber) {
        subscribers.computeIfPresent(key, (k, set) -> {
            if (set.remove(subscriber) && set.isEmpty()) {
                viewerCountReporter.viewerGone(k);
                return null;
            }
            return set;
        });
    }

    public Set<FeedSubscriber> subscribersOf(FeedKey key) {
        return subscribers.getOrDefault(key, Set.of());
    }

    public boolean hasSubscribers(FeedKey key) {
        return subscribers.containsKey(key);
    }

    public Set<FeedKey> keys() {
        return Set.copyOf(subscribers.keySet());
    }
}
