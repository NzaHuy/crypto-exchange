-- Add W3C traceparent column to outbox_events for distributed trace propagation across outbox relay
ALTER TABLE outbox_events
    ADD COLUMN traceparent VARCHAR(128);
