package com.cryptoexchange.trading.orderbook;

/**
 * Immutable point-in-time summary of an {@link OrderBook}'s resting depth and top-of-book prices
 * (in fixed-point 10^8 scale, or {@code 0} when a side is empty).
 *
 * @param bidLevels number of discrete resting bid price levels
 * @param askLevels number of discrete resting ask price levels
 * @param bestBid highest resting bid price in fixed-point 10^8 scale, or 0 if empty
 * @param bestAsk lowest resting ask price in fixed-point 10^8 scale, or 0 if empty
 */
public record OrderBookStats(int bidLevels, int askLevels, long bestBid, long bestAsk) {}
