package grit.stockIt.socket.stomp;

// 시세 하나를 구독자 수천 명에게 보낼 때, 세션마다 다른 건 subscription 헤더뿐이다. 나머지는 메시지마다 한 번만 만든다.
public final class MessageFrames {

    private MessageFrames() {
    }

    public static String sharedPart(String destination, String messageId, String jsonBody) {
        return "destination:" + StompCodec.escape(destination) + '\n'
                + "message-id:" + StompCodec.escape(messageId) + '\n'
                + "content-type:application/json\n\n"
                + jsonBody + '\0';
    }

    public static String forSubscription(String subscriptionId, String sharedPart) {
        return "MESSAGE\nsubscription:" + subscriptionId + '\n' + sharedPart;
    }
}
