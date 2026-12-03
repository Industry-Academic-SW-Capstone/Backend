package grit.stockIt.global.websocket.outbound;

import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.scheduling.concurrent.ThreadPoolTaskExecutor;

import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;

class BoundedOutboundExecutorTest {

    private final Counter dropped = Counter.builder("websocket.outbound.dropped").register(new SimpleMeterRegistry());
    private ThreadPoolTaskExecutor executor;

    @AfterEach
    void tearDown() {
        executor.shutdown();
    }

    @Test
    void 대기열이_차면_가장_오래된_메시지를_버리고_새_메시지를_넣는다() throws Exception {
        executor = BoundedOutboundExecutor.create(1, 2, dropped);
        executor.initialize();
        CountDownLatch release = new CountDownLatch(1);
        CountDownLatch blocked = new CountDownLatch(1);
        List<String> sent = new CopyOnWriteArrayList<>();
        executor.execute(() -> {
            blocked.countDown();
            await(release);
        });
        blocked.await(1, TimeUnit.SECONDS);

        for (String message : List.of("m1", "m2", "m3", "m4")) {
            executor.execute(() -> sent.add(message));
        }
        release.countDown();
        executor.getThreadPoolExecutor().shutdown();
        executor.getThreadPoolExecutor().awaitTermination(1, TimeUnit.SECONDS);

        assertThat(sent).containsExactly("m3", "m4");
        assertThat(dropped.count()).isEqualTo(2.0);
        assertThat(executor.getThreadPoolExecutor().getMaximumPoolSize()).isEqualTo(1);
    }

    private static void await(CountDownLatch latch) {
        try {
            latch.await(1, TimeUnit.SECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }
}
