package grit.stockIt.global.websocket.manager;

import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

// KIS 실시간 구독 이유를 모은다: 소켓 서버에 보는 사람이 있는 종목(체결가·호가 따로), 오더북에 열린 주문이 있는 종목(체결가).
@Slf4j
@Component
public class WebSocketSubscriptionManager {

    // 소켓 서버 중 하나라도 체결가·호가 구독자가 있는 종목. 소켓 서버들이 Redis 에 적은 것을 대조기가 옮겨 둔다.
    private final Set<String> tradeViewerStocks = ConcurrentHashMap.newKeySet();
    private final Set<String> orderBookViewerStocks = ConcurrentHashMap.newKeySet();

    // 종목코드 -> 오더북에 열려 있는 주문 번호. 거래소 통보로 넣고 뺀다 — 같은 통보가 두 번 와도 결과가 같다.
    private final Map<String, Set<Long>> openOrders = new ConcurrentHashMap<>();

    public boolean addTradeViewer(String stockCode) {
        return tradeViewerStocks.add(stockCode);
    }

    public boolean removeTradeViewer(String stockCode) {
        return tradeViewerStocks.remove(stockCode);
    }

    public boolean hasTradeViewers(String stockCode) {
        return tradeViewerStocks.contains(stockCode);
    }

    public Set<String> getTradeViewerStocks() {
        return Set.copyOf(tradeViewerStocks);
    }

    public boolean addOrderBookViewer(String stockCode) {
        return orderBookViewerStocks.add(stockCode);
    }

    public boolean removeOrderBookViewer(String stockCode) {
        return orderBookViewerStocks.remove(stockCode);
    }

    public Set<String> getOrderBookViewerStocks() {
        return Set.copyOf(orderBookViewerStocks);
    }

    // 열린 주문을 더한다. 이미 있으면 false. compute 안에서 바꿔 빈 집합 정리와 겹쳐도 더한 것이 사라지지 않는다.
    public boolean addOpenOrder(String stockCode, Long orderId) {
        boolean[] added = new boolean[1];
        openOrders.compute(stockCode, (key, orders) -> {
            Set<Long> current = orders != null ? orders : ConcurrentHashMap.newKeySet();
            added[0] = current.add(orderId);
            return current;
        });
        log.debug("종목 {} 열린 주문 {} 추가={} 현재 {}건", stockCode, orderId, added[0], getOrderReferenceCount(stockCode));
        return added[0];
    }

    // 닫힌 주문을 뺀다. 없던 주문이면 false. 비면 종목을 지운다.
    public boolean removeOpenOrder(String stockCode, Long orderId) {
        boolean[] removed = new boolean[1];
        openOrders.computeIfPresent(stockCode, (key, orders) -> {
            removed[0] = orders.remove(orderId);
            return orders.isEmpty() ? null : orders;
        });
        log.debug("종목 {} 열린 주문 {} 제거={} 현재 {}건", stockCode, orderId, removed[0], getOrderReferenceCount(stockCode));
        return removed[0];
    }

    public int getOrderReferenceCount(String stockCode) {
        Set<Long> orders = openOrders.get(stockCode);
        return orders != null ? orders.size() : 0;
    }

    // 체결가를 KIS 에 구독할 이유가 하나라도 있는지
    public boolean hasActiveReason(String stockCode) {
        return hasTradeViewers(stockCode) || getOrderReferenceCount(stockCode) > 0;
    }

    // 체결가를 구독해야 하는 모든 종목
    public Set<String> getAllSubscribedStocks() {
        Set<String> allStocks = new HashSet<>(tradeViewerStocks);
        allStocks.addAll(openOrders.keySet());
        return allStocks;
    }
}
