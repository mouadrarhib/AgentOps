-- Apply to an existing AgentOps schema before deploying the approval-capable backend.
BEGIN;

CREATE TABLE agent_approvals (
    id uuid PRIMARY KEY,
    requested_by bigint NOT NULL REFERENCES users (id),
    conversation_id bigint NOT NULL REFERENCES conversations (id),
    reply_id bigint NOT NULL REFERENCES messages (id),
    action_type varchar(32) NOT NULL CHECK (action_type IN ('CREATE_TICKET', 'UPDATE_TICKET')),
    arguments varchar(512) NOT NULL CHECK (jsonb_typeof(arguments::jsonb) = 'object'),
    status varchar(32) NOT NULL CHECK (status IN ('PENDING', 'APPROVED', 'REJECTED', 'EXPIRED')),
    expires_at timestamptz NOT NULL,
    decided_at timestamptz,
    result_ticket_id bigint,
    CONSTRAINT uq_agent_approval_proposal UNIQUE (reply_id, action_type, arguments),
    CONSTRAINT ck_agent_approval_decision CHECK (
        (status = 'PENDING' AND decided_at IS NULL AND result_ticket_id IS NULL)
        OR (status = 'APPROVED' AND decided_at IS NOT NULL AND result_ticket_id IS NOT NULL)
        OR (status IN ('REJECTED', 'EXPIRED') AND decided_at IS NOT NULL AND result_ticket_id IS NULL)
    )
);

COMMIT;
