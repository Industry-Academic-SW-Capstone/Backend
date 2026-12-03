package grit.stockIt.global.websocket.outbound;

import io.micrometer.core.instrument.Counter;
import org.springframework.scheduling.concurrent.ThreadPoolTaskExecutor;

import java.util.concurrent.ThreadPoolExecutor;

public final class BoundedOutboundExecutor {

    private BoundedOutboundExecutor() {
    }

    // 대기열이 차면 가장 오래된 시세부터 버린다. 거절하면 메시지를 만든 KIS 수신 스레드로 예외가 돌아간다
    public static ThreadPoolTaskExecutor create(int threads, int queueCapacity, Counter dropped) {
        ThreadPoolExecutor.DiscardOldestPolicy discardOldest = new ThreadPoolExecutor.DiscardOldestPolicy();
        ThreadPoolTaskExecutor executor = new ThreadPoolTaskExecutor();
        executor.setCorePoolSize(threads);
        executor.setMaxPoolSize(threads);
        executor.setQueueCapacity(queueCapacity);
        executor.setRejectedExecutionHandler((task, pool) -> {
            dropped.increment();
            discardOldest.rejectedExecution(task, pool);
        });
        return executor;
    }
}
