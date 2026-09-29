package com.cryptoexchange.trading.orderbook;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.cryptoexchange.common.enums.OrderSide;
import com.cryptoexchange.common.model.Symbol;
import com.cryptoexchange.common.util.FixedPoint;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;

class PriceBucketTest {

    private static final Symbol SYMBOL = Symbol.of("BTC_USDT");
    private static final long PRICE = 60_000 * FixedPoint.SCALE; // 60,000.00
    private PriceBucket bucket;

    @BeforeEach
    void setUp() {
        bucket = new PriceBucket(PRICE);
    }

    private Order createOrder(long orderId, long quantity, long timestamp) {
        return new Order(
                orderId,
                UUID.randomUUID(),
                UUID.randomUUID(),
                SYMBOL,
                OrderSide.BUY,
                PRICE,
                quantity,
                timestamp);
    }

    @Test
    @DisplayName("converts bucket to PriceLevelView correctly")
    void convertsToPriceLevelView() {
        bucket.append(createOrder(1L, FixedPoint.SCALE, 1000L));
        bucket.append(createOrder(2L, 2 * FixedPoint.SCALE, 2000L));

        PriceLevelView view = bucket.toPriceLevelView();
        assertThat(view.price()).isEqualTo(PRICE);
        assertThat(view.totalVolume()).isEqualTo(3 * FixedPoint.SCALE);
        assertThat(view.orderCount()).isEqualTo(2);
    }

    @Nested
    @DisplayName("append operations (FIFO)")
    class AppendTests {

        @Test
        @DisplayName("appends single order correctly setting head and tail")
        void appendsSingleOrder() {
            Order order = createOrder(1L, FixedPoint.SCALE, 1000L);
            bucket.append(order);

            assertThat(bucket.getHead()).isSameAs(order);
            assertThat(bucket.getTail()).isSameAs(order);
            assertThat(bucket.getOrderCount()).isEqualTo(1);
            assertThat(bucket.getTotalVolume()).isEqualTo(FixedPoint.SCALE);
            assertThat(bucket.isEmpty()).isFalse();
            assertThat(order.getParentBucket()).isSameAs(bucket);
        }

        @Test
        @DisplayName("appends multiple orders preserving FIFO arrival order")
        void appendsMultipleOrdersFIFO() {
            Order o1 = createOrder(1L, FixedPoint.SCALE, 1000L);
            Order o2 = createOrder(2L, 2 * FixedPoint.SCALE, 2000L);
            Order o3 = createOrder(3L, 3 * FixedPoint.SCALE, 3000L);

            bucket.append(o1);
            bucket.append(o2);
            bucket.append(o3);

            assertThat(bucket.getHead()).isSameAs(o1);
            assertThat(bucket.getTail()).isSameAs(o3);
            assertThat(bucket.getOrderCount()).isEqualTo(3);
            assertThat(bucket.getTotalVolume()).isEqualTo(6 * FixedPoint.SCALE);

            // Forward traversal
            assertThat(o1.prev).isNull();
            assertThat(o1.next).isSameAs(o2);
            assertThat(o2.prev).isSameAs(o1);
            assertThat(o2.next).isSameAs(o3);
            assertThat(o3.prev).isSameAs(o2);
            assertThat(o3.next).isNull();
        }

        @Test
        @DisplayName("rejects null order or mismatched price")
        void rejectsInvalidOrder() {
            assertThatThrownBy(() -> bucket.append(null))
                    .isInstanceOf(IllegalArgumentException.class);

            Order wrongPriceOrder =
                    new Order(
                            10L,
                            UUID.randomUUID(),
                            UUID.randomUUID(),
                            SYMBOL,
                            OrderSide.BUY,
                            50_000 * FixedPoint.SCALE,
                            FixedPoint.SCALE,
                            1000L);

            assertThatThrownBy(() -> bucket.append(wrongPriceOrder))
                    .isInstanceOf(IllegalArgumentException.class)
                    .hasMessageContaining("does not match bucket price");
        }
    }

    @Nested
    @DisplayName("remove operations (intrusive unlink)")
    class RemoveTests {

        @Test
        @DisplayName("unlinks middle order without breaking linked list integrity")
        void unlinksMiddleOrder() {
            Order o1 = createOrder(1L, FixedPoint.SCALE, 1000L);
            Order o2 = createOrder(2L, 2 * FixedPoint.SCALE, 2000L);
            Order o3 = createOrder(3L, 3 * FixedPoint.SCALE, 3000L);

            bucket.append(o1);
            bucket.append(o2);
            bucket.append(o3);

            bucket.remove(o2);

            assertThat(bucket.getOrderCount()).isEqualTo(2);
            assertThat(bucket.getTotalVolume()).isEqualTo(4 * FixedPoint.SCALE);
            assertThat(bucket.getHead()).isSameAs(o1);
            assertThat(bucket.getTail()).isSameAs(o3);

            assertThat(o1.next).isSameAs(o3);
            assertThat(o3.prev).isSameAs(o1);

            // Removed order is unlinked
            assertThat(o2.prev).isNull();
            assertThat(o2.next).isNull();
            assertThat(o2.getParentBucket()).isNull();
        }

        @Test
        @DisplayName("unlinks head order updating head pointer")
        void unlinksHeadOrder() {
            Order o1 = createOrder(1L, FixedPoint.SCALE, 1000L);
            Order o2 = createOrder(2L, 2 * FixedPoint.SCALE, 2000L);

            bucket.append(o1);
            bucket.append(o2);

            bucket.remove(o1);

            assertThat(bucket.getOrderCount()).isEqualTo(1);
            assertThat(bucket.getTotalVolume()).isEqualTo(2 * FixedPoint.SCALE);
            assertThat(bucket.getHead()).isSameAs(o2);
            assertThat(bucket.getTail()).isSameAs(o2);
            assertThat(o2.prev).isNull();
        }

        @Test
        @DisplayName("unlinks tail order updating tail pointer")
        void unlinksTailOrder() {
            Order o1 = createOrder(1L, FixedPoint.SCALE, 1000L);
            Order o2 = createOrder(2L, 2 * FixedPoint.SCALE, 2000L);

            bucket.append(o1);
            bucket.append(o2);

            bucket.remove(o2);

            assertThat(bucket.getOrderCount()).isEqualTo(1);
            assertThat(bucket.getTotalVolume()).isEqualTo(FixedPoint.SCALE);
            assertThat(bucket.getHead()).isSameAs(o1);
            assertThat(bucket.getTail()).isSameAs(o1);
            assertThat(o1.next).isNull();
        }

        @Test
        @DisplayName("unlinks the only order leaving empty bucket")
        void unlinksSoleOrderLeavingEmptyBucket() {
            Order o1 = createOrder(1L, FixedPoint.SCALE, 1000L);
            bucket.append(o1);

            bucket.remove(o1);

            assertThat(bucket.getOrderCount()).isEqualTo(0);
            assertThat(bucket.getTotalVolume()).isEqualTo(0L);
            assertThat(bucket.getHead()).isNull();
            assertThat(bucket.getTail()).isNull();
            assertThat(bucket.isEmpty()).isTrue();
        }
    }
}
