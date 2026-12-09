package grit.stockIt.socket.stomp;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@DisplayName("STOMP 프레임 해석·생성")
class StompCodecTest {

    @Test
    @DisplayName("stompjs 가 보내는 CONNECT 를 읽는다")
    void decodesConnect() {
        List<StompFrame> frames = StompCodec.decode("CONNECT\naccept-version:1.2,1.1,1.0\nheart-beat:6000,6000\n\n\0");

        assertThat(frames).singleElement().satisfies(frame -> {
            assertThat(frame.command()).isEqualTo("CONNECT");
            assertThat(frame.header("heart-beat")).isEqualTo("6000,6000");
        });
    }

    @Test
    @DisplayName("하트비트(빈 줄)만 오면 프레임이 없다")
    void heartbeatIsNotAFrame() {
        assertThat(StompCodec.decode("\n")).isEmpty();
        assertThat(StompCodec.decode("\r\n")).isEmpty();
    }

    @Test
    @DisplayName("한 메시지에 프레임이 여럿이어도 모두 읽고, 반복된 헤더는 처음 것을 쓴다")
    void decodesSeveralFramesAndKeepsFirstHeader() {
        String text = "SUBSCRIBE\nid:sub-0\nid:other\ndestination:/topic/stock/005930\n\n\0"
                + "\nUNSUBSCRIBE\nid:sub-0\n\n\0";

        List<StompFrame> frames = StompCodec.decode(text);

        assertThat(frames).extracting(StompFrame::command).containsExactly("SUBSCRIBE", "UNSUBSCRIBE");
        assertThat(frames.get(0).header("id")).isEqualTo("sub-0");
    }

    @Test
    @DisplayName("CONNECT 가 아닌 프레임의 헤더는 이스케이프를 푼다")
    void unescapesHeaders() {
        StompFrame frame = StompCodec.decode("SUBSCRIBE\nid:a\\cb\\\\c\\nd\ndestination:/x\n\n\0").get(0);

        assertThat(frame.header("id")).isEqualTo("a:b\\c\nd");
    }

    @Test
    @DisplayName("NUL 로 끝나지 않으면 오류")
    void rejectsUnterminatedFrame() {
        assertThatThrownBy(() -> StompCodec.decode("SUBSCRIBE\nid:1\n\n")).isInstanceOf(StompException.class);
    }

    @Test
    @DisplayName("만든 프레임을 다시 읽으면 같다")
    void encodeRoundTrip() {
        Map<String, String> headers = new LinkedHashMap<>();
        headers.put("receipt-id", "r:1");

        StompFrame frame = StompCodec.decode(StompCodec.encode("RECEIPT", headers, "")).get(0);

        assertThat(frame.command()).isEqualTo("RECEIPT");
        assertThat(frame.header("receipt-id")).isEqualTo("r:1");
    }

    @Test
    @DisplayName("MESSAGE 는 공통 부분 하나에 구독 ID 만 붙여 만든다")
    void messageFrame() {
        String shared = MessageFrames.sharedPart("/topic/stock/005930", "005930-1", "{\"current_price\":70000}");

        StompFrame frame = StompCodec.decode(MessageFrames.forSubscription("sub-0", shared)).get(0);

        assertThat(frame.command()).isEqualTo("MESSAGE");
        assertThat(frame.header("subscription")).isEqualTo("sub-0");
        assertThat(frame.header("destination")).isEqualTo("/topic/stock/005930");
        assertThat(frame.header("content-type")).isEqualTo("application/json");
        assertThat(frame.body()).isEqualTo("{\"current_price\":70000}");
    }
}
