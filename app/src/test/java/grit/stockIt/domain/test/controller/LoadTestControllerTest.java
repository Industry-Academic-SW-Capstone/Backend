package grit.stockIt.domain.test.controller;

import grit.stockIt.domain.matching.service.FillCommandPublisher;
import grit.stockIt.domain.matching.service.FillDispatchResult;
import grit.stockIt.domain.order.entity.OrderMethod;
import grit.stockIt.domain.test.dto.MockExecutionAcceptedResponse;
import grit.stockIt.domain.test.dto.MockExecutionRequest;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;

import java.math.BigDecimal;
import java.util.concurrent.CompletableFuture;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

@DisplayName("LoadTestController 응답 코드")
class LoadTestControllerTest {

    private static final MockExecutionRequest REQUEST = new MockExecutionRequest(
            "005930", "evt-1", OrderMethod.BUY, new BigDecimal("200"), 1, 1_700_000_000_000L);

    @Test
    @DisplayName("큐에 넣었으면 202와 기록 위치")
    void queued_returns202() {
        ResponseEntity<?> response = controllerReturning(new FillDispatchResult.Queued(5, 99L))
                .injectMockExecution(REQUEST);

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.ACCEPTED);
        assertThat(response.getBody()).isEqualTo(new MockExecutionAcceptedResponse("evt-1", 5, 99L));
    }

    @Test
    @DisplayName("큐에 넣지 못했으면 503")
    void failed_returns503() {
        ResponseEntity<?> response = controllerReturning(new FillDispatchResult.Failed())
                .injectMockExecution(REQUEST);

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.SERVICE_UNAVAILABLE);
    }

    private LoadTestController controllerReturning(FillDispatchResult result) {
        FillCommandPublisher publisher = mock(FillCommandPublisher.class);
        when(publisher.publish(anyString(), any())).thenReturn(CompletableFuture.completedFuture(result));
        return new LoadTestController(publisher);
    }
}
