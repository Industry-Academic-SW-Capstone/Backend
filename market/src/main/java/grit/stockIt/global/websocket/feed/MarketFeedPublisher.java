package grit.stockIt.global.websocket.feed;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import grit.stockIt.contract.MarketFeedType;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.redis.core.ReactiveStringRedisTemplate;
import org.springframework.stereotype.Component;

import java.util.EnumMap;
import java.util.Map;

// 시세를 사용자에게 직접 보내지 않고 종목 채널에 한 번만 publish 한다. 구독자 수만큼 나눠 보내는 일은 소켓 서버가 한다.
// KIS 수신 스레드가 부르므로 Redis 응답을 기다리지 않는다.
@Slf4j
@Component
public class MarketFeedPublisher {

    private final ReactiveStringRedisTemplate redis;
    private final ObjectMapper objectMapper;
    private final Map<MarketFeedType, Counter> published = new EnumMap<>(MarketFeedType.class);
    private final Counter failures;

    public MarketFeedPublisher(ReactiveStringRedisTemplate redis, ObjectMapper objectMapper, MeterRegistry meterRegistry) {
        this.redis = redis;
        this.objectMapper = objectMapper;
        for (MarketFeedType type : MarketFeedType.values()) {
            published.put(type, Counter.builder("market.feed.published").tag("type", type.name()).register(meterRegistry));
        }
        this.failures = Counter.builder("market.feed.publish.failures").register(meterRegistry);
    }

    // 본문은 사용자에게 가는 JSON 그대로다(웹 응답과 같은 SNAKE_CASE 매퍼). 소켓 서버는 읽지 않고 그대로 쓴다.
    public void publish(MarketFeedType type, String stockCode, Object payload) {
        String body;
        try {
            body = objectMapper.writeValueAsString(payload);
        } catch (JsonProcessingException e) {
            failures.increment();
            log.error("시세 직렬화 실패: {} {}", type, stockCode, e);
            return;
        }
        redis.convertAndSend(type.channel(stockCode), body).subscribe(
                receivers -> published.get(type).increment(),
                error -> {
                    failures.increment();
                    log.warn("시세 publish 실패: {} {} ({})", type, stockCode, error.toString());
                });
    }
}
