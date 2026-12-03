package grit.stockIt.domain.matching.queue;

import lombok.extern.slf4j.Slf4j;
import org.apache.kafka.clients.producer.RecordMetadata;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;

// 종목 코드를 키로 보내 한 종목의 체결, 취소가 한 파티션에 도착 순서대로 쌓이게 한다.
// 결과는 브로커 기록 확인으로 끝난다. 기다릴지는 호출자가 정한다 — KIS 수신 스레드처럼 결과를 쓰지 않는 쪽은 기다리지 않는다.
@Slf4j
@Component
public class MatchingCommandSender {

    private final KafkaTemplate<String, MatchingCommand> kafkaTemplate;
    private final Duration ackTimeout;

    public MatchingCommandSender(KafkaTemplate<String, MatchingCommand> kafkaTemplate,
                                 @Value("${matching.queue.ack-timeout:1s}") Duration ackTimeout) {
        this.kafkaTemplate = kafkaTemplate;
        this.ackTimeout = ackTimeout;
    }

    // 비어 있으면 기록됐는지 알 수 없다. 다시 보내면 새 위치가 붙어 워터마크로 거를 수 없으므로 호출자는 재전송하지 않는다.
    // 메타데이터를 못 받거나 버퍼가 차면 이 호출 자체가 max.block.ms 까지 막힐 수 있다.
    public CompletableFuture<Optional<RecordMetadata>> send(MatchingCommand command) {
        try {
            return kafkaTemplate.send(MatchingTopics.COMMANDS, command.stockCode(), command)
                    .orTimeout(ackTimeout.toMillis(), TimeUnit.MILLISECONDS)
                    .<Optional<RecordMetadata>>handle((result, e) -> {
                        if (e != null) {
                            log.error("명령 전송 실패. command={}", command, e);
                            return Optional.empty();
                        }
                        return Optional.of(result.getRecordMetadata());
                    });
        } catch (RuntimeException e) {
            log.error("명령 전송 실패. command={}", command, e);
            return CompletableFuture.completedFuture(Optional.empty());
        }
    }
}
