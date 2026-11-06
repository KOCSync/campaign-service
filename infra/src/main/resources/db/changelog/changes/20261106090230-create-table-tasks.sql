--liquibase formatted sql

--changeset PhamPhucThien:20261106090230-create-table-tasks
--comment: Task trong workspace (BR-5.3 tự gắn overdue).
--preconditions onFail:MARK_RAN
--precondition-sql-check expectedResult:0 SELECT count(*) FROM information_schema.tables WHERE table_schema = current_schema() AND table_name = 'tasks'
CREATE TABLE tasks (
    id           uuid         NOT NULL,
    workspace_id uuid         NOT NULL,
    title        varchar(255) NOT NULL,
    description  text,
    deadline     timestamptz,
    status       varchar(20)  NOT NULL DEFAULT 'pending',
    created_at  timestamptz NOT NULL DEFAULT now(),
    created_by  uuid,
    updated_at  timestamptz NOT NULL DEFAULT now(),
    updated_by  uuid,
    CONSTRAINT pk_tasks PRIMARY KEY (id),
    CONSTRAINT fk_tasks_workspace_id FOREIGN KEY (workspace_id) REFERENCES collaboration_workspaces (id),
    CONSTRAINT ck_tasks_status CHECK (status IN ('pending', 'in_progress', 'submitted', 'done', 'overdue'))
);
CREATE INDEX idx_tasks_workspace_id ON tasks (workspace_id);
CREATE INDEX idx_tasks_status_deadline ON tasks (status, deadline);
--rollback DROP TABLE tasks;
