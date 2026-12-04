BEGIN;

ALTER TABLE messages ADD COLUMN ticket_help_order_id bigint;

COMMIT;
