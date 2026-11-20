package com.coreflows.campaign.core.application.service;

import com.coreflows.campaign.core.application.port.in.Actor;
import com.coreflows.campaign.core.application.port.in.ScoringUseCase;
import com.coreflows.campaign.core.application.port.out.Repositories.CampaignRepositoryPort;
import com.coreflows.campaign.core.application.port.out.Repositories.InvitationRepositoryPort;
import com.coreflows.campaign.core.application.port.out.ScoringPorts.AiScoringPort;
import com.coreflows.campaign.core.application.port.out.ScoringPorts.AiScoringPort.AiKocScore;
import com.coreflows.campaign.core.application.port.out.ScoringPorts.AiScoringPort.AiScoringUnavailableException;
import com.coreflows.campaign.core.application.port.out.ScoringPorts.AiScoringPort.ScoreRequest;
import com.coreflows.campaign.core.application.port.out.ScoringPorts.ScoringRepositoryPort;
import com.coreflows.campaign.core.application.port.out.TransactionPort;
import com.coreflows.campaign.core.domain.exception.DomainRuleViolationException;
import com.coreflows.campaign.core.domain.exception.NotFoundException;
import com.coreflows.campaign.core.domain.exception.OperationNotPermittedException;
import com.coreflows.campaign.core.domain.model.Campaign;
import com.coreflows.campaign.core.domain.model.Invitation;
import com.coreflows.campaign.core.domain.model.KocScore;
import com.coreflows.campaign.core.domain.model.ScoringSettings;

import java.time.Clock;
import java.time.Instant;
import java.util.Comparator;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;

public class ScoringService implements ScoringUseCase {

    private final CampaignRepositoryPort campaigns;
    private final InvitationRepositoryPort invitations;
    private final ScoringRepositoryPort scoring;
    private final AiScoringPort ai;
    private final TransactionPort tx;
    private final Clock clock;

    public ScoringService(CampaignRepositoryPort campaigns, InvitationRepositoryPort invitations,
                          ScoringRepositoryPort scoring, AiScoringPort ai, TransactionPort tx, Clock clock) {
        this.campaigns = Objects.requireNonNull(campaigns);
        this.invitations = Objects.requireNonNull(invitations);
        this.scoring = Objects.requireNonNull(scoring);
        this.ai = Objects.requireNonNull(ai);
        this.tx = Objects.requireNonNull(tx);
        this.clock = Objects.requireNonNull(clock);
    }

    @Override
    public ScoringSettings getSettings(Actor actor, UUID campaignId) {
        Campaign campaign = load(campaignId);
        requireOwnerOrStaff(actor, campaign);
        return scoring.findSettings(campaignId).orElseGet(() -> ScoringSettings.defaults(campaignId));
    }

    @Override
    public ScoringSettings updateSettings(Actor actor, UUID campaignId, SettingsCommand command) {
        Access.requireBusiness(actor);
        Campaign campaign = load(campaignId);
        Access.requireOwner(actor, campaign);
        ScoringSettings settings = new ScoringSettings(campaignId, command.niches(), command.weights(),
                command.missingAsZero(), null);
        return tx.inTransaction(() -> scoring.saveSettings(settings));
    }

    @Override
    public ScoreBoard computeScores(Actor actor, UUID campaignId, List<UUID> kocIds) {
        Access.requireBusiness(actor);
        Campaign campaign = load(campaignId);
        Access.requireOwner(actor, campaign);
        List<UUID> targets = targets(campaignId, kocIds);
        if (targets.isEmpty()) {
            return board(campaignId, ScoreStatus.NOT_COMPUTED);
        }
        if (!ai.isConfigured()) {
            return board(campaignId, ScoreStatus.AI_NOT_CONFIGURED);
        }
        ScoringSettings settings = scoring.findSettings(campaignId)
                .orElseGet(() -> ScoringSettings.defaults(campaignId));

        List<AiKocScore> result;
        try {
            // Gọi AI ngoài transaction: không giữ connection DB trong lúc chờ mạng
            result = ai.score(new ScoreRequest(campaignId, settings.niches(), settings.weights(),
                    settings.missingAsZero(), targets));
        } catch (AiScoringUnavailableException e) {
            return board(campaignId, ScoreStatus.AI_UNAVAILABLE);
        }

        Instant now = clock.instant();
        Set<UUID> requested = Set.copyOf(targets);
        List<KocScore> scores = result.stream()
                .filter(s -> s.kocId() != null && requested.contains(s.kocId()))
                .map(s -> new KocScore(campaignId, s.kocId(), s.score(), s.contributions(), s.contentFit(),
                        s.fraudRisk(), s.flags(), now))
                .toList();
        tx.inTransaction(() -> {
            scoring.upsertScores(campaignId, scores);
            return null;
        });
        return board(campaignId, ScoreStatus.OK);
    }

    @Override
    public ScoreBoard getScores(Actor actor, UUID campaignId) {
        Campaign campaign = load(campaignId);
        requireOwnerOrStaff(actor, campaign);
        return board(campaignId, ScoreStatus.OK);
    }

    // ------------------------------------------------------------------------------------------

    private List<UUID> targets(UUID campaignId, List<UUID> kocIds) {
        Set<UUID> ids = new LinkedHashSet<>();
        if (kocIds == null || kocIds.isEmpty()) {
            invitations.findByCampaignId(campaignId).stream().map(Invitation::getKocId).forEach(ids::add);
        } else {
            kocIds.stream().filter(Objects::nonNull).forEach(ids::add);
        }
        if (ids.size() > MAX_KOCS_PER_REQUEST) {
            throw new DomainRuleViolationException("Tối đa " + MAX_KOCS_PER_REQUEST + " KOC mỗi lần chấm");
        }
        return List.copyOf(ids);
    }

    /** {@code status} OK nhưng chưa có dòng nào → NOT_COMPUTED. */
    private ScoreBoard board(UUID campaignId, ScoreStatus status) {
        List<KocScore> scores = scoring.findScores(campaignId);
        Instant computedAt = scores.stream().map(KocScore::computedAt).filter(Objects::nonNull)
                .max(Comparator.naturalOrder()).orElse(null);
        ScoreStatus effective = status == ScoreStatus.OK && scores.isEmpty() ? ScoreStatus.NOT_COMPUTED : status;
        return new ScoreBoard(campaignId, effective, computedAt, scores);
    }

    private Campaign load(UUID campaignId) {
        return campaigns.findById(campaignId).orElseThrow(() -> new NotFoundException("Campaign", campaignId));
    }

    private static void requireOwnerOrStaff(Actor actor, Campaign campaign) {
        if (!actor.isStaff() && !actor.isBusinessOf(campaign.getBusinessId())) {
            throw new OperationNotPermittedException("Only the business owning this campaign or staff can do this");
        }
    }
}
