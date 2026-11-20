package com.coreflows.campaign.infra.persistence;

import com.coreflows.campaign.infra.persistence.entity.ScoringEntities.KocScoreJpaEntity;
import com.coreflows.campaign.infra.persistence.entity.ScoringEntities.ScoringSettingsJpaEntity;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.Collection;
import java.util.List;
import java.util.UUID;

final class ScoringJpaRepositories {

    private ScoringJpaRepositories() {
    }

    interface ScoringSettingsJpaRepository extends JpaRepository<ScoringSettingsJpaEntity, UUID> {
    }

    interface KocScoreJpaRepository extends JpaRepository<KocScoreJpaEntity, UUID> {

        List<KocScoreJpaEntity> findByCampaignId(UUID campaignId);

        List<KocScoreJpaEntity> findByCampaignIdAndKocIdIn(UUID campaignId, Collection<UUID> kocIds);
    }
}
