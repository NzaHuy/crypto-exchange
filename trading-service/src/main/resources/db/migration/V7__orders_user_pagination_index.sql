CREATE INDEX idx_orders_user_pagination ON orders(user_id, created_at DESC, id DESC);
DROP INDEX idx_orders_user_created;
