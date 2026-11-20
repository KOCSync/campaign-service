package com.coreflows.campaign.infra.persistence;

import com.coreflows.campaign.core.application.port.out.ScoringPorts.ScoringRepositoryPort;
import com.coreflows.campaign.core.domain.model.KocScore;
import com.coreflows.campaign.core.domain.model.ScoringSettings;
import com.coreflows.campaign.infra.persistence.ScoringJpaRepositories.KocScoreJpaRepository;
import com.coreflows.campaign.infra.persistence.ScoringJpaRepositories.ScoringSettingsJpaRepository;
import com.coreflows.campaign.infra.persistence.entity.ScoringEntities.KocScoreJpaEntity;
import com.coreflows.campaign.infra.persistence.entity.ScoringEntities.ScoringSettingsJpaEntity;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;

@Component
@Transactional(readOnly = true)
public class ScoringPersistenceAdapter implements ScoringRepositoryPort {

    private static final TypeReference<List<String>> STRING_LIST = new TypeReference<>() { };
    private static final TypeReference<LinkedHashMap<String, BigDecimal>> DECIMAL_MAP = new TypeReference<>() { };

    private static final Comparator<KocScore> BY_SCORE_DESC = Comparator
            .comparing(KocScore::score, Comparator.nullsLast(Comparator.reverseOrder()))
            .thenComparing(KocScore::kocId);

    private final ScoringSettingsJpaRepository settingsRepo;
    private final KocScoreJpaRepository scoreRepo;
    private final ObjectMapper json;

    ScoringPersistenceAdapter(ScoringSettingsJpaRepository settingsRepo, KocScoreJpaRepository scoreRepo,
                              ObjectMapper json) {
        this.settingsRepo = settingsRepo;
        this.scoreRepo = scoreRepo;
        this.json = json;
    }

    @Override
    public Optional<ScoringSettings> findSettings(UUID campaignId) {
        return settingsRepo.findById(campaignId).map(this::toDomain);
    }

    @Override
    @Transactional
    public ScoringSettings saveSettings(ScoringSettings s) {
        ScoringSettingsJpaEntity e = settingsRepo.findById(s.campaignId())
                .orElseGet(() -> new ScoringSettingsJpaEntity(s.campaignId()));
        e.setNiches(write(s.niches()));
        e.setWeights(write(s.weights()));
        e.setMissingAsZero(s.missingAsZero());
        return toDomain(settingsRepo.saveAndFlush(e));
    }

    @Override
    public List<KocScore> findScores(UUID campaignId) {
        return scoreRepo.findByCampaignId(campaignId).stream()
                .map(this::toDomain)
                .sorted(BY_SCORE_DESC)
                .toList();
    }

    @Override
    @Transactional
    public void upsertScores(UUID campaignId, List<KocScore> scores) {
        if (scores.isEmpty()) {
            return;
        }
        Map<UUID, KocScoreJpaEntity> existing = scoreRepo
                .findByCampaignIdAndKocIdIn(campaignId, scores.stream().map(KocScore::kocId).toList())
                .stream().collect(Collectors.toMap(KocScoreJpaEntity::getKocId, Function.identity(), (a, b) -> a));
        for (KocScore s : scores) {
            KocScoreJpaEntity e = existing.getOrDefault(s.kocId(),
                    new KocScoreJpaEntity(UUID.randomUUID(), campaignId, s.kocId()));
            e.setScore(s.score());
            e.setContributions(write(s.contributions()));
            e.setContentFit(s.contentFit());
            e.setFraudRisk(s.fraudRisk());
            e.setFlags(write(s.flags()));
            e.setComputedAt(s.computedAt());
            scoreRepo.save(e);
        }
    }

    // ------------------------------------------------------------------------------------------

    private ScoringSettings toDomain(ScoringSettingsJpaEntity e) {
        return new ScoringSettings(e.getCampaignId(), read(e.getNiches(), STRING_LIST),
                read(e.getWeights(), DECIMAL_MAP), Boolean.TRUE.equals(e.getMissingAsZero()), e.toAuditInfo());
    }

    private KocScore toDomain(KocScoreJpaEntity e) {
        return new KocScore(e.getCampaignId(), e.getKocId(), e.getScore(), read(e.getContributions(), DECIMAL_MAP),
                e.getContentFit(), e.getFraudRisk(), read(e.getFlags(), STRING_LIST), e.getComputedAt());
    }

    private String write(Object value) {
        try {
            return json.writeValueAsString(value);
        } catch (JsonProcessingException ex) {
            throw new IllegalStateException("Không ghi được JSON", ex);
        }
    }

    private <T> T read(String value, TypeReference<T> type) {
        if (value == null || value.isBlank()) {
            return null;
        }
        try {
            return json.readValue(value, type);
        } catch (JsonProcessingException ex) {
            throw new IllegalStateException("JSON trong DB không hợp lệ", ex);
        }
    }
}
