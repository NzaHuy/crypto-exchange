package com.cryptoexchange.trading.dto;

import com.cryptoexchange.common.enums.ErrorCode;
import com.cryptoexchange.common.enums.OrderStatus;
import com.cryptoexchange.common.exception.BusinessException;
import com.cryptoexchange.common.exception.ResourceNotFoundException;
import com.cryptoexchange.common.util.CursorUtils;
import com.cryptoexchange.common.util.CursorUtils.DecodedCursor;
import com.cryptoexchange.trading.util.SymbolNormalizer;
import java.time.Instant;
import java.util.EnumSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import org.springframework.util.MultiValueMap;

/** Validated filters and page boundary for listing a user's orders. */
public record OrderListQuery(
        String symbol, Set<OrderStatus> statuses, DecodedCursor cursor, int limit) {

    private static final int DEFAULT_LIMIT = 20;
    private static final int MAX_LIMIT = 100;
    private static final int MAX_CURSOR_LENGTH = 128;
    private static final Instant MIN_POSTGRES_TIMESTAMP = Instant.parse("-4713-11-24T00:00:00Z");
    private static final Instant POSTGRES_TIMESTAMP_END = Instant.parse("+294277-01-01T00:00:00Z");

    public OrderListQuery {
        symbol = normalizeSymbol(symbol);
        statuses = Set.copyOf(statuses);
        if (limit < 1 || limit > MAX_LIMIT) {
            throw invalid("limit");
        }
        if (cursor != null) {
            validateBoundary(cursor);
        }
    }

    public static OrderListQuery from(MultiValueMap<String, String> parameters) {
        return new OrderListQuery(
                singleValue(parameters, "symbol"),
                parseStatuses(parameters.getOrDefault("status", List.of())),
                parseCursor(singleValue(parameters, "cursor")),
                parseLimit(singleValue(parameters, "limit")));
    }

    private static String singleValue(MultiValueMap<String, String> parameters, String name) {
        List<String> values = parameters.get(name);
        if (values == null) {
            return null;
        }
        if (values.size() != 1 || values.getFirst().isBlank()) {
            throw invalid(name);
        }
        return values.getFirst();
    }

    private static String normalizeSymbol(String value) {
        if (value == null) {
            return null;
        }
        try {
            return SymbolNormalizer.normalize(value);
        } catch (ResourceNotFoundException ex) {
            throw invalid("symbol");
        }
    }

    private static Set<OrderStatus> parseStatuses(List<String> values) {
        Set<OrderStatus> statuses = EnumSet.noneOf(OrderStatus.class);
        for (String value : values) {
            try {
                statuses.add(OrderStatus.valueOf(value.trim().toUpperCase(Locale.ROOT)));
            } catch (IllegalArgumentException ex) {
                throw invalid("status");
            }
        }
        return statuses;
    }

    private static int parseLimit(String value) {
        if (value == null) {
            return DEFAULT_LIMIT;
        }
        try {
            return Integer.parseInt(value);
        } catch (NumberFormatException ex) {
            throw invalid("limit");
        }
    }

    private static DecodedCursor parseCursor(String value) {
        if (value == null) {
            return null;
        }
        if (value.length() > MAX_CURSOR_LENGTH) {
            throw invalid("cursor");
        }
        DecodedCursor cursor;
        try {
            cursor = CursorUtils.decode(value);
        } catch (IllegalArgumentException ex) {
            throw invalid("cursor");
        }

        if (cursor.id() != null
                && !value.equals(CursorUtils.encode(cursor.timestamp(), cursor.id()))) {
            throw invalid("cursor");
        }
        return cursor;
    }

    private static void validateBoundary(DecodedCursor cursor) {
        Instant timestamp = cursor.timestamp();
        if (cursor.id() == null
                || timestamp == null
                || timestamp.getNano() % 1_000 != 0
                || timestamp.isBefore(MIN_POSTGRES_TIMESTAMP)
                || !timestamp.isBefore(POSTGRES_TIMESTAMP_END)) {
            throw invalid("cursor");
        }
    }

    private static BusinessException invalid(String parameter) {
        return new BusinessException(
                ErrorCode.INVALID_INPUT, "Invalid parameter value for: " + parameter);
    }
}
