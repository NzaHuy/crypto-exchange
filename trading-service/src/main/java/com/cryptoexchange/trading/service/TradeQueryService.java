package com.cryptoexchange.trading.service;

import com.cryptoexchange.common.enums.ErrorCode;
import com.cryptoexchange.common.exception.BusinessException;
import com.cryptoexchange.common.exception.ResourceNotFoundException;
import com.cryptoexchange.common.response.ApiResponse;
import com.cryptoexchange.common.response.PaginationMeta;
import com.cryptoexchange.common.util.CursorUtils;
import com.cryptoexchange.common.util.CursorUtils.DecodedCursor;
import com.cryptoexchange.trading.domain.TradeEntity;
import com.cryptoexchange.trading.dto.TradeResponse;
import com.cryptoexchange.trading.repository.TradeRepository;
import com.cryptoexchange.trading.util.SymbolNormalizer;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class TradeQueryService {

    private static final int DEFAULT_LIMIT = 20;
    private static final int MAX_LIMIT = 100;
    private static final int MAX_CURSOR_LENGTH = 128;
    // Finite bounds of the PostgreSQL timestamptz type in UTC.
    private static final Instant MIN_TIMESTAMP = Instant.parse("-4713-11-24T00:00:00Z");
    private static final Instant END_TIMESTAMP = Instant.parse("+294277-01-01T00:00:00Z");

    private final TradeRepository tradeRepository;

    public TradeQueryService(TradeRepository tradeRepository) {
        this.tradeRepository = tradeRepository;
    }

    @Transactional(readOnly = true)
    public ApiResponse<List<TradeResponse>> getHistory(
            UUID userId, String rawSymbol, String rawCursor, String rawLimit) {
        int limit = parseLimit(rawLimit);
        String symbol = normalizeSymbol(rawSymbol);
        DecodedCursor cursor = parseCursor(rawCursor);

        List<TradeEntity> rows = tradeRepository.findHistory(userId, symbol, cursor, limit + 1);
        boolean hasMore = rows.size() > limit;
        List<TradeEntity> page = hasMore ? rows.subList(0, limit) : rows;
        String nextCursor = null;
        if (hasMore) {
            TradeEntity last = page.getLast();
            nextCursor = CursorUtils.encode(last.getExecutedAt(), last.getId());
        }

        List<TradeResponse> data =
                page.stream().map(trade -> TradeResponse.from(trade, userId)).toList();
        return ApiResponse.ok(data, new PaginationMeta(nextCursor, hasMore));
    }

    private static int parseLimit(String rawLimit) {
        if (rawLimit == null) {
            return DEFAULT_LIMIT;
        }
        try {
            int limit = Integer.parseInt(rawLimit);
            if (limit >= 1 && limit <= MAX_LIMIT) {
                return limit;
            }
        } catch (NumberFormatException ex) {
            throw invalidLimit();
        }
        throw invalidLimit();
    }

    private static BusinessException invalidLimit() {
        return new BusinessException(
                ErrorCode.INVALID_INPUT, "Limit must be an integer between 1 and 100");
    }

    private static String normalizeSymbol(String rawSymbol) {
        if (rawSymbol == null) {
            return null;
        }
        try {
            return SymbolNormalizer.normalize(rawSymbol);
        } catch (ResourceNotFoundException ex) {
            throw new BusinessException(ErrorCode.INVALID_INPUT, "Invalid symbol");
        }
    }

    private static DecodedCursor parseCursor(String rawCursor) {
        if (rawCursor == null) {
            return null;
        }
        if (rawCursor.length() > MAX_CURSOR_LENGTH) {
            throw invalidCursor();
        }

        DecodedCursor decoded;
        try {
            decoded = CursorUtils.decode(rawCursor);
        } catch (IllegalArgumentException ex) {
            throw invalidCursor();
        }
        if (decoded == null || decoded.id() == null) {
            throw invalidCursor();
        }
        Instant timestamp = decoded.timestamp();
        if (timestamp.isBefore(MIN_TIMESTAMP)
                || !timestamp.isBefore(END_TIMESTAMP)
                || timestamp.getNano() % 1_000 != 0
                || !rawCursor.equals(CursorUtils.encode(timestamp, decoded.id()))) {
            throw invalidCursor();
        }
        return decoded;
    }

    private static BusinessException invalidCursor() {
        return new BusinessException(ErrorCode.INVALID_INPUT, "Invalid pagination cursor");
    }
}
