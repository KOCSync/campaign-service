--liquibase formatted sql

--changeset PhamPhucThien:20261106090140-create-table-campaign_milestones
--comment: Mốc thanh toán (BR-7.1) — payment-service tham chiếu milestone_id.
--preconditions onFail:MARK_RAN
--precondition-sql-check expectedResult:0 SELECT count(*) FROM information_schema.tables WHERE table_schema = current_schema() AND table_name = 'campaign_milestones'
CREATE TABLE campaign_milestones (
    id          uuid NOT NULL,
    campaign_id uuid NOT NULL,
    name           varchar(255) NOT NULL,
    due_date       date,
    weight_percent numeric(5,2),
    created_at  timestamptz NOT NULL DEFAULT now(),
    created_by  uuid,
    updated_at  timestamptz NOT NULL DEFAULT now(),
    updated_by  uuid,
    CONSTRAINT pk_campaign_milestones PRIMARY KEY (id),
    CONSTRAINT fk_campaign_milestones_campaign_id FOREIGN KEY (campaign_id) REFERENCES campaigns (id),
    CONSTRAINT ck_campaign_milestones_weight_percent CHECK (weight_percent IS NULL OR (weight_percent > 0 AND weight_percent <= 100))
);
CREATE INDEX idx_campaign_milestones_campaign_id ON campaign_milestones (campaign_id);
--rollback DROP TABLE campaign_milestones;
