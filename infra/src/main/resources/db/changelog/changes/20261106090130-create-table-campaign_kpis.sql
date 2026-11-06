--liquibase formatted sql

--changeset PhamPhucThien:20261106090130-create-table-campaign_kpis
--comment: KPI kỳ vọng (BR-1.1, BR-6.1).
--preconditions onFail:MARK_RAN
--precondition-sql-check expectedResult:0 SELECT count(*) FROM information_schema.tables WHERE table_schema = current_schema() AND table_name = 'campaign_kpis'
CREATE TABLE campaign_kpis (
    id          uuid NOT NULL,
    campaign_id uuid NOT NULL,
    kpi_name     varchar(100) NOT NULL,
    target_value numeric(18,4),
    created_at  timestamptz NOT NULL DEFAULT now(),
    created_by  uuid,
    updated_at  timestamptz NOT NULL DEFAULT now(),
    updated_by  uuid,
    CONSTRAINT pk_campaign_kpis PRIMARY KEY (id),
    CONSTRAINT fk_campaign_kpis_campaign_id FOREIGN KEY (campaign_id) REFERENCES campaigns (id)
);
CREATE INDEX idx_campaign_kpis_campaign_id ON campaign_kpis (campaign_id);
--rollback DROP TABLE campaign_kpis;
