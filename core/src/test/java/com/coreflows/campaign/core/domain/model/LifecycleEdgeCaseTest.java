package com.coreflows.campaign.core.domain.model;

import com.coreflows.campaign.core.domain.exception.DomainRuleViolationException;
import com.coreflows.campaign.core.domain.model.CampaignChildren.Milestone;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.ValueSource;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatNoException;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** Biên vòng đời Workspace, Invitation (SM1) và Campaign (SM1). */
class LifecycleEdgeCaseTest {

    private static final Instant NOW = Instant.parse("2026-12-08T10:00:00Z");

    // ---------------------------------------------------------------- Workspace

    @Test
    void closeCompletedGoesClosedAndIsReadOnlyButScoresStayOpen() {
        Workspace ws = Workspace.openFor(UUID.randomUUID());
        assertThatNoException().isThrownBy(ws::requireActive);
        ws.close(false);
        assertThat(ws.getStatus()).isEqualTo(WorkspaceStatus.CLOSED);
        assertThatThrownBy(ws::requireActive).isInstanceOf(DomainRuleViolationException.class);
        assertThatNoException().isThrownBy(ws::requireScoresOpen); // campaign kết thúc vẫn chấm được
        ws.finalizeScores(NOW);
        assertThat(ws.isScoresFinalized()).isTrue();
    }

    @Test
    void closeCancelledBlocksEditsButStillAllowsScoringAndFinalize() {
        Workspace ws = Workspace.openFor(UUID.randomUUID());
        ws.close(true);
        assertThat(ws.getStatus()).isEqualTo(WorkspaceStatus.CANCELLED);
        assertThatThrownBy(ws::requireActive).isInstanceOf(DomainRuleViolationException.class);
        assertThatThrownBy(ws::requireScoresOpen).hasMessageContaining("đã huỷ");
        assertThatNoException().isThrownBy(ws::requireScoringOpen);
        ws.finalizeScores(NOW);
        assertThat(ws.isScoresFinalized()).isTrue();
        assertThatThrownBy(ws::requireScoringOpen).hasMessageContaining("đã được chốt");
    }

    @Test
    void closeOnlyAppliesOnceFromActive() {
        Workspace closed = Workspace.openFor(UUID.randomUUID());
        closed.close(false);
        closed.close(true);
        assertThat(closed.getStatus()).isEqualTo(WorkspaceStatus.CLOSED);

        Workspace cancelled = Workspace.openFor(UUID.randomUUID());
        cancelled.close(true);
        cancelled.close(false);
        assertThat(cancelled.getStatus()).isEqualTo(WorkspaceStatus.CANCELLED);
    }

    @Test
    void finalizedWorkspaceBlocksScoresAndKeepsFirstTimestamp() {
        Workspace ws = Workspace.openFor(UUID.randomUUID());
        ws.finalizeScores(NOW);
        ws.finalizeScores(NOW.plusSeconds(60));
        assertThat(ws.getScoresFinalizedAt()).isEqualTo(NOW);
        assertThatThrownBy(ws::requireScoresOpen).hasMessageContaining("đã được chốt");
        // Chốt rồi mà campaign huỷ sau đó: chốt lại không lỗi, giữ thời điểm chốt đầu.
        ws.close(true);
        ws.finalizeScores(NOW.plusSeconds(120));
        assertThat(ws.getScoresFinalizedAt()).isEqualTo(NOW);
    }

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void closedWorkspaceCannotConfirmOrReviseTerms(boolean cancelled) {
        Workspace ws = Workspace.openFor(UUID.randomUUID());
        ws.close(cancelled);
        assertThatThrownBy(() -> ws.confirmAgreement(NOW)).isInstanceOf(DomainRuleViolationException.class);
        assertThatThrownBy(() -> ws.reviseTerms("v2")).isInstanceOf(DomainRuleViolationException.class);
        assertThat(ws.isKocOnboarded()).isFalse();
    }

    @ParameterizedTest
    @ValueSource(strings = {"", "   "})
    void reviseTermsNeedsVersion(String version) {
        Workspace ws = Workspace.openFor(UUID.randomUUID());
        assertThatThrownBy(() -> ws.reviseTerms(version)).isInstanceOf(DomainRuleViolationException.class);
        assertThatThrownBy(() -> ws.reviseTerms(null)).isInstanceOf(DomainRuleViolationException.class);
        assertThatThrownBy(() -> ws.reviseTerms(" v1 ")).hasMessageContaining("already used"); // trim rồi trùng v1
    }

    // ---------------------------------------------------------------- Invitation

    @ParameterizedTest
    @ValueSource(longs = {0, -1})
    void invitationFeeMustBePositive(long fee) {
        assertThatThrownBy(() -> Invitation.send(UUID.randomUUID(), UUID.randomUUID(), fee, NOW.plusSeconds(60), NOW))
                .isInstanceOf(DomainRuleViolationException.class);
    }

    @Test
    void invitationDeadlineMustBeStrictlyInFuture() {
        assertThatThrownBy(() -> Invitation.send(UUID.randomUUID(), UUID.randomUUID(), 1, NOW, NOW))
                .isInstanceOf(DomainRuleViolationException.class);
        assertThatThrownBy(() -> Invitation.send(UUID.randomUUID(), UUID.randomUUID(), 1, null, NOW))
                .isInstanceOf(DomainRuleViolationException.class);
        assertThat(Invitation.send(UUID.randomUUID(), UUID.randomUUID(), 1, NOW.plusNanos(1), NOW).getStatus())
                .isEqualTo(InvitationStatus.PENDING);
    }

    @Test
    void acceptAtExactlyDeadlineIsRejectedAndJobExpiresIt() {
        Instant deadline = NOW.plusSeconds(60);
        Invitation inv = Invitation.send(UUID.randomUUID(), UUID.randomUUID(), 1, deadline, NOW);
        assertThatThrownBy(() -> inv.accept(deadline)).hasMessageContaining("deadline");
        assertThatThrownBy(() -> inv.decline(deadline)).hasMessageContaining("deadline");
        assertThat(inv.expireIfOverdue(deadline.minusNanos(1))).isFalse();
        assertThat(inv.expireIfOverdue(deadline)).isTrue();
        assertThat(inv.getStatus()).isEqualTo(InvitationStatus.EXPIRED);
        assertThat(inv.expireIfOverdue(deadline.plusSeconds(1))).isFalse(); // đã expired thì không đổi nữa
    }

    @Test
    void acceptOneNanoBeforeDeadlineWorks() {
        Instant deadline = NOW.plusSeconds(60);
        Invitation inv = Invitation.send(UUID.randomUUID(), UUID.randomUUID(), 1, deadline, NOW);
        inv.accept(deadline.minusNanos(1));
        assertThat(inv.getStatus()).isEqualTo(InvitationStatus.ACCEPTED);
        assertThat(inv.getRespondedAt()).isEqualTo(deadline.minusNanos(1));
    }

    @Test
    void answeredInvitationCannotBeAnsweredAgain() {
        Invitation accepted = Invitation.send(UUID.randomUUID(), UUID.randomUUID(), 1, NOW.plusSeconds(60), NOW);
        accepted.accept(NOW);
        assertThatThrownBy(() -> accepted.accept(NOW)).hasMessageContaining("already accepted");
        assertThatThrownBy(() -> accepted.decline(NOW)).hasMessageContaining("already accepted");
        assertThat(accepted.getStatus()).isEqualTo(InvitationStatus.ACCEPTED);
        assertThat(accepted.expireIfOverdue(NOW.plusSeconds(3600))).isFalse();

        Invitation declined = Invitation.send(UUID.randomUUID(), UUID.randomUUID(), 1, NOW.plusSeconds(60), NOW);
        declined.decline(NOW);
        assertThatThrownBy(() -> declined.accept(NOW)).hasMessageContaining("already declined");
        assertThat(declined.getStatus()).isEqualTo(InvitationStatus.DECLINED);
    }

    @ParameterizedTest
    @EnumSource(value = InvitationStatus.class, names = {"PENDING", "ACCEPTED"})
    void cancelCampaignCancelsOpenInvitations(InvitationStatus from) {
        Invitation inv = Invitation.restore(UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(), 1, from,
                NOW, NOW.plusSeconds(60), null, null);
        inv.cancel();
        assertThat(inv.getStatus()).isEqualTo(InvitationStatus.CANCELLED);
    }

    @ParameterizedTest
    @EnumSource(value = InvitationStatus.class, names = {"DECLINED", "EXPIRED", "CANCELLED"})
    void cancelKeepsClosedInvitations(InvitationStatus from) {
        Invitation inv = Invitation.restore(UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(), 1, from,
                NOW, NOW.plusSeconds(60), NOW, null);
        inv.cancel();
        assertThat(inv.getStatus()).isEqualTo(from);
        assertThat(inv.getRespondedAt()).isEqualTo(NOW);
    }

    // ---------------------------------------------------------------- Campaign

    private static Campaign campaign(CampaignStatus status) {
        return Campaign.restore(UUID.randomUUID(), "CPNTEST", UUID.randomUUID(),
                new CampaignDetails("C", "PR", new BigDecimal("1000"), 2, PaymentModel.FIXED,
                        LocalDate.of(2026, 12, 1), LocalDate.of(2026, 12, 31), List.of("tiktok")),
                status, null, List.of(), List.of(), List.of(), null);
    }

    @ParameterizedTest
    @EnumSource(value = CampaignStatus.class, names = "ACTIVE", mode = EnumSource.Mode.EXCLUDE)
    void completeOnlyFromActive(CampaignStatus from) {
        Campaign c = campaign(from);
        assertThatThrownBy(() -> c.complete(java.time.Instant.EPOCH)).isInstanceOf(DomainRuleViolationException.class);
        assertThat(c.getStatus()).isEqualTo(from);
    }

    @ParameterizedTest
    @EnumSource(value = CampaignStatus.class, names = {"ACTIVE", "COMPLETED", "CANCELLED"})
    void cannotCancelActiveOrFinishedCampaign(CampaignStatus from) {
        Campaign c = campaign(from);
        assertThatThrownBy(c::cancel).isInstanceOf(DomainRuleViolationException.class);
        assertThat(c.getStatus()).isEqualTo(from);
    }

    @ParameterizedTest
    @EnumSource(value = CampaignStatus.class, names = {"DRAFT", "READY_TO_RECRUIT"})
    void canCancelBeforeActive(CampaignStatus from) {
        Campaign c = campaign(from);
        c.cancel();
        assertThat(c.getStatus()).isEqualTo(CampaignStatus.CANCELLED);
        assertThat(c.isFinished()).isTrue();
        assertThat(c.isRecruiting()).isFalse();
    }

    @ParameterizedTest
    @EnumSource(value = CampaignStatus.class, names = "READY_TO_RECRUIT", mode = EnumSource.Mode.EXCLUDE)
    void activateOnlyFromReadyToRecruit(CampaignStatus from) {
        Campaign c = campaign(from);
        assertThatThrownBy(() -> c.activate(true)).isInstanceOf(DomainRuleViolationException.class);
        assertThat(c.getStatus()).isEqualTo(from);
    }

    @Test
    void finishedAndRecruitingFlags() {
        assertThat(campaign(CampaignStatus.COMPLETED).isFinished()).isTrue();
        assertThat(campaign(CampaignStatus.ACTIVE).isFinished()).isFalse();
        assertThat(campaign(CampaignStatus.ACTIVE).isRecruiting()).isFalse(); // đã start thì không mời thêm KOC
        assertThat(campaign(CampaignStatus.READY_TO_RECRUIT).isRecruiting()).isTrue();
        assertThat(campaign(CampaignStatus.DRAFT).isRecruiting()).isFalse();
        assertThat(campaign(CampaignStatus.COMPLETED).isRecruiting()).isFalse();
    }

    @Test
    void milestoneTotalExactly100IsAllowed() {
        Campaign c = campaign(CampaignStatus.DRAFT);
        c.replaceMilestones(List.of(
                new Milestone(UUID.randomUUID(), "Đợt 1", null, new BigDecimal("60"), null),
                new Milestone(UUID.randomUUID(), "Đợt 2", null, new BigDecimal("40"), null)));
        assertThat(c.getMilestones()).hasSize(2);
        assertThatThrownBy(() -> c.replaceMilestones(List.of(
                new Milestone(UUID.randomUUID(), "Đợt 1", null, new BigDecimal("60"), null),
                new Milestone(UUID.randomUUID(), "Đợt 2", null, new BigDecimal("40.01"), null))))
                .isInstanceOf(DomainRuleViolationException.class);
        assertThat(c.getMilestones()).hasSize(2);
    }

    @Test
    void budgetChangeOnActiveAllowsZeroRejectsNegative() {
        Campaign c = campaign(CampaignStatus.ACTIVE);
        assertThatThrownBy(() -> c.changeBudget(new BigDecimal("-1"), "lý do"))
                .isInstanceOf(DomainRuleViolationException.class);
        assertThatThrownBy(() -> c.changeBudget(null, "lý do")).isInstanceOf(DomainRuleViolationException.class);
        assertThat(c.changeBudget(BigDecimal.ZERO, " lý do ").reason()).isEqualTo("lý do");
        assertThatThrownBy(() -> campaign(CampaignStatus.DRAFT).changeBudget(BigDecimal.TEN, "x"))
                .isInstanceOf(DomainRuleViolationException.class);
    }
}
