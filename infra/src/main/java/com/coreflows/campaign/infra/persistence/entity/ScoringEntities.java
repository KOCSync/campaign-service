package com.coreflows.campaign.infra.persistence.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

/** Bảng chấm điểm KOC — schema: database-migration/changelog/campaign/. Map/List lưu dạng JSON text. */
public final class ScoringEntities {

    private ScoringEntities() {
    }

    @Entity(name = "CampaignScoringSettingsJpaEntity")
    @Table(name = "campaign_scoring_settings")
    @Getter
    @Setter
    @NoArgsConstructor(access = AccessLevel.PROTECTED)
    public static class ScoringSettingsJpaEntity extends AuditableJpaEntity {

        @Id
        @Column(name = "campaign_id")
        private UUID campaignId;

        /** JSON array, vd ["beauty"]. */
        @Column(name = "niches", length = 255)
        private String niches;

        /** JSON object, vd {"reach":25,"like_rate":0}. */
        @Column(name = "weights", length = 2000)
        private String weights;

        @Column(name = "missing_as_zero")
        private Boolean missingAsZero;

        public ScoringSettingsJpaEntity(UUID campaignId) {
            this.campaignId = campaignId;
        }
    }

    @Entity(name = "CampaignKocScoreJpaEntity")
    @Table(name = "campaign_koc_scores")
    @Getter
    @Setter
    @NoArgsConstructor(access = AccessLevel.PROTECTED)
    public static class KocScoreJpaEntity extends AuditableJpaEntity {

        @Id
        private UUID id;

        @Column(name = "campaign_id")
        private UUID campaignId;

        @Column(name = "koc_id")
        private UUID kocId;

        @Column(name = "score", precision = 6, scale = 2)
        private BigDecimal score;

        /** JSON object chỉ số → điểm đóng góp. */
        @Column(name = "contributions", length = 4000)
        private String contributions;

        @Column(name = "content_fit", precision = 6, scale = 2)
        private BigDecimal contentFit;

        @Column(name = "fraud_risk", precision = 6, scale = 4)
        private BigDecimal fraudRisk;

        /** JSON array. */
        @Column(name = "flags", length = 2000)
        private String flags;

        @Column(name = "computed_at")
        private Instant computedAt;

        public KocScoreJpaEntity(UUID id, UUID campaignId, UUID kocId) {
            this.id = id;
            this.campaignId = campaignId;
            this.kocId = kocId;
        }
    }
}
