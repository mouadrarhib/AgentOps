ALTER TABLE messages ADD COLUMN ticket_help_category varchar(32)
    CHECK (ticket_help_category IN ('ORDER', 'PAYMENT', 'DELIVERY', 'RETURN', 'OTHER'));
