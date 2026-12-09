package grit.launch.socket;

import grit.stockIt.contract.MarketFeedType;
import io.micrometer.core.instrument.MeterRegistry;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.data.redis.core.ReactiveStringRedisTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import java.io.InputStream;
import java.io.OutputStream;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.security.SecureRandom;
import java.time.Duration;
import java.util.Base64;

import static org.assertj.core.api.Assertions.assertThat;

// 구독만 하고 소켓을 읽지 않는 사용자. 서버는 그 세션의 대기열이 차면 연결을 끊어야 한다(close 프레임도 써지지 않으니 정중한 종료로는 끝나지 않는다).
@Testcontainers
@SpringBootTest(classes = SocketApplication.class, webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = "stockit.socket.session-queue-capacity=16")
@DisplayName("소켓 서버: 읽지 않는 사용자는 연결이 끊긴다")
class SlowClientIntegrationTest {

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

    @Autowired
    private MeterRegistry meterRegistry;

    @Test
    @DisplayName("대기열이 차면 세션 수에서 빠지고 TCP 연결도 닫힌다")
    void slowClientIsDisconnected() throws Exception {
        try (Socket socket = new Socket()) {
            socket.setReceiveBufferSize(4096);
            socket.connect(new java.net.InetSocketAddress("localhost", port));
            OutputStream out = socket.getOutputStream();
            InputStream in = socket.getInputStream();
            handshake(out, in);
            sendFrame(out, "CONNECT\naccept-version:1.2\nheart-beat:0,0\n\n\0");
            sendFrame(out, "SUBSCRIBE\nid:sub-0\ndestination:/topic/stock/005930\n\n\0");
            await(() -> sessions() == 1);

            // 커널 송수신 버퍼와 세션 대기열(16개)을 넘길 만큼 보낸다. 사용자는 한 바이트도 읽지 않는다.
            String body = "{\"stock_code\":\"005930\",\"pad\":\"" + "x".repeat(8_000) + "\"}";
            for (int i = 0; i < 3_000 && sessions() == 1; i++) {
                redis.convertAndSend(MarketFeedType.TRADE.channel("005930"), body).block(Duration.ofSeconds(5));
            }

            await(() -> sessions() == 0);
            assertThat(meterRegistry.counter("socket.session.closed", "reason", "slow").count()).isEqualTo(1);
        }
    }

    private double sessions() {
        return meterRegistry.get("socket.sessions").gauge().value();
    }

    private static void handshake(OutputStream out, InputStream in) throws Exception {
        byte[] key = new byte[16];
        new SecureRandom().nextBytes(key);
        out.write(("GET /ws HTTP/1.1\r\nHost: localhost\r\nUpgrade: websocket\r\nConnection: Upgrade\r\n"
                + "Sec-WebSocket-Key: " + Base64.getEncoder().encodeToString(key) + "\r\nSec-WebSocket-Version: 13\r\n\r\n")
                .getBytes(StandardCharsets.US_ASCII));
        out.flush();
        StringBuilder head = new StringBuilder();
        while (!head.toString().endsWith("\r\n\r\n")) {
            head.append((char) in.read());
        }
        assertThat(head.toString()).startsWith("HTTP/1.1 101");
    }

    // 클라이언트 → 서버 프레임은 마스킹해야 한다(RFC 6455)
    private static void sendFrame(OutputStream out, String text) throws Exception {
        byte[] payload = text.getBytes(StandardCharsets.UTF_8);
        byte[] mask = new byte[4];
        new SecureRandom().nextBytes(mask);
        out.write(0x81);
        out.write(0x80 | payload.length);
        out.write(mask);
        for (int i = 0; i < payload.length; i++) {
            out.write(payload[i] ^ mask[i & 3]);
        }
        out.flush();
    }

    private static void await(java.util.function.BooleanSupplier condition) throws InterruptedException {
        long deadline = System.nanoTime() + Duration.ofSeconds(20).toNanos();
        while (!condition.getAsBoolean()) {
            if (System.nanoTime() > deadline) {
                throw new AssertionError("20초 안에 조건이 맞지 않았다");
            }
            Thread.sleep(50);
        }
    }
}
