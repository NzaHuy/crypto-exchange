package com.cryptoexchange.gateway.ratelimit;

/** Domain actions subject to API Gateway rate limiting. */
public enum RateLimitAction {
    LOGIN("login"),
    REGISTER("register"),
    TWO_FACTOR("2fa"),
    TWO_FACTOR_DISABLE("2fa-disable"),
    ORDERS("orders"),
    GENERAL("general");

    private final String actionKey;

    RateLimitAction(String actionKey) {
        this.actionKey = actionKey;
    }

    /**
     * Returns the Redis key segment representing this action.
     *
     * @return action key segment
     */
    public String actionKey() {
        return actionKey;
    }
}
