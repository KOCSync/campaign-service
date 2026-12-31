package com.coreflows.campaign.core.domain;

import com.coreflows.campaign.core.domain.exception.DomainRuleViolationException;
import com.coreflows.campaign.core.domain.model.AgreementStatus;
import com.coreflows.campaign.core.domain.model.Campaign;
import com.coreflows.campaign.core.domain.model.CampaignChildren.Milestone;
import com.coreflows.campaign.core.domain.model.CampaignDetails;
import com.coreflows.campaign.core.domain.model.CampaignStatus;
import com.coreflows.campaign.core.domain.model.Invitation;
import com.coreflows.campaign.core.domain.model.InvitationStatus;
import com.coreflows.campaign.core.domain.model.PaymentModel;
import com.coreflows.campaign.core.domain.model.Task;
import com.coreflows.campaign.core.domain.model.TaskStatus;
import com.coreflows.campaign.core.domain.model.Workspace;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatNoException;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class DomainTest {

    private static final Instant NOW = Instant.parse("2026-11-01T00:00:00Z");

    private static CampaignDetails fullDetails() {
        return new CampaignDetails("Serum Mộc", "Review serum mới", new BigDecimal("50000000"), 5,
                PaymentModel.FIXED, LocalDate.of(2026, 12, 1), LocalDate.of(2026, 12, 31), List.of("tiktok"));
    }

    @Test
    void submitRequiresConfigAndAtLeastOneFormat() {
        Campaign campaign = Campaign.draft(UUID.randomUUID(), "CPNTEST", fullDetails());

        assertThatThrownBy(campaign::submitForRecruitment)
                .isInstanceOf(DomainRuleViolationException.class)
                .hasMessageContaining("contentFormats");

        campaign.replaceContentFormats(List.of("Video", "video ", "livestream"));
        campaign.submitForRecruitment();

        assertThat(campaign.getContentFormats()).extracting(f -> f.format()).containsExactly("video", "livestream");
        assertThat(campaign.getStatus()).isEqualTo(CampaignStatus.READY_TO_RECRUIT);
        assertThatThrownBy(() -> campaign.updateDetails(fullDetails()))
                .isInstanceOf(DomainRuleViolationException.class);
    }

    @Test
    void activateNeedsOfficialKocAndBudgetIsLockedAfterwards() {
        Campaign campaign = Campaign.draft(UUID.randomUUID(), "CPNTEST", fullDetails());
        campaign.replaceContentFormats(List.of("video"));
        campaign.submitForRecruitment();

        assertThatThrownBy(() -> campaign.activate(false)).isInstanceOf(DomainRuleViolationException.class);
        campaign.activate(true);

        assertThatThrownBy(() -> campaign.changeBudget(BigDecimal.TEN, " "))
                .isInstanceOf(DomainRuleViolationException.class);
        var change = campaign.changeBudget(new BigDecimal("60000000"), "Tăng ngân sách đợt 2");
        assertThat(change.oldBudget()).isEqualByComparingTo("50000000");
        assertThat(campaign.getDetails().budget()).isEqualByComparingTo("60000000");
    }

    @Test
    void milestoneWeightsMustNotExceed100() {
        Campaign campaign = Campaign.draft(UUID.randomUUID(), "CPNTEST", fullDetails());

        assertThatThrownBy(() -> campaign.replaceMilestones(List.of(
                new Milestone(UUID.randomUUID(), "Đợt 1", null, new BigDecimal("60"), null),
                new Milestone(UUID.randomUUID(), "Đợt 2", null, new BigDecimal("50"), null))))
                .isInstanceOf(DomainRuleViolationException.class);
    }

    @Test
    void invitationCannotBeAnsweredAfterDeadlineAndExpires() {
        Invitation invitation = Invitation.send(UUID.randomUUID(), UUID.randomUUID(), 100_000L, NOW.plus(Duration.ofDays(2)), NOW);
        Instant late = NOW.plus(Duration.ofDays(3));

        assertThatThrownBy(() -> invitation.accept(late)).isInstanceOf(DomainRuleViolationException.class);
        assertThat(invitation.expireIfOverdue(late)).isTrue();
        assertThat(invitation.getStatus()).isEqualTo(InvitationStatus.EXPIRED);
    }

    @Test
    void confirmAgreement_lanHai_khongLoi() {
        Workspace workspace = Workspace.openFor(UUID.randomUUID());
        workspace.confirmAgreement(NOW);
        assertThatNoException().isThrownBy(() -> workspace.confirmAgreement(NOW));
        assertThat(workspace.isKocOnboarded()).isTrue();
    }

    @Test
    void reviseTermsSupersedesCurrentAndRequiresReconfirm() {
        Workspace workspace = Workspace.openFor(UUID.randomUUID());
        assertThat(workspace.isKocOnboarded()).isFalse();

        workspace.confirmAgreement(NOW);
        assertThat(workspace.isKocOnboarded()).isTrue();

        workspace.reviseTerms("v2");
        assertThat(workspace.isKocOnboarded()).isFalse();
        assertThat(workspace.getAgreements()).extracting(a -> a.status())
                .containsExactly(AgreementStatus.SUPERSEDED, AgreementStatus.PENDING);
        assertThatThrownBy(() -> workspace.reviseTerms("v2")).isInstanceOf(DomainRuleViolationException.class);
    }

    @Test
    void taskLifecycleAndOverdue() {
        Task task = Task.create(UUID.randomUUID(), "Video review", null, NOW.plus(Duration.ofDays(1)));

        assertThatThrownBy(task::complete).isInstanceOf(DomainRuleViolationException.class);
        task.start();
        assertThat(task.markOverdueIfLate(NOW.plus(Duration.ofDays(2)))).isTrue();
        task.submit();
        task.requestRevision(NOW);
        task.submit();
        task.complete();

        assertThat(task.getStatus()).isEqualTo(TaskStatus.DONE);
        assertThat(task.markOverdueIfLate(NOW.plus(Duration.ofDays(5)))).isFalse();
    }

    @Test
    void submittedTaskWaitingForReviewIsNeverOverdue() {
        Task task = Task.create(UUID.randomUUID(), "Video review", null, NOW.plus(Duration.ofDays(1)));
        task.start();
        task.submit(); // nộp đúng hạn, Business chưa duyệt

        assertThat(task.markOverdueIfLate(NOW.plus(Duration.ofDays(3)))).isFalse();
        assertThat(task.getStatus()).isEqualTo(TaskStatus.SUBMITTED);
        // Yêu cầu sửa sau khi hạn đã qua: phải đặt hạn mới, không được để task rơi vào quá hạn ngay.
        assertThatThrownBy(() -> task.requestRevision(NOW.plus(Duration.ofDays(3))))
                .isInstanceOf(DomainRuleViolationException.class).hasMessageContaining("hạn nộp lại mới");
        assertThat(task.getStatus()).isEqualTo(TaskStatus.SUBMITTED);
        task.complete(); // Business duyệt trễ vẫn hoàn thành bình thường
        assertThat(task.getStatus()).isEqualTo(TaskStatus.DONE);

        Task pending = Task.create(UUID.randomUUID(), "Story", null, NOW.plus(Duration.ofDays(1)));
        assertThat(pending.markOverdueIfLate(NOW.plus(Duration.ofDays(2)))).isTrue(); // chưa làm thì vẫn quá hạn
    }
}
