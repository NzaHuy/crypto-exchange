package com.cryptoexchange.trading.orderbook;

/**
 * Immutable view of an aggregated price level in the order book.
 *
 * @param price fixed-point price scaled to 10^8
 * @param totalVolume aggregate fixed-point volume scaled to 10^8
 * @param orderCount number of resting orders at this price level
 */
public record PriceLevelView(long price, long totalVolume, int orderCount) {

    public PriceLevelView {
        if (price <= 0) {
            throw new IllegalArgumentException("price must be positive");
        }
        if (totalVolume < 0) {
            throw new IllegalArgumentException("totalVolume must not be negative");
        }
        if (orderCount < 0) {
            throw new IllegalArgumentException("orderCount must not be negative");
        }
    }
}
