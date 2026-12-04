BEGIN;

ALTER TABLE orders
    ADD COLUMN reference varchar(20) NOT NULL UNIQUE
        DEFAULT ('ORD-' || upper(right(replace(gen_random_uuid()::text, '-', ''), 16)));

COMMIT;
