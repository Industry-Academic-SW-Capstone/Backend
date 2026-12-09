package grit.stockIt.contract;

import java.time.Duration;

// 소켓 서버들이 종목별 구독자 수를 모으는 곳. 시세 서버는 이 합으로 KIS 구독·해제를 정한다.
public final class MarketFeedViewers {

    // 소켓 서버마다 해시 하나(필드는 MarketFeedType.viewerField). 서버가 죽으면 TTL 이 지나 그 몫이 사라진다.
    public static final String KEY_PREFIX = "md:viewers:";
    public static final String KEY_PATTERN = KEY_PREFIX + "*";
    public static final Duration KEY_TTL = Duration.ofSeconds(30);
    public static final Duration REFRESH_INTERVAL = Duration.ofSeconds(10);

    // 어떤 종목의 구독자 수가 0 과 1 사이를 오갔다. 시세 서버는 받으면 바로 다시 맞춘다.
    public static final String CHANGED_CHANNEL = "md:viewers-changed";

    private MarketFeedViewers() {
    }

    public static String key(String instanceId) {
        return KEY_PREFIX + instanceId;
    }
}
