package com.cryptoexchange.trading.orderbook;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.cryptoexchange.common.enums.OrderSide;
import com.cryptoexchange.common.model.Symbol;
import java.util.UUID;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class StopBucketTest {

    private static final Symbol SYMBOL = Symbol.of("BTC_USDT");
    private static final long STOP_PRICE = 60_000_00000000L;

    private Order createStopOrder(long orderId, long limitPrice, long stopPrice, long quantity) {
        return Order.stopLimit(
                orderId,
                UUID.randomUUID(),
                UUID.randomUUID(),
                SYMBOL,
                OrderSide.BUY,
                limitPrice,
                stopPrice,
                quantity,
                System.currentTimeMillis());
    }

    @Test
    @DisplayName("StopBucket constructor rejects non-positive stopPrice")
    void constructorRejectsNonPositivePrice() {
        assertThatThrownBy(() -> new StopBucket(0L))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("stopPrice must be positive");

        assertThatThrownBy(() -> new StopBucket(-100L))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("stopPrice must be positive");
    }

    @Test
    @DisplayName("append adds order to empty bucket and maintains FIFO pointers")
    void appendToEmptyBucket() {
        StopBucket bucket = new StopBucket(STOP_PRICE);
        Order order = createStopOrder(1L, 60_500_00000000L, STOP_PRICE, 100_00000000L);

        bucket.append(order);

        assertThat(bucket.getOrderCount()).isEqualTo(1);
        assertThat(bucket.getTotalVolume()).isEqualTo(100_00000000L);
        assertThat(bucket.getHead()).isSameAs(order);
        assertThat(bucket.getTail()).isSameAs(order);
        assertThat(order.getParentStopBucket()).isSameAs(bucket);
        assertThat(order.prev).isNull();
        assertThat(order.next).isNull();
        bucket.validateInvariants();
    }

    @Test
    @DisplayName("append maintains FIFO order for multiple orders")
    void appendMultipleOrdersFifo() {
        StopBucket bucket = new StopBucket(STOP_PRICE);
        Order o1 = createStopOrder(1L, 60_500_00000000L, STOP_PRICE, 100_00000000L);
        Order o2 = createStopOrder(2L, 60_600_00000000L, STOP_PRICE, 200_00000000L);
        Order o3 = createStopOrder(3L, 60_700_00000000L, STOP_PRICE, 300_00000000L);

        bucket.append(o1);
        bucket.append(o2);
        bucket.append(o3);

        assertThat(bucket.getOrderCount()).isEqualTo(3);
        assertThat(bucket.getTotalVolume()).isEqualTo(600_00000000L);
        assertThat(bucket.getHead()).isSameAs(o1);
        assertThat(bucket.getTail()).isSameAs(o3);

        assertThat(o1.next).isSameAs(o2);
        assertThat(o2.prev).isSameAs(o1);
        assertThat(o2.next).isSameAs(o3);
        assertThat(o3.prev).isSameAs(o2);

        bucket.validateInvariants();
    }

    @Test
    @DisplayName("append rejects null, price mismatch, or already attached order")
    void appendValidations() {
        StopBucket bucket = new StopBucket(STOP_PRICE);
        assertThatThrownBy(() -> bucket.append(null)).isInstanceOf(IllegalArgumentException.class);

        Order mismatched = createStopOrder(1L, 60_500_00000000L, 50_000_00000000L, 100_00000000L);
        assertThatThrownBy(() -> bucket.append(mismatched))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("does not match bucket stopPrice");

        Order valid = createStopOrder(2L, 60_500_00000000L, STOP_PRICE, 100_00000000L);
        bucket.append(valid);

        assertThatThrownBy(() -> bucket.append(valid))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("already attached to a stop bucket");
    }

    @Test
    @DisplayName("remove unlinks head, middle, and tail correctly")
    void removeOrderVariants() {
        StopBucket bucket = new StopBucket(STOP_PRICE);
        Order o1 = createStopOrder(1L, 60_500_00000000L, STOP_PRICE, 100_00000000L);
        Order o2 = createStopOrder(2L, 60_600_00000000L, STOP_PRICE, 200_00000000L);
        Order o3 = createStopOrder(3L, 60_700_00000000L, STOP_PRICE, 300_00000000L);

        bucket.append(o1);
        bucket.append(o2);
        bucket.append(o3);

        // Remove middle
        bucket.remove(o2);
        assertThat(bucket.getOrderCount()).isEqualTo(2);
        assertThat(bucket.getTotalVolume()).isEqualTo(400_00000000L);
        assertThat(o1.next).isSameAs(o3);
        assertThat(o3.prev).isSameAs(o1);
        assertThat(o2.getParentStopBucket()).isNull();
        bucket.validateInvariants();

        // Remove head
        bucket.remove(o1);
        assertThat(bucket.getOrderCount()).isEqualTo(1);
        assertThat(bucket.getTotalVolume()).isEqualTo(300_00000000L);
        assertThat(bucket.getHead()).isSameAs(o3);
        assertThat(bucket.getTail()).isSameAs(o3);
        assertThat(o3.prev).isNull();
        bucket.validateInvariants();

        // Remove last (tail)
        bucket.remove(o3);
        assertThat(bucket.getOrderCount()).isEqualTo(0);
        assertThat(bucket.getTotalVolume()).isEqualTo(0L);
        assertThat(bucket.isEmpty()).isTrue();
        assertThat(bucket.getHead()).isNull();
        assertThat(bucket.getTail()).isNull();
        bucket.validateInvariants();

        // Removing non-member is a no-op
        bucket.remove(o1);
        bucket.remove(null);
    }

    @Test
    @DisplayName("pollFirst unlinks and returns orders in FIFO sequence")
    void pollFirstFifo() {
        StopBucket bucket = new StopBucket(STOP_PRICE);
        assertThat(bucket.pollFirst()).isNull();

        Order o1 = createStopOrder(1L, 60_500_00000000L, STOP_PRICE, 100_00000000L);
        Order o2 = createStopOrder(2L, 60_600_00000000L, STOP_PRICE, 200_00000000L);

        bucket.append(o1);
        bucket.append(o2);

        Order polled1 = bucket.pollFirst();
        assertThat(polled1).isSameAs(o1);
        assertThat(bucket.getOrderCount()).isEqualTo(1);
        assertThat(bucket.getTotalVolume()).isEqualTo(200_00000000L);
        assertThat(polled1.getParentStopBucket()).isNull();

        Order polled2 = bucket.pollFirst();
        assertThat(polled2).isSameAs(o2);
        assertThat(bucket.isEmpty()).isTrue();

        assertThat(bucket.pollFirst()).isNull();
    }
}
