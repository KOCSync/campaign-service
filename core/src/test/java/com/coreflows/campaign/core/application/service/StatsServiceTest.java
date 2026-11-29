package com.coreflows.campaign.core.application.service;

import com.coreflows.campaign.core.application.port.in.Actor;
import com.coreflows.campaign.core.application.port.in.StatsUseCase.KocStats;
import com.coreflows.campaign.core.application.port.in.StatsUseCase.LatestScore;
import com.coreflows.campaign.core.application.port.out.StatsQueryPort;
import com.coreflows.campaign.core.domain.exception.OperationNotPermittedException;
import com.coreflows.campaign.core.domain.model.CampaignStatus;
import com.coreflows.campaign.core.domain.model.UserRole;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class StatsServiceTest {

    private static final UUID KOC = UUID.randomUUID();
    private static final UUID BIZ = UUID.randomUUID();
    private static final UUID C1 = UUID.randomUUID();
    private static final UUID C2 = UUID.randomUUID();
    private static final UUID NOT_JOINED = UUID.randomUUID();

    private final FakeQuery query = new FakeQuery();
    private final StatsService service = new StatsService(query);

    @Test
    void kocGetsLatestScorePerJoinedCampaignOnly() {
        Instant t = Instant.parse("2026-11-01T00:00:00Z");
        query.joined.add(new StatsQueryPort.JoinedRow(C1, "A", CampaignStatus.COMPLETED, LocalDate.of(2026, 10, 1), t));
        query.joined.add(new StatsQueryPort.JoinedRow(C2, "B", CampaignStatus.ACTIVE, null, t));
        query.scores.add(new StatsQueryPort.ScoreRow(C1, new BigDecimal("60"), t));
        query.scores.add(new StatsQueryPort.ScoreRow(C1, new BigDecimal("80"), t.plusSeconds(60)));
        query.scores.add(new StatsQueryPort.ScoreRow(NOT_JOINED, new BigDecimal("99"), t));
        query.scores.add(new StatsQueryPort.ScoreRow(C2, null, t));

        KocStats stats = service.koc(new Actor(UUID.randomUUID(), UserRole.KOC, null, KOC));

        assertThat(stats.joined()).hasSize(2);
        assertThat(stats.latestScores()).extracting(LatestScore::campaignId, LatestScore::score)
                .containsExactly(org.assertj.core.groups.Tuple.tuple(C1, new BigDecimal("80")));
        assertThat(query.askedKoc).isEqualTo(KOC);
    }

    @Test
    void businessUsesOwnProfileFromToken() {
        service.business(new Actor(UUID.randomUUID(), UserRole.BUSINESS, BIZ, null));
        assertThat(query.askedBusiness).isEqualTo(BIZ);
    }

    @Test
    void wrongRoleOrMissingProfileRefused() {
        assertThatThrownBy(() -> service.business(new Actor(UUID.randomUUID(), UserRole.KOC, BIZ, KOC)))
                .isInstanceOf(OperationNotPermittedException.class);
        assertThatThrownBy(() -> service.business(new Actor(UUID.randomUUID(), UserRole.BUSINESS, null, null)))
                .isInstanceOf(OperationNotPermittedException.class);
        assertThatThrownBy(() -> service.koc(new Actor(UUID.randomUUID(), UserRole.KOC, null, null)))
                .isInstanceOf(OperationNotPermittedException.class);
    }

    private static final class FakeQuery implements StatsQueryPort {
        final List<JoinedRow> joined = new ArrayList<>();
        final List<ScoreRow> scores = new ArrayList<>();
        UUID askedKoc;
        UUID askedBusiness;

        @Override public List<CampaignRow> campaignsOfBusiness(UUID b) { askedBusiness = b; return List.of(); }
        @Override public List<TaskRow> tasksOfBusiness(UUID b) { return List.of(); }
        @Override public List<StatsQueryPort.InvitationRow> invitationsOfBusiness(UUID b) { return List.of(); }
        @Override public List<JoinedRow> campaignsJoinedByKoc(UUID k) { askedKoc = k; return joined; }
        @Override public List<ScoreRow> scoresOfKoc(UUID k) { return scores; }
    }
}
