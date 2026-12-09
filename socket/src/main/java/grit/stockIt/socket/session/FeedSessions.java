package grit.stockIt.socket.session;

import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.Gauge;
import io.micrometer.core.instrument.MeterRegistry;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

// 열린 세션 목록과 하트비트. 세션마다 타이머를 두지 않고 한 스레드가 1초마다 모두 훑는다.
@Component
public class FeedSessions {

    private static final String HEARTBEAT = "\n";

    private final Map<String, FeedSession> sessions = new ConcurrentHashMap<>();
    private final Counter heartbeatClosed;

    public FeedSessions(MeterRegistry meterRegistry) {
        Gauge.builder("socket.sessions", sessions, Map::size).register(meterRegistry);
        this.heartbeatClosed = Counter.builder("socket.session.closed").tag("reason", "heartbeat").register(meterRegistry);
    }

    public void add(FeedSession session) {
        sessions.put(session.id(), session);
    }

    public void remove(FeedSession session) {
        sessions.remove(session.id());
    }

    @Scheduled(fixedRate = 1000)
    public void tick() {
        long now = System.nanoTime();
        for (FeedSession session : sessions.values()) {
            if (session.receiveTimedOut(now)) {
                if (session.abort(FeedSession.HEARTBEAT_TIMEOUT)) {
                    heartbeatClosed.increment();
                }
            } else if (session.heartbeatDue(now)) {
                session.offer(HEARTBEAT);
            }
        }
    }
}
