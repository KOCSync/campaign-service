--liquibase formatted sql

--changeset PhamPhucThien:20261106090240-create-table-message_logs
--comment: Tin nhắn workspace — lưu vĩnh viễn, không xoá (BR-3.4).
--preconditions onFail:MARK_RAN
--precondition-sql-check expectedResult:0 SELECT count(*) FROM information_schema.tables WHERE table_schema = current_schema() AND table_name = 'message_logs'
CREATE TABLE message_logs (
    id           uuid        NOT NULL,
    workspace_id uuid        NOT NULL,
    sender_id    uuid        NOT NULL,
    message      text        NOT NULL,
    sent_at      timestamptz NOT NULL DEFAULT now(),
    created_at  timestamptz NOT NULL DEFAULT now(),
    created_by  uuid,
    updated_at  timestamptz NOT NULL DEFAULT now(),
    updated_by  uuid,
    CONSTRAINT pk_message_logs PRIMARY KEY (id),
    CONSTRAINT fk_message_logs_workspace_id FOREIGN KEY (workspace_id) REFERENCES collaboration_workspaces (id)
);
CREATE INDEX idx_message_logs_workspace_id_sent_at ON message_logs (workspace_id, sent_at);
COMMENT ON COLUMN message_logs.sender_id IS 'identity.users.id (không FK)';
--rollback DROP TABLE message_logs;
