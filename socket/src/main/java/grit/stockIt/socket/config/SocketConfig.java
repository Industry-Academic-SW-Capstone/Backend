package grit.stockIt.socket.config;

import grit.stockIt.socket.stomp.StompSessionHandler;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.web.cors.CorsConfiguration;
import org.springframework.web.reactive.HandlerMapping;
import org.springframework.web.reactive.config.WebFluxConfigurer;
import org.springframework.web.reactive.socket.server.WebSocketService;
import org.springframework.web.reactive.handler.SimpleUrlHandlerMapping;

import java.util.Map;

@Configuration
@EnableScheduling
public class SocketConfig implements WebFluxConfigurer {

    @Override
    public WebSocketService getWebSocketService() {
        return new ChannelCapturingWebSocketService();
    }

    @Bean
    public HandlerMapping stompHandlerMapping(StompSessionHandler handler, SocketProperties properties) {
        CorsConfiguration cors = new CorsConfiguration();
        cors.setAllowedOriginPatterns(properties.allowedOriginPatterns());
        SimpleUrlHandlerMapping mapping = new SimpleUrlHandlerMapping(Map.of(properties.path(), handler), -1);
        mapping.setCorsConfigurations(Map.of(properties.path(), cors));
        return mapping;
    }
}
