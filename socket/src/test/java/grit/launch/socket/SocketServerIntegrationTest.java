package grit.launch.socket;

import grit.stockIt.contract.MarketFeedType;
import grit.stockIt.contract.MarketFeedViewers;
import grit.stockIt.socket.stomp.StompCodec;
import grit.stockIt.socket.stomp.StompFrame;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.data.redis.core.ReactiveStringRedisTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.web.reactive.socket.WebSocketMessage;
import org.springframework.web.reactive.socket.client.ReactorNettyWebSocketClient;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import reactor.core.Disposable;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Sinks;

import java.net.URI;
import java.time.Duration;
import java.util.List;
import java.util.Set;
import java.util.concurrent.CopyOnWriteArrayList;

import static org.assertj.core.api.Assertions.assertThat;

// 시세 서버가 Redis 에 publish 한 시세가 STOMP 구독자에게 그대로 가고, 구독자가 있는 종목이 Redis 에 보고되는지 본다.
@Testcontainers
@SpringBootTest(classes = SocketApplication.class, webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@DisplayName("소켓 서버: Redis 시세 → STOMP 구독자")
class SocketServerIntegrationTest {

    @Container
    static final GenericContainer<?> REDIS = new GenericContainer<>("redis:7-alpine").withExposedPorts(6379);

    @DynamicPropertySource
    static void redisProperties(DynamicPropertyRegistry registry) {
        registry.add("spring.data.redis.host", REDIS::getHost);
        registry.add("spring.data.redis.port", () -> REDIS.getMappedPort(6379));
    }

    @LocalServerPort
    private int port;

    @Autowired
    private ReactiveStringRedisTemplate redis;

    @Test
    @DisplayName("구독하면 Redis 에 보고되고, publish 한 시세를 MESSAGE 로 받고, 나가면 보고가 지워진다")
    void deliversPublishedFeedAndReportsViewers() throws InterruptedException {
        List<StompFrame> frames = new CopyOnWriteArrayList<>();
        Sinks.Empty<Void> leave = Sinks.empty();
        String connect = "CONNECT\naccept-version:1.2\nheart-beat:0,0\n\n\0";
        String subscribe = "SUBSCRIBE\nid:sub-0\ndestination:/topic/stock/005930\n\n\0";

        Disposable client = new ReactorNettyWebSocketClient().execute(URI.create("ws://localhost:" + port + "/ws"), session ->
                session.send(Flux.just(connect, subscribe).map(session::textMessage))
                        .thenMany(session.receive()
                                .map(WebSocketMessage::getPayloadAsText)
                                .doOnNext(text -> frames.addAll(StompCodec.decode(text)))
                                .takeUntilOther(leave.asMono()))
                        .then())
                .subscribe();

        String field = MarketFeedType.TRADE.viewerField("005930");
        await(() -> reportedFields().contains(field));
        assertThat(frames).extracting(StompFrame::command).contains("CONNECTED");

        String body = "{\"stock_code\":\"005930\",\"current_price\":70000}";
        redis.convertAndSend(MarketFeedType.TRADE.channel("005930"), body).block(Duration.ofSeconds(5));
        redis.convertAndSend(MarketFeedType.TRADE.channel("000660"), "{}").block(Duration.ofSeconds(5));

        await(() -> frames.stream().anyMatch(frame -> "MESSAGE".equals(frame.command())));
        StompFrame message = frames.stream().filter(frame -> "MESSAGE".equals(frame.command())).findFirst().orElseThrow();
        assertThat(message.header("subscription")).isEqualTo("sub-0");
        assertThat(message.header("destination")).isEqualTo("/topic/stock/005930");
        assertThat(message.body()).isEqualTo(body);

        leave.tryEmitEmpty();
        client.dispose();
        await(() -> !reportedFields().contains(field));
        assertThat(frames.stream().filter(frame -> "MESSAGE".equals(frame.command()))).hasSize(1);
    }

    private Set<String> reportedFields() {
        return Set.copyOf(redis.keys(MarketFeedViewers.KEY_PATTERN)
                .flatMap(key -> redis.<String, String>opsForHash().keys(key))
                .collectList()
                .block(Duration.ofSeconds(5)));
    }

    private static void await(java.util.function.BooleanSupplier condition) throws InterruptedException {
        long deadline = System.nanoTime() + Duration.ofSeconds(10).toNanos();
        while (!condition.getAsBoolean()) {
            if (System.nanoTime() > deadline) {
                throw new AssertionError("10초 안에 조건이 맞지 않았다");
            }
            Thread.sleep(50);
        }
    }
}
