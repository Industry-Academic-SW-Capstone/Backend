package grit.stockIt.global.websocket.outbound;

import jakarta.websocket.Session;
import org.junit.jupiter.api.Test;
import org.springframework.web.socket.WebSocketHandler;
import org.springframework.web.socket.WebSocketSession;
import org.springframework.web.socket.adapter.NativeWebSocketSession;

import java.time.Duration;
import java.util.HashMap;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class BlockingSendTimeoutDecoratorTest {

    private final WebSocketHandler delegate = mock(WebSocketHandler.class);
    private final BlockingSendTimeoutDecorator decorator = new BlockingSendTimeoutDecorator(delegate, Duration.ofMillis(1500));

    @Test
    void 연결되면_Tomcat_세션에_블로킹_전송_대기_시간을_Long_밀리초로_넣는다() throws Exception {
        Map<String, Object> userProperties = new HashMap<>();
        Session tomcatSession = mock(Session.class);
        when(tomcatSession.getUserProperties()).thenReturn(userProperties);
        NativeWebSocketSession session = mock(NativeWebSocketSession.class);
        when(session.getNativeSession(Session.class)).thenReturn(tomcatSession);

        decorator.afterConnectionEstablished(session);

        assertThat(userProperties).containsEntry(BlockingSendTimeoutDecorator.TOMCAT_BLOCKING_SEND_TIMEOUT, 1500L);
        verify(delegate).afterConnectionEstablished(session);
    }

    @Test
    void 원본_세션을_꺼낼_수_없으면_건너뛰고_연결은_그대로_진행한다() throws Exception {
        NativeWebSocketSession noNative = mock(NativeWebSocketSession.class);
        WebSocketSession plain = mock(WebSocketSession.class);

        decorator.afterConnectionEstablished(noNative);
        decorator.afterConnectionEstablished(plain);

        verify(delegate).afterConnectionEstablished(noNative);
        verify(delegate).afterConnectionEstablished(plain);
    }
}
