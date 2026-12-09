package grit.stockIt.socket.stomp;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

// STOMP 1.2 중 이 서버가 쓰는 만큼만: 프레임 해석·생성, 헤더 이스케이프. 하트비트는 빈 줄이라 프레임이 아니다.
public final class StompCodec {

    private static final char NUL = '\0';

    private StompCodec() {
    }

    // 웹소켓 메시지 하나에 프레임이 여럿이거나 하트비트만 있을 수 있다. 하트비트만 있으면 빈 목록.
    public static List<StompFrame> decode(String text) {
        List<StompFrame> frames = new ArrayList<>();
        int index = 0;
        while (index < text.length()) {
            index = skipEndOfLines(text, index);
            if (index >= text.length()) {
                break;
            }
            int end = text.indexOf(NUL, index);
            if (end < 0) {
                throw new StompException("프레임 끝(NUL)이 없다");
            }
            frames.add(parseFrame(text.substring(index, end)));
            index = end + 1;
        }
        return frames;
    }

    public static String encode(String command, Map<String, String> headers, String body) {
        StringBuilder builder = new StringBuilder(command).append('\n');
        headers.forEach((name, value) -> builder.append(escape(name)).append(':').append(escape(value)).append('\n'));
        return builder.append('\n').append(body).append(NUL).toString();
    }

    public static String escape(String value) {
        StringBuilder builder = new StringBuilder(value.length());
        for (char c : value.toCharArray()) {
            switch (c) {
                case '\\' -> builder.append("\\\\");
                case '\n' -> builder.append("\\n");
                case '\r' -> builder.append("\\r");
                case ':' -> builder.append("\\c");
                default -> builder.append(c);
            }
        }
        return builder.toString();
    }

    private static int skipEndOfLines(String text, int index) {
        while (index < text.length() && (text.charAt(index) == '\n' || text.charAt(index) == '\r')) {
            index++;
        }
        return index;
    }

    private static StompFrame parseFrame(String raw) {
        int headerEnd = raw.indexOf("\n\n");
        int bodyStart = headerEnd + 2;
        if (headerEnd < 0) {
            headerEnd = raw.indexOf("\r\n\r\n");
            bodyStart = headerEnd + 4;
        }
        String head = headerEnd < 0 ? raw : raw.substring(0, headerEnd);
        String body = headerEnd < 0 ? "" : raw.substring(bodyStart);

        String[] lines = head.split("\r?\n");
        String command = lines[0].trim();
        // CONNECT 헤더는 1.0 호환 때문에 이스케이프하지 않는다(STOMP 1.2 명세)
        boolean unescape = !"CONNECT".equals(command);
        Map<String, String> headers = new LinkedHashMap<>();
        for (int i = 1; i < lines.length; i++) {
            int colon = lines[i].indexOf(':');
            if (colon <= 0) {
                continue;
            }
            String name = lines[i].substring(0, colon);
            String value = lines[i].substring(colon + 1);
            // 같은 헤더가 반복되면 처음 것만 쓴다(STOMP 1.2 명세)
            headers.putIfAbsent(unescape ? unescape(name) : name, unescape ? unescape(value) : value);
        }
        return new StompFrame(command, headers, body);
    }

    private static String unescape(String value) {
        if (value.indexOf('\\') < 0) {
            return value;
        }
        StringBuilder builder = new StringBuilder(value.length());
        for (int i = 0; i < value.length(); i++) {
            char c = value.charAt(i);
            if (c != '\\' || i + 1 >= value.length()) {
                builder.append(c);
                continue;
            }
            char next = value.charAt(++i);
            switch (next) {
                case 'n' -> builder.append('\n');
                case 'r' -> builder.append('\r');
                case 'c' -> builder.append(':');
                case '\\' -> builder.append('\\');
                default -> throw new StompException("알 수 없는 이스케이프: \\" + next);
            }
        }
        return builder.toString();
    }
}
