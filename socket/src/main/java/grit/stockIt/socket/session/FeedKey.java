package grit.stockIt.socket.session;

import grit.stockIt.contract.MarketFeedType;

import java.util.Optional;

public record FeedKey(MarketFeedType type, String stockCode) {

    private static final String TOPIC_PREFIX = "/topic/stock/";
    private static final String ORDER_BOOK_SUFFIX = "/orderbook";

    // /topic/stock/{code} 는 체결가, /topic/stock/{code}/orderbook 은 호가. 그 밖의 목적지는 받지 않는다.
    public static Optional<FeedKey> fromDestination(String destination) {
        if (destination == null || !destination.startsWith(TOPIC_PREFIX)) {
            return Optional.empty();
        }
        String rest = destination.substring(TOPIC_PREFIX.length());
        MarketFeedType type = MarketFeedType.TRADE;
        if (rest.endsWith(ORDER_BOOK_SUFFIX)) {
            type = MarketFeedType.ORDER_BOOK;
            rest = rest.substring(0, rest.length() - ORDER_BOOK_SUFFIX.length());
        }
        if (rest.isEmpty() || rest.contains("/")) {
            return Optional.empty();
        }
        return Optional.of(new FeedKey(type, rest));
    }

    public String destination() {
        return type.destination(stockCode);
    }
}
