package grit.stockIt.global.websocket.feed;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.PropertyNamingStrategies;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;
import grit.stockIt.contract.MarketFeedType;
import grit.stockIt.global.websocket.dto.StockPriceUpdateResponse;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.data.redis.core.ReactiveStringRedisTemplate;
import reactor.core.publisher.Mono;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@DisplayName("시세 publish")
class MarketFeedPublisherTest {

    private final ReactiveStringRedisTemplate redis = mock(ReactiveStringRedisTemplate.class);
    private final ObjectMapper objectMapper = new ObjectMapper()
            .setPropertyNamingStrategy(PropertyNamingStrategies.SNAKE_CASE)
            .registerModule(new JavaTimeModule());
    private final SimpleMeterRegistry meterRegistry = new SimpleMeterRegistry();
    private final MarketFeedPublisher publisher = new MarketFeedPublisher(redis, objectMapper, meterRegistry);

    @Test
    @DisplayName("종목 채널에 사용자에게 갈 JSON 그대로(SNAKE_CASE) 한 번 보낸다")
    void publishesUserFacingJsonToStockChannel() {
        when(redis.convertAndSend(anyString(), anyString())).thenReturn(Mono.just(2L));
        StockPriceUpdateResponse price = StockPriceUpdateResponse.from("005930", "", 70000, 500, "0.72", "2", 1000L);

        publisher.publish(MarketFeedType.TRADE, "005930", price);

        ArgumentCaptor<String> body = ArgumentCaptor.forClass(String.class);
        verify(redis).convertAndSend(org.mockito.ArgumentMatchers.eq("md:trade:005930"), body.capture());
        assertThat(body.getValue()).contains("\"stock_code\":\"005930\"", "\"current_price\":70000");
        assertThat(meterRegistry.counter("market.feed.published", "type", "TRADE").count()).isEqualTo(1);
    }

    @Test
    @DisplayName("Redis 가 실패해도 예외를 던지지 않고 실패만 센다(KIS 수신 스레드를 멈추지 않는다)")
    void countsFailureWithoutThrowing() {
        when(redis.convertAndSend(anyString(), anyString())).thenReturn(Mono.error(new IllegalStateException("down")));

        publisher.publish(MarketFeedType.ORDER_BOOK, "005930", java.util.Map.of("stock_code", "005930"));

        assertThat(meterRegistry.counter("market.feed.publish.failures").count()).isEqualTo(1);
    }
}
