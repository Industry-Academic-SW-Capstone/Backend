package grit.stockIt.socket.config;

import org.springframework.http.server.reactive.ServerHttpRequestDecorator;
import org.springframework.web.reactive.socket.WebSocketHandler;
import org.springframework.web.reactive.socket.server.WebSocketService;
import org.springframework.web.reactive.socket.server.support.HandshakeWebSocketService;
import org.springframework.web.server.ServerWebExchange;
import reactor.core.publisher.Mono;
import reactor.netty.Connection;

// 세션에 Netty 채널을 붙여 둔다. 읽지 않는 사용자는 WebSocket 종료 절차로 끊을 수 없어(close 프레임이 써지지 않는다) 채널을 직접 닫아야 한다.
public class ChannelCapturingWebSocketService implements WebSocketService {

    public static final String CHANNEL = ChannelCapturingWebSocketService.class.getName() + ".channel";

    private final HandshakeWebSocketService delegate = new HandshakeWebSocketService();

    public ChannelCapturingWebSocketService() {
        // 교환(exchange) 속성 중 세션으로 넘길 것만 고른다. 기본은 아무것도 넘기지 않는다.
        delegate.setSessionAttributePredicate(CHANNEL::equals);
    }

    @Override
    public Mono<Void> handleRequest(ServerWebExchange exchange, WebSocketHandler handler) {
        Object nativeRequest = ServerHttpRequestDecorator.getNativeRequest(exchange.getRequest());
        if (nativeRequest instanceof Connection connection) {
            exchange.getAttributes().put(CHANNEL, connection.channel());
        }
        return delegate.handleRequest(exchange, handler);
    }
}
