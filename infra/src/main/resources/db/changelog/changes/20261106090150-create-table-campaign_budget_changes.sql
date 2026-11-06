--liquibase formatted sql

--changeset PhamPhucThien:20261106090150-create-table-campaign_budget_changes
--comment: Log đổi ngân sách sau khi active (BR-1.4). Người/lúc đổi = created_by/created_at.
--preconditions onFail:MARK_RAN
--precondition-sql-check expectedResult:0 SELECT count(*) FROM information_schema.tables WHERE table_schema = current_schema() AND table_name = 'campaign_budget_changes'
CREATE TABLE campaign_budget_changes (
    id          uuid NOT NULL,
    campaign_id uuid NOT NULL,
    old_budget numeric(18,2),
    new_budget numeric(18,2) NOT NULL,
    reason     text NOT NULL,
    created_at  timestamptz NOT NULL DEFAULT now(),
    created_by  uuid,
    updated_at  timestamptz NOT NULL DEFAULT now(),
    updated_by  uuid,
    CONSTRAINT pk_campaign_budget_changes PRIMARY KEY (id),
    CONSTRAINT fk_campaign_budget_changes_campaign_id FOREIGN KEY (campaign_id) REFERENCES campaigns (id)
);
CREATE INDEX idx_campaign_budget_changes_campaign_id ON campaign_budget_changes (campaign_id);
--rollback DROP TABLE campaign_budget_changes;
