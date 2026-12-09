package grit.stockIt.socket.config;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

import java.time.Duration;
import java.util.List;

// fanoutThreads 0 은 코어 수. 세션 대기열이 차면 그 세션만 끊는다 — 작으면 잠깐 느린 사용자도 끊기고, 크면 오래된 시세가 쌓인다.
@ConfigurationProperties(prefix = "stockit.socket")
public record SocketProperties(
        @DefaultValue("/ws") String path,
        @DefaultValue("*") List<String> allowedOriginPatterns,
        @DefaultValue("6s") Duration heartbeat,
        @DefaultValue("1000") int sessionQueueCapacity,
        @DefaultValue("0") int fanoutThreads,
        @DefaultValue("100000") int fanoutQueueCapacity) {

    public int resolvedFanoutThreads() {
        return fanoutThreads > 0 ? fanoutThreads : Runtime.getRuntime().availableProcessors();
    }
}
