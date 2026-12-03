package grit.stockIt.global.websocket.outbound;

import jakarta.websocket.Session;
import org.springframework.web.socket.WebSocketHandler;
import org.springframework.web.socket.WebSocketSession;
import org.springframework.web.socket.adapter.NativeWebSocketSession;
import org.springframework.web.socket.handler.WebSocketHandlerDecorator;

import java.time.Duration;

// 읽지 않는 연결에 쓰다가 공유 전송 스레드가 오래 묶이지 않게, Tomcat 블로킹 전송 대기 시간을 세션마다 줄인다
public class BlockingSendTimeoutDecorator extends WebSocketHandlerDecorator {

    static final String TOMCAT_BLOCKING_SEND_TIMEOUT = "org.apache.tomcat.websocket.BLOCKING_SEND_TIMEOUT";

    private final Long timeoutMillis;

    public BlockingSendTimeoutDecorator(WebSocketHandler delegate, Duration timeout) {
        super(delegate);
        this.timeoutMillis = timeout.toMillis();
    }

    @Override
    public void afterConnectionEstablished(WebSocketSession session) throws Exception {
        if (session instanceof NativeWebSocketSession nativeSession) {
            Session tomcatSession = nativeSession.getNativeSession(Session.class);
            if (tomcatSession != null) {
                // Tomcat 은 이 값을 Long 일 때만 읽는다
                tomcatSession.getUserProperties().put(TOMCAT_BLOCKING_SEND_TIMEOUT, timeoutMillis);
            }
        }
        super.afterConnectionEstablished(session);
    }
}
