package grit.stockIt.domain.matching.event;

import grit.stockIt.domain.matching.dto.LimitOrderFillEvent;
import grit.stockIt.domain.matching.service.FillCommandPublisher;
import grit.stockIt.domain.order.entity.OrderMethod;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.Duration;
import java.util.concurrent.CompletableFuture;

import static org.junit.jupiter.api.Assertions.assertTimeoutPreemptively;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@DisplayName("LimitOrderFillEventListener")
class LimitOrderFillEventListenerTest {

    private final FillCommandPublisher publisher = mock(FillCommandPublisher.class);
    private final LimitOrderFillEventListener listener = new LimitOrderFillEventListener(publisher);

    @Test
    @DisplayName("KIS 체결 틱은 브로커 확인을 기다리지 않는다 — 확인이 오지 않아도 바로 돌아온다")
    void handle_doesNotWaitForAck() {
        when(publisher.publish(anyString(), any())).thenReturn(new CompletableFuture<>());

        assertTimeoutPreemptively(Duration.ofSeconds(1), () -> listener.handle(new LimitOrderFillEventMessage(
                "005930", "evt-1", OrderMethod.BUY, new BigDecimal("200"), 3, 1_700_000_000_000L)));

        verify(publisher).publish("005930",
                new LimitOrderFillEvent("evt-1", OrderMethod.BUY, new BigDecimal("200"), 3, 1_700_000_000_000L));
    }
}
