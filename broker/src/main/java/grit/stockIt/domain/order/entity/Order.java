package grit.stockIt.domain.order.entity;

import grit.stockIt.domain.account.entity.Account;
import grit.stockIt.domain.stock.entity.Stock;
import grit.stockIt.global.common.BaseEntity;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.FetchType;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.Table;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;

import java.math.BigDecimal;

@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
@Entity
@Table(name = "trade_order")
public class Order extends BaseEntity {

    private static final BigDecimal MARKET_BUY_SENTINEL_PRICE = new BigDecimal("999999999"); // 시장가 매수 우선순위 최고값
    private static final BigDecimal MARKET_SELL_SENTINEL_PRICE = new BigDecimal("0.01"); // 시장가 매도 우선순위 최저값

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    @Column(name = "order_id")
    private Long orderId;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "account_id", nullable = false)
    private Account account;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "stock_code", nullable = false)
    private Stock stock;

    @Column(name = "price", precision = 19, scale = 2, nullable = false)
    private BigDecimal price;

    @Column(name = "quantity", nullable = false)
    private int quantity;

    @Column(name = "filled_quantity", nullable = false)
    private int filledQuantity = 0;

    @Enumerated(EnumType.STRING)
    @Column(name = "order_type", length = 20, nullable = false)
    private OrderType orderType;

    @Enumerated(EnumType.STRING)
    @Column(name = "order_method", length = 20, nullable = false)
    private OrderMethod orderMethod;

    @Enumerated(EnumType.STRING)
    @Column(name = "status", length = 20, nullable = false)
    private OrderStatus status = OrderStatus.PENDING;

    private Order(Account account, Stock stock, BigDecimal price, int quantity, OrderType orderType, OrderMethod orderMethod) {
        validate(account, stock, price, quantity, orderType, orderMethod);
        this.account = account;
        this.stock = stock;
        this.price = price;
        this.quantity = quantity;
        this.orderType = orderType;
        this.orderMethod = orderMethod;
    }

    // 정적 팩토리 메서드 (지정가)
    public static Order createLimitOrder(Account account, Stock stock, BigDecimal price, int quantity, OrderMethod orderMethod) {

        return new Order(account, stock, ensurePositive(price, "가격"), ensurePositive(quantity, "주문 수량"), OrderType.LIMIT, orderMethod);

    }

    // 정적 팩토리 메서드 (시장가)
    public static Order createMarketOrder(Account account, Stock stock, int quantity, OrderMethod orderMethod) {
        // 시장가 매수/매도 시 우선순위 최고값/최저값 설정
        BigDecimal price = switch (orderMethod) {
            case BUY -> MARKET_BUY_SENTINEL_PRICE;
            case SELL -> MARKET_SELL_SENTINEL_PRICE;
        };
        return new Order(account, stock, price, ensurePositive(quantity, "주문 수량"), OrderType.MARKET, orderMethod);
    }

    public void markPending() {
        this.status = OrderStatus.PENDING;
    }

    public void markCancelled() {
        this.status = OrderStatus.CANCELLED;
    }

    public boolean canMatchAgainstPrice(BigDecimal matchPrice, OrderMethod takerMethod) {
        if (matchPrice == null) {
            return false;
        }
        if (takerMethod == OrderMethod.BUY) {
            return OrderMethod.SELL.equals(this.orderMethod) && matchPrice.compareTo(this.price) >= 0;
        }
        return OrderMethod.BUY.equals(this.orderMethod) && matchPrice.compareTo(this.price) <= 0;
    }

    public void applyFill(int fillQuantity) {
        if (fillQuantity <= 0) {
            throw new IllegalArgumentException("체결 수량은 0보다 커야 합니다.");
        }
        if (fillQuantity > getRemainingQuantity()) {
            throw new IllegalArgumentException("체결 수량이 남은 수량을 초과했습니다.");
        }

        this.filledQuantity += fillQuantity;
        if (this.filledQuantity == this.quantity) {
            this.status = OrderStatus.FILLED;
        } else {
            this.status = OrderStatus.PARTIALLY_FILLED;
        }
    }

    // 거래소가 알린 누적 체결 수량으로 맞춘다. 통보는 주문마다 순서대로 오지만, 늦게 온 앞선 통보나 다시 온 통보가
    // 되돌리지 않게 큰 쪽을 쓰고 상태도 그 수량으로 정한다.
    public void applyReportedFill(int cumQuantity) {
        this.filledQuantity = Math.min(this.quantity, Math.max(this.filledQuantity, cumQuantity));
        // 취소 통보가 앞선 체결 통보보다 먼저 정산될 수 있다(DLT 재처리 등). 체결 수량은 남기되 끝난 상태는 되돌리지 않는다
        if (this.status == OrderStatus.CANCELLED) {
            return;
        }
        this.status = this.filledQuantity >= this.quantity ? OrderStatus.FILLED : OrderStatus.PARTIALLY_FILLED;
    }

    public int getRemainingQuantity() {
        return this.quantity - this.filledQuantity;
    }

    private static void validate(Account account, Stock stock, BigDecimal price, int quantity, OrderType orderType, OrderMethod orderMethod) {

        if (account == null) {
            throw new IllegalArgumentException("계좌 정보가 필요합니다.");
        }
        if (stock == null) {
            throw new IllegalArgumentException("종목 정보가 필요합니다.");
        }
        if (orderType == null) {
            throw new IllegalArgumentException("주문 유형이 지정되지 않았습니다.");
        }
        if (orderMethod == null) {
            throw new IllegalArgumentException("매수/매도 구분이 지정되지 않았습니다.");
        }
        if (orderType == OrderType.LIMIT && (price == null || price.signum() <= 0)) {
            throw new IllegalArgumentException("지정가 주문 가격은 0보다 커야 합니다.");
        }
        if (quantity <= 0) {
            throw new IllegalArgumentException("주문 수량은 0보다 커야 합니다.");
        }
    }

    private static BigDecimal ensurePositive(BigDecimal value, String fieldName) {
        if (value == null || value.signum() <= 0) {
            throw new IllegalArgumentException(fieldName + "은 0보다 커야 합니다.");
        }
        return value;
    }

    private static int ensurePositive(int value, String fieldName) {
        if (value <= 0) {
            throw new IllegalArgumentException(fieldName + "은 0보다 커야 합니다.");
        }
        return value;
    }
}

