--liquibase formatted sql

--changeset PhamPhucThien:20261106090100-create-table-campaigns
--comment: Campaign (BR-1.x, FR-03). Tenant = business_id.
--preconditions onFail:MARK_RAN
--precondition-sql-check expectedResult:0 SELECT count(*) FROM information_schema.tables WHERE table_schema = current_schema() AND table_name = 'campaigns'
CREATE TABLE campaigns (
    id               uuid          NOT NULL,
    business_id      uuid          NOT NULL,
    payment_model    varchar(20),
    name             varchar(255)  NOT NULL,
    objective        text,
    budget           numeric(18,2),
    required_koc_qty integer,
    status           varchar(20)   NOT NULL DEFAULT 'draft',
    start_date       date,
    end_date         date,
    created_at  timestamptz NOT NULL DEFAULT now(),
    created_by  uuid,
    updated_at  timestamptz NOT NULL DEFAULT now(),
    updated_by  uuid,
    CONSTRAINT pk_campaigns PRIMARY KEY (id),
    CONSTRAINT ck_campaigns_status CHECK (status IN ('draft', 'ready_to_recruit', 'active', 'completed', 'cancelled')),
    CONSTRAINT ck_campaigns_payment_model CHECK (payment_model IS NULL OR payment_model IN ('fixed', 'kpi_bonus', 'commission', 'penalty')),
    CONSTRAINT ck_campaigns_budget CHECK (budget IS NULL OR budget >= 0),
    CONSTRAINT ck_campaigns_required_koc_qty CHECK (required_koc_qty IS NULL OR required_koc_qty > 0),
    CONSTRAINT ck_campaigns_dates CHECK (start_date IS NULL OR end_date IS NULL OR end_date >= start_date)
);
CREATE INDEX idx_campaigns_business_id_status ON campaigns (business_id, status);
COMMENT ON COLUMN campaigns.business_id IS 'business-service.business_profiles.id — tenant (không FK)';
COMMENT ON COLUMN campaigns.created_by IS 'identity.users.id, null = system';
COMMENT ON COLUMN campaigns.updated_by IS 'identity.users.id, null = system';
--rollback DROP TABLE campaigns;
