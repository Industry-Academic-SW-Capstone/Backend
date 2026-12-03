package grit.stockIt.global.config;

import org.springframework.boot.context.properties.ConfigurationProperties;

@ConfigurationProperties(prefix = "kis.api")
// url·websocket-url 을 바꾸면 KIS 대신 가짜 KIS(부하 측정용 틱 재생기)에 붙는다.
public record KisApiProperties(
        String url,
        String websocketUrl,
        String appkey,
        String appsecret
) {}