--liquibase formatted sql

--changeset PhamPhucThien:20261106090120-create-table-campaign_content_formats
--comment: Định dạng nội dung được duyệt — cần >= 1 để sang ready_to_recruit (BR-1.3).
--preconditions onFail:MARK_RAN
--precondition-sql-check expectedResult:0 SELECT count(*) FROM information_schema.tables WHERE table_schema = current_schema() AND table_name = 'campaign_content_formats'
CREATE TABLE campaign_content_formats (
    id          uuid NOT NULL,
    campaign_id uuid NOT NULL,
    format varchar(50) NOT NULL,
    created_at  timestamptz NOT NULL DEFAULT now(),
    created_by  uuid,
    updated_at  timestamptz NOT NULL DEFAULT now(),
    updated_by  uuid,
    CONSTRAINT pk_campaign_content_formats PRIMARY KEY (id),
    CONSTRAINT fk_campaign_content_formats_campaign_id FOREIGN KEY (campaign_id) REFERENCES campaigns (id),
    CONSTRAINT uk_campaign_content_formats_campaign_format UNIQUE (campaign_id, format)
);
--rollback DROP TABLE campaign_content_formats;
