package grit.stockIt.socket.session;

// escapedSubscriptionId: MESSAGE 프레임 헤더에 바로 넣을 수 있게 구독할 때 한 번 이스케이프해 둔다.
public record FeedSubscriber(FeedSession session, String escapedSubscriptionId) {
}
