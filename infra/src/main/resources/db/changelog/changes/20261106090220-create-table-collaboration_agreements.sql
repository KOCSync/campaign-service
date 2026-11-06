--liquibase formatted sql

--changeset PhamPhucThien:20261106090220-create-table-collaboration_agreements
--comment: Điều khoản hợp tác — KOC chính thức tham gia khi có bản confirmed (BR-10.1/10.2).
--preconditions onFail:MARK_RAN
--precondition-sql-check expectedResult:0 SELECT count(*) FROM information_schema.tables WHERE table_schema = current_schema() AND table_name = 'collaboration_agreements'
CREATE TABLE collaboration_agreements (
    id            uuid        NOT NULL,
    workspace_id  uuid        NOT NULL,
    terms_version varchar(50) NOT NULL,
    status        varchar(20) NOT NULL DEFAULT 'pending',
    confirmed_at  timestamptz,
    created_at  timestamptz NOT NULL DEFAULT now(),
    created_by  uuid,
    updated_at  timestamptz NOT NULL DEFAULT now(),
    updated_by  uuid,
    CONSTRAINT pk_collaboration_agreements PRIMARY KEY (id),
    CONSTRAINT fk_collaboration_agreements_workspace_id FOREIGN KEY (workspace_id) REFERENCES collaboration_workspaces (id),
    CONSTRAINT ck_collaboration_agreements_status CHECK (status IN ('pending', 'confirmed', 'superseded'))
);
-- tại 1 thời điểm chỉ có 1 bản điều khoản còn hiệu lực (BR-10.2)
CREATE UNIQUE INDEX uk_collaboration_agreements_current ON collaboration_agreements (workspace_id)
    WHERE status IN ('pending', 'confirmed');
--rollback DROP TABLE collaboration_agreements;
