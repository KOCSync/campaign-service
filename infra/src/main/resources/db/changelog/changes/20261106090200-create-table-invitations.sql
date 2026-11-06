--liquibase formatted sql

--changeset PhamPhucThien:20261106090200-create-table-invitations
--comment: Lời mời KOC (BR-2.2 → 2.5). Hết hạn: status = expired.
--preconditions onFail:MARK_RAN
--precondition-sql-check expectedResult:0 SELECT count(*) FROM information_schema.tables WHERE table_schema = current_schema() AND table_name = 'invitations'
CREATE TABLE invitations (
    id                uuid        NOT NULL,
    campaign_id       uuid        NOT NULL,
    koc_id            uuid        NOT NULL,
    status            varchar(20) NOT NULL DEFAULT 'pending',
    sent_at           timestamptz NOT NULL DEFAULT now(),
    response_deadline timestamptz NOT NULL,
    responded_at      timestamptz,
    created_at  timestamptz NOT NULL DEFAULT now(),
    created_by  uuid,
    updated_at  timestamptz NOT NULL DEFAULT now(),
    updated_by  uuid,
    CONSTRAINT pk_invitations PRIMARY KEY (id),
    CONSTRAINT fk_invitations_campaign_id FOREIGN KEY (campaign_id) REFERENCES campaigns (id),
    CONSTRAINT ck_invitations_status CHECK (status IN ('pending', 'accepted', 'declined', 'expired'))
);
CREATE INDEX idx_invitations_campaign_id_status ON invitations (campaign_id, status);
CREATE INDEX idx_invitations_koc_id_status ON invitations (koc_id, status);
-- 1 KOC chỉ có tối đa 1 lời mời còn hiệu lực trong 1 campaign
CREATE UNIQUE INDEX uk_invitations_open_campaign_koc ON invitations (campaign_id, koc_id)
    WHERE status IN ('pending', 'accepted');
COMMENT ON COLUMN invitations.koc_id IS 'koc-service.koc_profiles.id (không FK)';
--rollback DROP TABLE invitations;
