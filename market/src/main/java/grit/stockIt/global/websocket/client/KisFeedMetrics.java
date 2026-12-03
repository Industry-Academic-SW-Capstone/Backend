package grit.stockIt.global.websocket.client;

import io.micrometer.core.instrument.DistributionSummary;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.Timer;
import org.springframework.stereotype.Component;

import java.util.concurrent.TimeUnit;

// KIS 실시간 프레임 하나를 수신 스레드가 붙잡고 있는 시간. 파싱·브로드캐스트·체결 명령 발행이 모두 이 스레드에서 돌아,
// 길어지면 다음 프레임이 소켓에 쌓인다. 사용자 팬아웃(SimpleBroker 구독자 탐색)도 convertAndSend 를 부른 이 스레드에서 돈다.
@Component
public class KisFeedMetrics {

    private final Timer price;
    private final Timer orderBook;
    private final DistributionSummary recordsPerFrame;

    public KisFeedMetrics(MeterRegistry registry) {
        this.price = frameTimer(registry, "price");
        this.orderBook = frameTimer(registry, "orderbook");
        this.recordsPerFrame = DistributionSummary.builder("market.kis.frame.records")
                .description("프레임 하나에 묶여 온 레코드 수 — 틱이 몰리면 KIS 가 여러 건을 묶는다")
                .publishPercentileHistogram()
                .register(registry);
    }

    private static Timer frameTimer(MeterRegistry registry, String type) {
        return Timer.builder("market.kis.frame")
                .tag("type", type)
                .description("KIS 실시간 프레임 하나를 수신 스레드에서 처리한 시간")
                .publishPercentileHistogram()
                .register(registry);
    }

    public void record(boolean isPrice, int records, long startNanos) {
        (isPrice ? price : orderBook).record(System.nanoTime() - startNanos, TimeUnit.NANOSECONDS);
        recordsPerFrame.record(records);
    }
}
