package com.coreflows.campaign.core.application.service;

import com.coreflows.campaign.core.application.port.in.Actor;
import com.coreflows.campaign.core.application.port.in.PageQuery;
import com.coreflows.campaign.core.application.port.in.PageResult;
import com.coreflows.campaign.core.application.port.in.ScoringUseCase.ScoreBoard;
import com.coreflows.campaign.core.application.port.in.ScoringUseCase.ScoreStatus;
import com.coreflows.campaign.core.application.port.in.ScoringUseCase.SettingsCommand;
import com.coreflows.campaign.core.application.port.out.Repositories.CampaignRepositoryPort;
import com.coreflows.campaign.core.application.port.out.Repositories.InvitationRepositoryPort;
import com.coreflows.campaign.core.application.port.out.ScoringPorts.AiScoringPort;
import com.coreflows.campaign.core.application.port.out.ScoringPorts.ScoringRepositoryPort;
import com.coreflows.campaign.core.application.port.out.TransactionPort;
import com.coreflows.campaign.core.domain.exception.DomainRuleViolationException;
import com.coreflows.campaign.core.domain.exception.OperationNotPermittedException;
import com.coreflows.campaign.core.domain.model.Campaign;
import com.coreflows.campaign.core.domain.model.CampaignChildren.BudgetChange;
import com.coreflows.campaign.core.domain.model.CampaignDetails;
import com.coreflows.campaign.core.domain.model.CampaignStatus;
import com.coreflows.campaign.core.domain.model.Invitation;
import com.coreflows.campaign.core.domain.model.InvitationStatus;
import com.coreflows.campaign.core.domain.model.KocScore;
import com.coreflows.campaign.core.domain.model.PaymentModel;
import com.coreflows.campaign.core.domain.model.ScoringSettings;
import com.coreflows.campaign.core.domain.model.UserRole;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class ScoringServiceTest {

    private static final Instant NOW = Instant.parse("2026-11-20T08:00:00Z");

    private final UUID businessId = UUID.randomUUID();
    private final Campaign campaign = Campaign.draft(businessId, "CPNTEST", new CampaignDetails("Kem chống nắng", "Bán hàng",
            new BigDecimal("50000000"), 5, PaymentModel.FIXED, LocalDate.of(2026, 12, 1), LocalDate.of(2026, 12, 31), List.of("tiktok")));
    private final Actor owner = new Actor(UUID.randomUUID(), UserRole.BUSINESS, businessId, null);
    private final Actor otherBusiness = new Actor(UUID.randomUUID(), UserRole.BUSINESS, UUID.randomUUID(), null);
    private final Actor admin = new Actor(UUID.randomUUID(), UserRole.ADMIN, null, null);

    private final FakeInvitations invitations = new FakeInvitations();
    private final FakeScoring store = new FakeScoring();
    private final FakeAi ai = new FakeAi();
    private final ScoringService service = new ScoringService(new FakeCampaigns(campaign), invitations, store, ai,
            new DirectTx(), Clock.fixed(NOW, ZoneOffset.UTC));

    @Test
    void settingsDefaultUntilBusinessSaves() {
        ScoringSettings s = service.getSettings(owner, campaign.getId());
        assertThat(s.audit()).isNull();
        assertThat(s.weights()).containsKeys("reach", "conversion_rate").doesNotContainKey("content_fit");

        service.updateSettings(owner, campaign.getId(),
                new SettingsCommand(List.of("beauty"), weights("like_rate", 0, "conversion_rate", 45, "content_fit", 20), true));
        ScoringSettings saved = service.getSettings(admin, campaign.getId());
        assertThat(saved.niches()).containsExactly("beauty");
        assertThat(saved.weights()).containsEntry("like_rate", BigDecimal.ZERO);
        assertThat(saved.weights().get("content_fit").toPlainString()).isEqualTo("20");
        assertThat(saved.weights().get("conversion_rate").scale()).isZero();
        assertThat(saved.missingAsZero()).isTrue();
    }

    @Test
    void settingsValidation() {
        UUID id = campaign.getId();
        assertThatThrownBy(() -> service.updateSettings(owner, id,
                new SettingsCommand(List.of(), weights("content_fit", 10), false)))
                .isInstanceOf(DomainRuleViolationException.class).hasMessageContaining("ngách");
        assertThatThrownBy(() -> service.updateSettings(owner, id,
                new SettingsCommand(List.of("beauty", "tech", "food"), weights("reach", 10), false)))
                .isInstanceOf(DomainRuleViolationException.class);
        assertThatThrownBy(() -> service.updateSettings(owner, id,
                new SettingsCommand(List.of(), weights("reach", 0, "like_rate", 0), false)))
                .isInstanceOf(DomainRuleViolationException.class).hasMessageContaining("> 0");
        assertThatThrownBy(() -> service.updateSettings(owner, id,
                new SettingsCommand(List.of(), weights("followers", 10), false)))
                .isInstanceOf(DomainRuleViolationException.class);
        assertThatThrownBy(() -> service.updateSettings(owner, id,
                new SettingsCommand(List.of(), weights("reach", 101), false)))
                .isInstanceOf(DomainRuleViolationException.class);
        assertThatThrownBy(() -> service.updateSettings(otherBusiness, id,
                new SettingsCommand(List.of(), weights("reach", 10), false)))
                .isInstanceOf(OperationNotPermittedException.class);
    }

    @Test
    void computeDefaultsToInvitedKocsSavesAndSortsScores() {
        UUID kocA = UUID.randomUUID();
        UUID kocB = UUID.randomUUID();
        invitations.add(campaign.getId(), kocA);
        invitations.add(campaign.getId(), kocB);
        invitations.add(campaign.getId(), kocA); // mời lại → không gửi trùng
        ai.result = List.of(
                new AiScoringPort.AiKocScore(kocA, new BigDecimal("41.4"), Map.of("+reach", BigDecimal.TEN), null,
                        new BigDecimal("0.05"), List.of()),
                new AiScoringPort.AiKocScore(kocB, new BigDecimal("82.5"), Map.of(), new BigDecimal("65"),
                        new BigDecimal("0.01"), List.of()),
                new AiScoringPort.AiKocScore(UUID.randomUUID(), new BigDecimal("99"), Map.of(), null, null, List.of()));

        ScoreBoard board = service.computeScores(owner, campaign.getId(), null);

        assertThat(ai.lastRequest.kocIds()).containsExactly(kocA, kocB);
        assertThat(ai.lastRequest.weights()).containsKey("reach");
        assertThat(board.status()).isEqualTo(ScoreStatus.OK);
        assertThat(board.computedAt()).isEqualTo(NOW);
        assertThat(board.scores()).extracting(KocScore::kocId).containsExactly(kocB, kocA); // KOC lạ bị bỏ
        assertThat(service.getScores(admin, campaign.getId()).scores()).hasSize(2);
    }

    @Test
    void aiDownReturnsPreviousScores() {
        UUID koc = UUID.randomUUID();
        ai.result = List.of(new AiScoringPort.AiKocScore(koc, BigDecimal.ONE, Map.of(), null, null, List.of()));
        service.computeScores(owner, campaign.getId(), List.of(koc));

        ai.down = true;
        ScoreBoard board = service.computeScores(owner, campaign.getId(), List.of(koc));
        assertThat(board.status()).isEqualTo(ScoreStatus.AI_UNAVAILABLE);
        assertThat(board.scores()).hasSize(1);
    }

    @Test
    void notConfiguredAndEmptyAndPermissions() {
        ScoringService off = new ScoringService(new FakeCampaigns(campaign), invitations, store,
                AiScoringPort.NOT_CONFIGURED, new DirectTx(), Clock.fixed(NOW, ZoneOffset.UTC));
        assertThat(off.computeScores(owner, campaign.getId(), List.of(UUID.randomUUID())).status())
                .isEqualTo(ScoreStatus.AI_NOT_CONFIGURED);

        assertThat(service.computeScores(owner, campaign.getId(), List.of()).status())
                .isEqualTo(ScoreStatus.NOT_COMPUTED);
        assertThat(ai.lastRequest).isNull();

        assertThatThrownBy(() -> service.computeScores(otherBusiness, campaign.getId(), List.of(UUID.randomUUID())))
                .isInstanceOf(OperationNotPermittedException.class);
        assertThatThrownBy(() -> service.computeScores(admin, campaign.getId(), List.of(UUID.randomUUID())))
                .isInstanceOf(OperationNotPermittedException.class);
        assertThatThrownBy(() -> service.getScores(otherBusiness, campaign.getId()))
                .isInstanceOf(OperationNotPermittedException.class);

        List<UUID> tooMany = new ArrayList<>();
        for (int i = 0; i < 501; i++) tooMany.add(UUID.randomUUID());
        assertThatThrownBy(() -> service.computeScores(owner, campaign.getId(), tooMany))
                .isInstanceOf(DomainRuleViolationException.class);
    }

    // ------------------------------------------------------------------------------------------

    private static Map<String, BigDecimal> weights(Object... kv) {
        Map<String, BigDecimal> m = new LinkedHashMap<>();
        for (int i = 0; i < kv.length; i += 2) {
            m.put((String) kv[i], BigDecimal.valueOf(((Number) kv[i + 1]).longValue()));
        }
        return m;
    }

    private static final class DirectTx implements TransactionPort {
        @Override
        public <T> T inTransaction(java.util.function.Supplier<T> work) {
            return work.get();
        }
    }

    private static final class FakeAi implements AiScoringPort {
        List<AiKocScore> result = List.of();
        ScoreRequest lastRequest;
        boolean down;

        @Override
        public boolean isConfigured() {
            return true;
        }

        @Override
        public List<AiKocScore> score(ScoreRequest request) {
            lastRequest = request;
            if (down) throw new AiScoringUnavailableException("down", null);
            return result;
        }
    }

    private static final class FakeScoring implements ScoringRepositoryPort {
        final Map<UUID, ScoringSettings> settings = new HashMap<>();
        final Map<UUID, Map<UUID, KocScore>> scores = new HashMap<>();

        @Override
        public Optional<ScoringSettings> findSettings(UUID campaignId) {
            return Optional.ofNullable(settings.get(campaignId));
        }

        @Override
        public ScoringSettings saveSettings(ScoringSettings s) {
            ScoringSettings saved = new ScoringSettings(s.campaignId(), s.niches(), s.weights(), s.missingAsZero(),
                    new com.coreflows.campaign.core.domain.model.AuditInfo(NOW, null, NOW, null));
            settings.put(s.campaignId(), saved);
            return saved;
        }

        @Override
        public List<KocScore> findScores(UUID campaignId) {
            return scores.getOrDefault(campaignId, Map.of()).values().stream()
                    .sorted(Comparator.comparing(KocScore::score, Comparator.nullsLast(Comparator.reverseOrder())))
                    .toList();
        }

        @Override
        public void upsertScores(UUID campaignId, List<KocScore> list) {
            list.forEach(s -> scores.computeIfAbsent(campaignId, k -> new LinkedHashMap<>()).put(s.kocId(), s));
        }
    }

    private static final class FakeInvitations implements InvitationRepositoryPort {
        final List<Invitation> all = new ArrayList<>();

        void add(UUID campaignId, UUID kocId) {
            all.add(Invitation.send(campaignId, kocId, 100_000L, NOW.plus(Duration.ofDays(2)), NOW));
        }

        @Override
        public Optional<Invitation> findById(UUID id) {
            return all.stream().filter(i -> i.getId().equals(id)).findFirst();
        }

        @Override
        public List<Invitation> findByCampaignId(UUID campaignId) {
            return all.stream().filter(i -> i.getCampaignId().equals(campaignId)).toList();
        }

        @Override
        public PageResult<Invitation> findByKocId(UUID kocId, InvitationStatus status, PageQuery page) {
            throw new UnsupportedOperationException();
        }

        @Override
        public long countByCampaignIdAndStatus(UUID campaignId, InvitationStatus status) {
            return 0;
        }

        @Override
        public Map<UUID, Long> countAcceptedByCampaignIds(Collection<UUID> campaignIds) {
            return Map.of();
        }

        @Override
        public boolean existsOpen(UUID campaignId, UUID kocId) {
            return false;
        }

        @Override
        public List<Invitation> findPendingWithDeadlineBefore(Instant now) {
            return List.of();
        }

        @Override
        public Invitation save(Invitation invitation) {
            all.add(invitation);
            return invitation;
        }
    }

    private static final class FakeCampaigns implements CampaignRepositoryPort {
        private final Campaign campaign;

        FakeCampaigns(Campaign campaign) {
            this.campaign = campaign;
        }

        @Override
        public Optional<Campaign> findById(UUID id) {
            return campaign.getId().equals(id) ? Optional.of(campaign) : Optional.empty();
        }

        @Override
        public Optional<Campaign> findByIdForUpdate(UUID id) {
            return findById(id);
        }

        @Override
        public PageResult<Campaign> search(UUID businessId, CampaignStatus status, PageQuery page) {
            throw new UnsupportedOperationException();
        }

        @Override
        public List<Campaign> findByBusinessId(UUID businessId) {
            return List.of(campaign);
        }

        @Override
        public Campaign save(Campaign c) {
            return c;
        }

        @Override
        public BudgetChange saveBudgetChange(BudgetChange change) {
            return change;
        }

        @Override
        public List<BudgetChange> findBudgetChanges(UUID campaignId) {
            return List.of();
        }

        @Override
        public boolean existsByCode(String code) {
            return false;
        }
    }
}
