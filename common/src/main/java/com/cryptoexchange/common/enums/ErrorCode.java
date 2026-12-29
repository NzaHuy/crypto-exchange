package com.cryptoexchange.common.enums;

/**
 * Standardized business error codes across all microservices, mapped to default HTTP status codes
 * and user-friendly messages for RFC 7807 problem details.
 */
public enum ErrorCode {
    // --- Common & System Errors ---
    INTERNAL_SERVER_ERROR(500, "An internal server error occurred"),
    INVALID_INPUT(400, "Invalid request input or validation failure"),
    RESOURCE_NOT_FOUND(404, "Requested resource not found"),
    DUPLICATE_RESOURCE(409, "Resource already exists"),
    CONCURRENT_MODIFICATION(409, "Concurrent balance modification conflict; please retry"),
    METHOD_NOT_ALLOWED(405, "HTTP method not allowed"),
    UNSUPPORTED_MEDIA_TYPE(415, "Unsupported media type"),
    RATE_LIMIT_EXCEEDED(429, "Rate limit exceeded"),
    SERVICE_UNAVAILABLE(503, "Service is temporarily unavailable"),

    // --- Auth & Security Errors ---
    UNAUTHORIZED(401, "Authentication required or invalid credentials"),
    FORBIDDEN(403, "Access denied"),
    INVALID_CREDENTIALS(401, "Invalid email or password"),
    TOKEN_EXPIRED(401, "Authentication token has expired"),
    TOKEN_INVALID(401, "Authentication token is invalid"),
    TWO_FACTOR_REQUIRED(401, "Two-factor authentication code required"),
    INVALID_2FA_CODE(400, "Invalid or expired two-factor authentication code"),
    TWO_FACTOR_NOT_ENABLED(400, "Two-factor authentication is not enabled"),
    USER_ALREADY_EXISTS(409, "User with this email or username already exists"),

    // --- Wallet & Balance Errors ---
    INSUFFICIENT_BALANCE(400, "Insufficient available balance for this operation"),
    WALLET_NOT_FOUND(404, "Wallet not found for user and asset"),
    INVALID_AMOUNT(400, "Amount must be positive and adhere to precision limits"),

    // --- Trading & Order Errors ---
    ORDER_NOT_FOUND(404, "Order not found"),
    TRADING_PAIR_NOT_FOUND(404, "Trading pair not found or inactive"),
    CIRCUIT_BREAKER_TRIGGERED(
            400, "Order price deviates beyond allowed reference price threshold (±10%)"),
    ORDER_ALREADY_TERMINATED(400, "Order is in terminal state and cannot be modified or cancelled"),
    INVALID_PRICE_TICK_SIZE(400, "Price does not conform to trading pair tick size"),
    INVALID_QUANTITY_STEP_SIZE(400, "Quantity does not conform to trading pair step size"),
    MARKET_CLOSED(400, "Trading pair market is currently halted");

    private final int httpStatus;
    private final String defaultMessage;

    ErrorCode(int httpStatus, String defaultMessage) {
        this.httpStatus = httpStatus;
        this.defaultMessage = defaultMessage;
    }

    public int getHttpStatus() {
        return httpStatus;
    }

    public String getDefaultMessage() {
        return defaultMessage;
    }
}
