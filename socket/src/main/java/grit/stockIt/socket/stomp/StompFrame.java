package grit.stockIt.socket.stomp;

import java.util.Map;

public record StompFrame(String command, Map<String, String> headers, String body) {

    public String header(String name) {
        return headers.get(name);
    }
}
