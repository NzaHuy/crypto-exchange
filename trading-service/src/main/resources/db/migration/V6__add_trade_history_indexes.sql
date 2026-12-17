CREATE INDEX idx_trades_buyer_history ON trades (buyer_user_id, executed_at DESC, id DESC);
CREATE INDEX idx_trades_seller_history ON trades (seller_user_id, executed_at DESC, id DESC);
