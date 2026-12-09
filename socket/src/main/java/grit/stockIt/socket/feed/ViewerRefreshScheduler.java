package grit.stockIt.socket.feed;

import grit.stockIt.socket.session.FeedSubscriptions;
import lombok.RequiredArgsConstructor;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

@Component
@RequiredArgsConstructor
public class ViewerRefreshScheduler {

    private final FeedSubscriptions subscriptions;
    private final ViewerCountReporter reporter;

    // MarketFeedViewers.REFRESH_INTERVAL(10초). 키 TTL(30초)보다 짧아야 살아 있는 서버의 몫이 사라지지 않는다.
    @Scheduled(fixedRate = 10_000)
    public void refresh() {
        reporter.refresh(subscriptions.keys());
    }
}
