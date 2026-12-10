package grit.stockIt.socket.fanout;

import grit.stockIt.socket.config.SocketProperties;
import grit.stockIt.socket.session.FeedKey;
import grit.stockIt.socket.session.FeedSession;
import grit.stockIt.socket.session.FeedSubscriber;
import grit.stockIt.socket.session.FeedSubscriptions;
import grit.stockIt.socket.stomp.MessageFrames;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.Gauge;
import io.micrometer.core.instrument.MeterRegistry;
import jakarta.annotation.PreDestroy;
import org.springframework.stereotype.Component;
import reactor.core.publisher.Sinks;

import java.util.Set;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;

// Redis 를 읽는 스레드는 넘기기만 하고, 구독자에게 나눠 주는 일은 여기서 한다(읽는 스레드에 일이 몰리면 읽기가 느려진다).
// 스레드 하나짜리 실행기를 묶음 수만큼 둔다. 한 종목의 구독자도 묶음별로 나눠 여러 스레드가 함께 보내고, 한 세션은 늘 같은 스레드가 차례로 보내 순서가 지켜진다.
@Component
public class FeedFanout {

    private final FeedSubscriptions subscriptions;
    private final ThreadPoolExecutor[] executors;
    private final AtomicLong messageSequence = new AtomicLong();
    private final Counter dropped;
    private final Counter slowClosed;

    public FeedFanout(FeedSubscriptions subscriptions, SocketProperties properties, MeterRegistry meterRegistry) {
        this.subscriptions = subscriptions;
        this.dropped = Counter.builder("socket.fanout.dropped").register(meterRegistry);
        this.slowClosed = Counter.builder("socket.session.closed").tag("reason", "slow").register(meterRegistry);
        int threads = subscriptions.shardCount();
        int perExecutorCapacity = Math.max(1, properties.fanoutQueueCapacity() / threads);
        this.executors = new ThreadPoolExecutor[threads];
        for (int i = 0; i < threads; i++) {
            executors[i] = newExecutor(i, perExecutorCapacity);
            Gauge.builder("socket.fanout.queue", executors[i], executor -> executor.getQueue().size())
                    .tag("index", String.valueOf(i))
                    .register(meterRegistry);
        }
    }

    // MESSAGE 프레임 본문은 시세마다 한 번 만들고, 구독자가 있는 묶음마다 그 묶음의 스레드에 넘긴다.
    public void dispatch(FeedKey key, String jsonBody) {
        String messageId = key.stockCode() + "-" + messageSequence.incrementAndGet();
        String shared = MessageFrames.sharedPart(key.destination(), messageId, jsonBody);
        for (int shard = 0; shard < executors.length; shard++) {
            Set<FeedSubscriber> subscribers = subscriptions.subscribersOf(key, shard);
            if (!subscribers.isEmpty()) {
                executors[shard].execute(() -> deliver(subscribers, shared));
            }
        }
    }

    private void deliver(Set<FeedSubscriber> subscribers, String shared) {
        for (FeedSubscriber subscriber : subscribers) {
            FeedSession session = subscriber.session();
            Sinks.EmitResult result = session.offer(MessageFrames.forSubscription(subscriber.escapedSubscriptionId(), shared));
            // 아직 아무도 꺼내 가지 않는 세션은 대기열이 차면 FAIL_ZERO_SUBSCRIBER 가 난다. 둘 다 대기열이 찬 것이다.
            if (result == Sinks.EmitResult.FAIL_OVERFLOW || result == Sinks.EmitResult.FAIL_ZERO_SUBSCRIBER) {
                if (session.abort(FeedSession.SLOW)) {
                    slowClosed.increment();
                }
            }
        }
    }

    // 넘치면 가장 오래된 시세를 버린다. 새 시세를 거절하면 Redis 를 읽는 스레드로 예외가 돌아간다.
    private ThreadPoolExecutor newExecutor(int index, int capacity) {
        ThreadPoolExecutor executor = new ThreadPoolExecutor(1, 1, 0, TimeUnit.MILLISECONDS,
                new LinkedBlockingQueue<>(capacity),
                runnable -> {
                    Thread thread = new Thread(runnable, "feed-fanout-" + index);
                    thread.setDaemon(true);
                    return thread;
                });
        ThreadPoolExecutor.DiscardOldestPolicy discardOldest = new ThreadPoolExecutor.DiscardOldestPolicy();
        executor.setRejectedExecutionHandler((task, pool) -> {
            dropped.increment();
            discardOldest.rejectedExecution(task, pool);
        });
        return executor;
    }

    @PreDestroy
    public void shutdown() {
        for (ThreadPoolExecutor executor : executors) {
            executor.shutdownNow();
        }
    }
}
