package com.cryptoexchange.trading.domain;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EntityListeners;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.Objects;
import java.util.UUID;
import org.springframework.data.annotation.CreatedDate;
import org.springframework.data.annotation.LastModifiedDate;
import org.springframework.data.jpa.domain.support.AuditingEntityListener;

/**
 * JPA entity representing a spot trading pair configuration mapped to trading_pairs. Adheres to
 * Zero-Lombok conventions per ADR 0013.
 */
@Entity
@Table(name = "trading_pairs")
@EntityListeners(AuditingEntityListener.class)
public class TradingPair {

    @Id
    @Column(name = "id", nullable = false, updatable = false)
    private UUID id;

    @Column(name = "symbol", nullable = false, unique = true, length = 20)
    private String symbol;

    @Column(name = "base_asset", nullable = false, length = 10)
    private String baseAsset;

    @Column(name = "quote_asset", nullable = false, length = 10)
    private String quoteAsset;

    @Enumerated(EnumType.STRING)
    @Column(name = "status", nullable = false, length = 20)
    private TradingPairStatus status;

    @Column(name = "price_precision", nullable = false)
    private int pricePrecision;

    @Column(name = "quantity_precision", nullable = false)
    private int quantityPrecision;

    @Column(name = "tick_size", nullable = false, precision = 24, scale = 8)
    private BigDecimal tickSize;

    @Column(name = "step_size", nullable = false, precision = 32, scale = 8)
    private BigDecimal stepSize;

    @Column(name = "min_quantity", nullable = false, precision = 32, scale = 8)
    private BigDecimal minQuantity;

    @Column(name = "max_quantity", precision = 32, scale = 8)
    private BigDecimal maxQuantity;

    @Column(name = "min_price", precision = 24, scale = 8)
    private BigDecimal minPrice;

    @Column(name = "max_price", precision = 24, scale = 8)
    private BigDecimal maxPrice;

    @Column(name = "min_notional", nullable = false, precision = 32, scale = 8)
    private BigDecimal minNotional;

    @Column(name = "maker_fee_rate", nullable = false, precision = 10, scale = 6)
    private BigDecimal makerFeeRate;

    @Column(name = "taker_fee_rate", nullable = false, precision = 10, scale = 6)
    private BigDecimal takerFeeRate;

    @CreatedDate
    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    @LastModifiedDate
    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    /** Protected no-argument constructor required by JPA. */
    protected TradingPair() {}

    /** Constructs a fully initialized TradingPair instance. */
    public TradingPair(
            UUID id,
            String symbol,
            String baseAsset,
            String quoteAsset,
            TradingPairStatus status,
            int pricePrecision,
            int quantityPrecision,
            BigDecimal tickSize,
            BigDecimal stepSize,
            BigDecimal minQuantity,
            BigDecimal maxQuantity,
            BigDecimal minPrice,
            BigDecimal maxPrice,
            BigDecimal minNotional,
            BigDecimal makerFeeRate,
            BigDecimal takerFeeRate,
            Instant createdAt,
            Instant updatedAt) {
        this.id = id;
        this.symbol = symbol;
        this.baseAsset = baseAsset;
        this.quoteAsset = quoteAsset;
        this.status = status;
        this.pricePrecision = pricePrecision;
        this.quantityPrecision = quantityPrecision;
        this.tickSize = tickSize;
        this.stepSize = stepSize;
        this.minQuantity = minQuantity;
        this.maxQuantity = maxQuantity;
        this.minPrice = minPrice;
        this.maxPrice = maxPrice;
        this.minNotional = minNotional;
        this.makerFeeRate = makerFeeRate;
        this.takerFeeRate = takerFeeRate;
        this.createdAt = createdAt;
        this.updatedAt = updatedAt;
    }

    public UUID getId() {
        return id;
    }

    public String getSymbol() {
        return symbol;
    }

    public String getDisplaySymbol() {
        return baseAsset + "/" + quoteAsset;
    }

    public String getBaseAsset() {
        return baseAsset;
    }

    public String getQuoteAsset() {
        return quoteAsset;
    }

    public TradingPairStatus getStatus() {
        return status;
    }

    public int getPricePrecision() {
        return pricePrecision;
    }

    public int getQuantityPrecision() {
        return quantityPrecision;
    }

    public BigDecimal getTickSize() {
        return tickSize;
    }

    public BigDecimal getStepSize() {
        return stepSize;
    }

    public BigDecimal getMinQuantity() {
        return minQuantity;
    }

    public BigDecimal getMaxQuantity() {
        return maxQuantity;
    }

    public BigDecimal getMinPrice() {
        return minPrice;
    }

    public BigDecimal getMaxPrice() {
        return maxPrice;
    }

    public BigDecimal getMinNotional() {
        return minNotional;
    }

    public BigDecimal getMakerFeeRate() {
        return makerFeeRate;
    }

    public BigDecimal getTakerFeeRate() {
        return takerFeeRate;
    }

    public Instant getCreatedAt() {
        return createdAt;
    }

    public Instant getUpdatedAt() {
        return updatedAt;
    }

    @Override
    public boolean equals(Object o) {
        if (this == o) {
            return true;
        }
        if (!(o instanceof TradingPair that)) {
            return false;
        }
        return id != null && Objects.equals(id, that.id);
    }

    @Override
    public int hashCode() {
        return getClass().hashCode();
    }
}
