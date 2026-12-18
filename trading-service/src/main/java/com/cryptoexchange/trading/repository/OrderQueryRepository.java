package com.cryptoexchange.trading.repository;

import com.cryptoexchange.common.util.CursorUtils.DecodedCursor;
import com.cryptoexchange.trading.domain.OrderEntity;
import com.cryptoexchange.trading.dto.OrderListQuery;
import jakarta.persistence.EntityManager;
import jakarta.persistence.TypedQuery;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.springframework.stereotype.Repository;

/** Reads a bounded, owner-scoped page from the persisted order projection. */
@Repository
public class OrderQueryRepository {

    private final EntityManager entityManager;

    public OrderQueryRepository(EntityManager entityManager) {
        this.entityManager = entityManager;
    }

    public List<OrderEntity> findPage(UUID userId, OrderListQuery filters) {
        StringBuilder hql =
                new StringBuilder("SELECT o FROM OrderEntity o WHERE o.userId = :userId");
        Map<String, Object> parameters = new HashMap<>();
        parameters.put("userId", userId);
        if (filters.symbol() != null) {
            hql.append(" AND o.symbol = :symbol");
            parameters.put("symbol", filters.symbol());
        }
        if (!filters.statuses().isEmpty()) {
            hql.append(" AND o.status IN :statuses");
            parameters.put("statuses", filters.statuses());
        }
        DecodedCursor cursor = filters.cursor();
        if (cursor != null) {
            hql.append(" AND (o.createdAt, o.id) < (:cursorTime, :cursorId)");
            parameters.put("cursorTime", cursor.timestamp());
            parameters.put("cursorId", cursor.id());
        }
        hql.append(" ORDER BY o.createdAt DESC, o.id DESC");

        TypedQuery<OrderEntity> query =
                entityManager.createQuery(hql.toString(), OrderEntity.class);
        parameters.forEach(query::setParameter);
        return query.setMaxResults(filters.limit() + 1).getResultList();
    }

    public Optional<OrderEntity> findById(UUID orderId) {
        return Optional.ofNullable(entityManager.find(OrderEntity.class, orderId));
    }
}
