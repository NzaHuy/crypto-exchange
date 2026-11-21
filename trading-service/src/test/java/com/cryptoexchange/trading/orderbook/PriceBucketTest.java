package com.cryptoexchange.trading.orderbook;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.cryptoexchange.common.enums.OrderSide;
import com.cryptoexchange.common.enums.OrderStatus;
import com.cryptoexchange.common.model.Symbol;
import com.cryptoexchange.common.util.FixedPoint;
import java.lang.reflect.Field;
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
        return createOrderWithUser(orderId, UUID.randomUUID(), quantity, timestamp);
    }

    private Order createOrderWithUser(long orderId, UUID userId, long quantity, long timestamp) {
        return new Order(
                orderId,
                UUID.randomUUID(),
                userId,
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
            bucket.validateInvariants();
        }

        @Test
        @DisplayName("ignores remove of null or order belonging to another bucket")
        void ignoresInvalidRemove() {
            Order o1 = createOrder(1L, FixedPoint.SCALE, 1000L);
            bucket.append(o1);

            // Null order
            bucket.remove(null);
            assertThat(bucket.getOrderCount()).isEqualTo(1);

            // Order from different bucket
            PriceBucket otherBucket = new PriceBucket(PRICE);
            Order o2 = createOrder(2L, FixedPoint.SCALE, 2000L);
            otherBucket.append(o2);

            bucket.remove(o2);
            assertThat(bucket.getOrderCount()).isEqualTo(1);
            assertThat(otherBucket.getOrderCount()).isEqualTo(1);
            bucket.validateInvariants();
            otherBucket.validateInvariants();
        }
    }

    @Nested
    @DisplayName("arithmetic overflow & boundary invariants")
    class InvariantAndBoundaryTests {

        @Test
        @DisplayName("rejects non-positive price for bucket constructor")
        void rejectsNonPositivePrice() {
            assertThatThrownBy(() -> new PriceBucket(0L))
                    .isInstanceOf(IllegalArgumentException.class)
                    .hasMessageContaining("price must be positive");

            assertThatThrownBy(() -> new PriceBucket(-100L))
                    .isInstanceOf(IllegalArgumentException.class)
                    .hasMessageContaining("price must be positive");
        }

        @Test
        @DisplayName("validates invariants on empty bucket")
        void validatesEmptyBucketInvariants() {
            assertThat(bucket.isEmpty()).isTrue();
            bucket.validateInvariants();
        }

        @Test
        @DisplayName(
                "pre-mutation overflow check throws ArithmeticException without corrupting bucket")
        void preMutationOverflowCheckPreventsCorruption() {
            Order hugeOrder = createOrder(1L, Long.MAX_VALUE - 50, 1000L);
            bucket.append(hugeOrder);
            bucket.validateInvariants();

            Order overflowingOrder = createOrder(2L, 51L, 2000L);

            assertThatThrownBy(() -> bucket.append(overflowingOrder))
                    .isInstanceOf(ArithmeticException.class);

            // Pre-mutation verification: overflowingOrder must NOT be attached
            assertThat(overflowingOrder.getParentBucket()).isNull();
            assertThat(overflowingOrder.prev).isNull();
            assertThat(overflowingOrder.next).isNull();

            // Bucket state remains untarnished
            assertThat(bucket.getOrderCount()).isEqualTo(1);
            assertThat(bucket.getTotalVolume()).isEqualTo(Long.MAX_VALUE - 50);
            assertThat(bucket.getHead()).isSameAs(hugeOrder);
            assertThat(bucket.getTail()).isSameAs(hugeOrder);
            bucket.validateInvariants();
        }

        @Test
        @DisplayName("supports 1 satoshi minimum quantity correctly")
        void supportsMinimumSatoshiQuantity() {
            Order minOrder = createOrder(1L, 1L, 1000L);
            bucket.append(minOrder);

            assertThat(bucket.getTotalVolume()).isEqualTo(1L);
            assertThat(bucket.toPriceLevelView().totalVolume()).isEqualTo(1L);
            bucket.validateInvariants();

            bucket.remove(minOrder);
            assertThat(bucket.getTotalVolume()).isEqualTo(0L);
            bucket.validateInvariants();
        }

        @Test
        @DisplayName("validateInvariants detects corrupted pointers and links")
        void validateInvariantsDetectsCorruptedPointers() {
            Order o1 = createOrder(1L, FixedPoint.SCALE, 1000L);
            Order o2 = createOrder(2L, FixedPoint.SCALE, 2000L);
            bucket.append(o1);
            bucket.append(o2);
            bucket.validateInvariants();

            // Corrupt head.prev
            o1.prev = o2;
            assertThatThrownBy(() -> bucket.validateInvariants())
                    .isInstanceOf(IllegalStateException.class)
                    .hasMessageContaining("Head order must have null prev");
            o1.prev = null;

            // Corrupt tail.next
            o2.next = o1;
            assertThatThrownBy(() -> bucket.validateInvariants())
                    .isInstanceOf(IllegalStateException.class)
                    .hasMessageContaining("Tail order must have null next");
            o2.next = null;

            // Corrupt prev link between o1 and o2
            o2.prev = null;
            assertThatThrownBy(() -> bucket.validateInvariants())
                    .isInstanceOf(IllegalStateException.class)
                    .hasMessageContaining("Corrupted prev pointer");
            o2.prev = o1;

            // Corrupt parentBucket pointer
            o2.parentBucket = new PriceBucket(PRICE);
            assertThatThrownBy(() -> bucket.validateInvariants())
                    .isInstanceOf(IllegalStateException.class)
                    .hasMessageContaining("invalid parentBucket pointer");
            o2.parentBucket = bucket;

            // Corrupt order price
            Order wrongPriceOrder =
                    new Order(
                            3L,
                            UUID.randomUUID(),
                            UUID.randomUUID(),
                            SYMBOL,
                            OrderSide.BUY,
                            50_000 * FixedPoint.SCALE,
                            FixedPoint.SCALE,
                            3000L);
            wrongPriceOrder.parentBucket = bucket;
            wrongPriceOrder.prev = o2;
            o2.next = wrongPriceOrder;
            bucket.tail = wrongPriceOrder;
            assertThatThrownBy(() -> bucket.validateInvariants())
                    .isInstanceOf(IllegalStateException.class)
                    .hasMessageContaining("does not match bucket price");
            o2.next = null;
            bucket.tail = o2;

            // Corrupt tail pointer to an unlinked order with null next
            Order unlinkedTail = createOrder(4L, FixedPoint.SCALE, 4000L);
            bucket.tail = unlinkedTail;
            assertThatThrownBy(() -> bucket.validateInvariants())
                    .isInstanceOf(IllegalStateException.class)
                    .hasMessageContaining("Traversed list tail does not match bucket tail");
            bucket.tail = o2;
            bucket.validateInvariants();
        }

        @Test
        @DisplayName("rejects removal resulting in negative volume")
        void rejectsNegativeVolumeOnRemoval() throws Exception {
            Order o1 = createOrder(1L, FixedPoint.SCALE, 1000L);
            bucket.append(o1);

            // Artificially corrupt totalVolume to be less than order quantity
            Field field = PriceBucket.class.getDeclaredField("totalVolume");
            field.setAccessible(true);
            field.setLong(bucket, FixedPoint.SCALE / 2);

            assertThatThrownBy(() -> bucket.remove(o1))
                    .isInstanceOf(IllegalStateException.class)
                    .hasMessageContaining("Bucket totalVolume cannot become negative");
        }

        @Test
        @DisplayName("rejects removal with accounting mismatch when orderCount is 0 but volume > 0")
        void rejectsAccountingMismatchOnEmptyBucketRemoval() throws Exception {
            Order o1 = createOrder(1L, FixedPoint.SCALE, 1000L);
            bucket.append(o1);

            // Corrupt totalVolume to be greater than order quantity
            Field volField = PriceBucket.class.getDeclaredField("totalVolume");
            volField.setAccessible(true);
            volField.setLong(bucket, 2 * FixedPoint.SCALE);

            assertThatThrownBy(() -> bucket.remove(o1))
                    .isInstanceOf(IllegalStateException.class)
                    .hasMessageContaining("Accounting mismatch");
        }

        @Test
        @DisplayName("validateInvariants catches negative counts, volumes, and count mismatches")
        void validateInvariantsCatchesMiscellaneousCorruptions() throws Exception {
            Field countField = PriceBucket.class.getDeclaredField("orderCount");
            countField.setAccessible(true);

            Field volField = PriceBucket.class.getDeclaredField("totalVolume");
            volField.setAccessible(true);

            // Negative order count
            countField.setInt(bucket, -1);
            assertThatThrownBy(() -> bucket.validateInvariants())
                    .isInstanceOf(IllegalStateException.class)
                    .hasMessageContaining("orderCount cannot be negative");
            countField.setInt(bucket, 0);

            // Negative total volume
            volField.setLong(bucket, -1L);
            assertThatThrownBy(() -> bucket.validateInvariants())
                    .isInstanceOf(IllegalStateException.class)
                    .hasMessageContaining("totalVolume cannot be negative");
            volField.setLong(bucket, 0L);

            // Empty bucket with non-zero volume
            volField.setLong(bucket, 100L);
            assertThatThrownBy(() -> bucket.validateInvariants())
                    .isInstanceOf(IllegalStateException.class)
                    .hasMessageContaining(
                            "Empty bucket must have null head/tail and 0 totalVolume");
            volField.setLong(bucket, 0L);

            // Add order, then corrupt orderCount vs traversed count
            Order o1 = createOrder(1L, FixedPoint.SCALE, 1000L);
            bucket.append(o1);

            countField.setInt(bucket, 2);
            assertThatThrownBy(() -> bucket.validateInvariants())
                    .isInstanceOf(IllegalStateException.class)
                    .hasMessageContaining("does not match orderCount");
            countField.setInt(bucket, 1);

            // Corrupt calculated volume vs totalVolume
            volField.setLong(bucket, 2 * FixedPoint.SCALE);
            assertThatThrownBy(() -> bucket.validateInvariants())
                    .isInstanceOf(IllegalStateException.class)
                    .hasMessageContaining("does not match totalVolume");
            volField.setLong(bucket, FixedPoint.SCALE);

            // Reset and verify clean
            bucket.validateInvariants();
        }
    }

    @Nested
    @DisplayName("reduce order volume (partial fill)")
    class ReduceOrderVolumeTests {

        @Test
        @DisplayName(
                "partial volume reduction updates remaining quantity and total volume in-place")
        void partialVolumeReductionUpdatesInPlace() {
            Order o1 = createOrder(1L, 2 * FixedPoint.SCALE, 1000L);
            Order o2 = createOrder(2L, 3 * FixedPoint.SCALE, 2000L);
            bucket.append(o1);
            bucket.append(o2);

            assertThat(bucket.getTotalVolume()).isEqualTo(5 * FixedPoint.SCALE);
            assertThat(bucket.getOrderCount()).isEqualTo(2);

            // Reduce o1 by 0.5 SCALE
            bucket.reduceOrderVolume(o1, FixedPoint.SCALE / 2);

            assertThat(o1.getRemainingQuantity())
                    .isEqualTo(FixedPoint.SCALE + FixedPoint.SCALE / 2);
            assertThat(o1.getFilledQuantity()).isEqualTo(FixedPoint.SCALE / 2);
            assertThat(o1.getStatus()).isEqualTo(OrderStatus.PARTIALLY_FILLED);
            assertThat(bucket.getTotalVolume())
                    .isEqualTo(4 * FixedPoint.SCALE + FixedPoint.SCALE / 2);
            assertThat(bucket.getOrderCount()).isEqualTo(2);
            assertThat(bucket.getHead()).isSameAs(o1);
            assertThat(bucket.getTail()).isSameAs(o2);
            assertThat(o1.next).isSameAs(o2);
            assertThat(o2.prev).isSameAs(o1);

            bucket.validateInvariants();
        }

        @Test
        @DisplayName("reduceOrderVolume throws on invalid arguments")
        void reduceOrderVolumeThrowsOnInvalidArguments() {
            Order o1 = createOrder(1L, FixedPoint.SCALE, 1000L);
            bucket.append(o1);

            // Null order
            assertThatThrownBy(() -> bucket.reduceOrderVolume(null, 100L))
                    .isInstanceOf(IllegalArgumentException.class)
                    .hasMessageContaining("order must not be null");

            // Order belonging to another bucket
            PriceBucket otherBucket = new PriceBucket(PRICE);
            Order o2 = createOrder(2L, FixedPoint.SCALE, 2000L);
            otherBucket.append(o2);
            assertThatThrownBy(() -> bucket.reduceOrderVolume(o2, 100L))
                    .isInstanceOf(IllegalArgumentException.class)
                    .hasMessageContaining("does not belong to this PriceBucket");

            // Zero or negative filledQuantity
            assertThatThrownBy(() -> bucket.reduceOrderVolume(o1, 0L))
                    .isInstanceOf(IllegalArgumentException.class)
                    .hasMessageContaining("must be strictly positive");
            assertThatThrownBy(() -> bucket.reduceOrderVolume(o1, -10L))
                    .isInstanceOf(IllegalArgumentException.class)
                    .hasMessageContaining("must be strictly positive");

            // filledQuantity >= remainingQuantity
            assertThatThrownBy(() -> bucket.reduceOrderVolume(o1, FixedPoint.SCALE))
                    .isInstanceOf(IllegalArgumentException.class)
                    .hasMessageContaining("strictly less than remainingQuantity");
            assertThatThrownBy(() -> bucket.reduceOrderVolume(o1, FixedPoint.SCALE + 1L))
                    .isInstanceOf(IllegalArgumentException.class)
                    .hasMessageContaining("strictly less than remainingQuantity");
        }
    }

    @Nested
    @DisplayName("calculate fillable volume")
    class CalculateFillableVolumeTests {

        @Test
        @DisplayName("empty bucket returns 0")
        void emptyBucketReturnsZero() {
            assertThat(bucket.calculateFillableVolume(FixedPoint.SCALE, UUID.randomUUID()))
                    .isEqualTo(0L);
        }

        @Test
        @DisplayName("zero or negative maxNeeded returns 0")
        void zeroOrNegativeMaxNeededReturnsZero() {
            bucket.append(createOrder(1L, FixedPoint.SCALE, 1000L));
            assertThat(bucket.calculateFillableVolume(0L, UUID.randomUUID())).isEqualTo(0L);
            assertThat(bucket.calculateFillableVolume(-100L, UUID.randomUUID())).isEqualTo(0L);
        }

        @Test
        @DisplayName("calculates fillable volume with short-circuit when needed satisfied")
        void calculatesFillableVolume() {
            bucket.append(createOrder(1L, 2 * FixedPoint.SCALE, 1000L));
            bucket.append(createOrder(2L, 3 * FixedPoint.SCALE, 2000L));

            // Request less than first order
            assertThat(bucket.calculateFillableVolume(FixedPoint.SCALE, null))
                    .isEqualTo(FixedPoint.SCALE);

            // Request exactly first order
            assertThat(bucket.calculateFillableVolume(2 * FixedPoint.SCALE, null))
                    .isEqualTo(2 * FixedPoint.SCALE);

            // Request across both orders
            assertThat(bucket.calculateFillableVolume(4 * FixedPoint.SCALE, null))
                    .isEqualTo(4 * FixedPoint.SCALE);

            // Request exceeding total volume returns total volume (5 BTC)
            assertThat(bucket.calculateFillableVolume(10 * FixedPoint.SCALE, null))
                    .isEqualTo(5 * FixedPoint.SCALE);
        }

        @Test
        @DisplayName("excludes orders from takerUserId for Self-Trade Prevention")
        void excludesTakerUserIdOrders() {
            UUID userA = UUID.randomUUID();
            UUID userB = UUID.randomUUID();

            bucket.append(createOrderWithUser(1L, userA, 2 * FixedPoint.SCALE, 1000L));
            bucket.append(createOrderWithUser(2L, userB, 3 * FixedPoint.SCALE, 2000L));

            // User A checking: only User B's 3 BTC counts
            assertThat(bucket.calculateFillableVolume(5 * FixedPoint.SCALE, userA))
                    .isEqualTo(3 * FixedPoint.SCALE);

            // User B checking: only User A's 2 BTC counts
            assertThat(bucket.calculateFillableVolume(5 * FixedPoint.SCALE, userB))
                    .isEqualTo(2 * FixedPoint.SCALE);

            // Neutral user checking: all 5 BTC counts
            assertThat(bucket.calculateFillableVolume(5 * FixedPoint.SCALE, UUID.randomUUID()))
                    .isEqualTo(5 * FixedPoint.SCALE);
        }
    }
}
