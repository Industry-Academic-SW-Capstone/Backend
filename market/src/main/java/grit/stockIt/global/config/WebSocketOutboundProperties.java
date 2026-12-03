package grit.stockIt.global.config;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;
import org.springframework.util.unit.DataSize;

import java.time.Duration;

@ConfigurationProperties(prefix = "stockit.websocket.outbound")
public record WebSocketOutboundProperties(
        @DefaultValue("2s") Duration sendTimeLimit,
        @DefaultValue("64KB") DataSize sendBufferSizeLimit,
        @DefaultValue("1s") Duration blockingSendTimeout,
        @DefaultValue("100000") int queueCapacity
) {}
