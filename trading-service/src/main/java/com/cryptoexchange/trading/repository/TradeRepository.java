package com.cryptoexchange.trading.repository;

import com.cryptoexchange.common.util.CursorUtils.DecodedCursor;
import com.cryptoexchange.trading.domain.TradeEntity;
import jakarta.persistence.EntityManager;
import java.time.ZoneOffset;
import java.util.List;
import java.util.UUID;
import org.hibernate.Session;
import org.hibernate.query.NativeQuery;
import org.springframework.stereotype.Repository;

/** Queries the trade projection for execution history. */
@Repository
public class TradeRepository {

    private static final String BEFORE_CURSOR = "AND (executed_at, id) < (:executedAt, :tradeId)";

    // Keep a row with identical participants in the buyer branch so mapping can report it once.
    private static final String ALL_SYMBOLS_SQL =
            """
            SELECT * FROM (
                (SELECT * FROM trades WHERE buyer_user_id = :userId %1$s
                 ORDER BY executed_at DESC, id DESC LIMIT :fetchSize)
                UNION ALL
                (SELECT * FROM trades WHERE seller_user_id = :userId AND buyer_user_id <> :userId %1$s
                 ORDER BY executed_at DESC, id DESC LIMIT :fetchSize)
            ) AS matches
            ORDER BY executed_at DESC, id DESC LIMIT :fetchSize
            """;

    private static final String FILTERED_SQL =
            """
            SELECT * FROM trades
            WHERE (buyer_user_id = :userId OR seller_user_id = :userId) AND symbol = :symbol %s
            ORDER BY executed_at DESC, id DESC LIMIT :fetchSize
            """;

    private final EntityManager entityManager;

    public TradeRepository(EntityManager entityManager) {
        this.entityManager = entityManager;
    }

    public List<TradeEntity> findHistory(
            UUID userId, String symbol, DecodedCursor cursor, int fetchSize) {
        String template = symbol == null ? ALL_SYMBOLS_SQL : FILTERED_SQL;
        String sql = template.formatted(cursor == null ? "" : BEFORE_CURSOR);
        NativeQuery<TradeEntity> query =
                entityManager
                        .unwrap(Session.class)
                        .createNativeQuery(sql, TradeEntity.class)
                        .setParameter("userId", userId)
                        .setParameter("fetchSize", fetchSize);
        if (symbol != null) {
            query.setParameter("symbol", symbol);
        }
        if (cursor != null) {
            query.setParameter("executedAt", cursor.timestamp().atOffset(ZoneOffset.UTC));
            query.setParameter("tradeId", cursor.id());
        }
        return query.getResultList();
    }
}
