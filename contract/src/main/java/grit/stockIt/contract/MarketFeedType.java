package grit.stockIt.contract;

// 시세 서버가 Redis 로 내보내고 소켓 서버가 받아 사용자에게 보내는 시세 종류. 채널과 구독자 수 필드 이름을 정한다.
public enum MarketFeedType {

    TRADE("trade", ""),
    ORDER_BOOK("orderbook", "/orderbook");

    private static final String CHANNEL_PREFIX = "md:";
    private static final String DESTINATION_PREFIX = "/topic/stock/";

    private final String key;
    private final String destinationSuffix;

    MarketFeedType(String key, String destinationSuffix) {
        this.key = key;
        this.destinationSuffix = destinationSuffix;
    }

    // 종목마다 채널을 나눠 소켓 서버가 보는 종목만 구독하고, 채널 이름만으로 종목을 안다.
    public String channel(String stockCode) {
        return CHANNEL_PREFIX + key + ":" + stockCode;
    }

    public String channelPattern() {
        return CHANNEL_PREFIX + key + ":*";
    }

    public String stockCodeOfChannel(String channel) {
        return channel.substring(CHANNEL_PREFIX.length() + key.length() + 1);
    }

    public String viewerField(String stockCode) {
        return key + ":" + stockCode;
    }

    public boolean isViewerField(String field) {
        return field.startsWith(key + ":");
    }

    public String stockCodeOfViewerField(String field) {
        return field.substring(key.length() + 1);
    }

    public String destination(String stockCode) {
        return DESTINATION_PREFIX + stockCode + destinationSuffix;
    }
}
