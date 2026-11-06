--liquibase formatted sql

--changeset PhamPhucThien:20261106090210-create-table-collaboration_workspaces
--comment: Workspace tự sinh khi KOC accept (BR-2.4, FR-08).
--preconditions onFail:MARK_RAN
--precondition-sql-check expectedResult:0 SELECT count(*) FROM information_schema.tables WHERE table_schema = current_schema() AND table_name = 'collaboration_workspaces'
CREATE TABLE collaboration_workspaces (
    id            uuid        NOT NULL,
    invitation_id uuid        NOT NULL,
    status        varchar(20) NOT NULL DEFAULT 'active',
    created_at  timestamptz NOT NULL DEFAULT now(),
    created_by  uuid,
    updated_at  timestamptz NOT NULL DEFAULT now(),
    updated_by  uuid,
    CONSTRAINT pk_collaboration_workspaces PRIMARY KEY (id),
    CONSTRAINT uk_collaboration_workspaces_invitation_id UNIQUE (invitation_id),
    CONSTRAINT fk_collaboration_workspaces_invitation_id FOREIGN KEY (invitation_id) REFERENCES invitations (id),
    CONSTRAINT ck_collaboration_workspaces_status CHECK (status IN ('active', 'closed', 'cancelled'))
);
--rollback DROP TABLE collaboration_workspaces;
