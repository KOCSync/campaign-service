--liquibase formatted sql

--changeset PhamPhucThien:20261106090110-create-table-campaign_requirements
--comment: Yêu cầu nội dung — 1-1 với campaigns (BR-4.2).
--preconditions onFail:MARK_RAN
--precondition-sql-check expectedResult:0 SELECT count(*) FROM information_schema.tables WHERE table_schema = current_schema() AND table_name = 'campaign_requirements'
CREATE TABLE campaign_requirements (
    id          uuid NOT NULL,
    campaign_id uuid NOT NULL,
    mandatory_hashtags   varchar(1000),
    publication_schedule varchar(1000),
    brand_guidelines     text,
    created_at  timestamptz NOT NULL DEFAULT now(),
    created_by  uuid,
    updated_at  timestamptz NOT NULL DEFAULT now(),
    updated_by  uuid,
    CONSTRAINT pk_campaign_requirements PRIMARY KEY (id),
    CONSTRAINT fk_campaign_requirements_campaign_id FOREIGN KEY (campaign_id) REFERENCES campaigns (id),
    CONSTRAINT uk_campaign_requirements_campaign_id UNIQUE (campaign_id)
);
--rollback DROP TABLE campaign_requirements;
