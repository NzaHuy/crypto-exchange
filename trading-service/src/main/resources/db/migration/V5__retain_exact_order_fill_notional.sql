ALTER TABLE orders ADD COLUMN filled_price_notional NUMERIC(48,16) NOT NULL DEFAULT 0;

-- Historical quote amounts were rounded per fill. Recover the exact notional from trade prices.
WITH order_fills AS (
    SELECT buyer_order_id AS order_id, price * quantity AS notional FROM trades
    UNION ALL
    SELECT seller_order_id, price * quantity FROM trades
),
order_notionals AS (
    SELECT order_id, SUM(notional) AS notional FROM order_fills GROUP BY order_id
)
UPDATE orders o
SET filled_price_notional = n.notional,
    avg_price = ROUND(n.notional / NULLIF(o.filled_quantity, 0), 8)
FROM order_notionals n
WHERE o.id = n.order_id AND o.filled_quantity > 0;
