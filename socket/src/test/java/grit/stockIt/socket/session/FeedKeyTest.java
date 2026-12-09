package grit.stockIt.socket.session;

import grit.stockIt.contract.MarketFeedType;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

@DisplayName("구독 목적지 해석")
class FeedKeyTest {

    @Test
    @DisplayName("체결가와 호가 목적지를 가르고, 목적지로 되돌린다")
    void parsesDestinations() {
        assertThat(FeedKey.fromDestination("/topic/stock/005930")).contains(new FeedKey(MarketFeedType.TRADE, "005930"));
        assertThat(FeedKey.fromDestination("/topic/stock/005930/orderbook"))
                .contains(new FeedKey(MarketFeedType.ORDER_BOOK, "005930"));
        assertThat(new FeedKey(MarketFeedType.ORDER_BOOK, "005930").destination()).isEqualTo("/topic/stock/005930/orderbook");
    }

    @Test
    @DisplayName("다른 목적지는 받지 않는다")
    void rejectsOthers() {
        assertThat(FeedKey.fromDestination("/queue/orders")).isEmpty();
        assertThat(FeedKey.fromDestination("/topic/stock/")).isEmpty();
        assertThat(FeedKey.fromDestination("/topic/stock/005930/other")).isEmpty();
        assertThat(FeedKey.fromDestination(null)).isEmpty();
    }

    @Test
    @DisplayName("Redis 채널과 구독자 수 필드 이름이 종목 코드로 오간다")
    void channelNames() {
        assertThat(MarketFeedType.TRADE.channel("005930")).isEqualTo("md:trade:005930");
        assertThat(MarketFeedType.ORDER_BOOK.stockCodeOfChannel("md:orderbook:005930")).isEqualTo("005930");
        assertThat(MarketFeedType.TRADE.stockCodeOfViewerField(MarketFeedType.TRADE.viewerField("000660"))).isEqualTo("000660");
        assertThat(MarketFeedType.TRADE.isViewerField(MarketFeedType.ORDER_BOOK.viewerField("000660"))).isFalse();
    }
}
