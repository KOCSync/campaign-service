package com.coreflows.campaign.core.application.service;

import com.coreflows.campaign.core.application.port.in.Actor;
import com.coreflows.campaign.core.application.port.in.CollaborationUseCase.TaskAction;
import com.coreflows.campaign.core.application.port.out.ApprovedDraftLookupPort;
import com.coreflows.campaign.core.application.port.out.IdentityInternalPort;
import com.coreflows.campaign.core.application.port.out.NotificationPort;
import com.coreflows.campaign.core.application.port.out.Repositories.CampaignRepositoryPort;
import com.coreflows.campaign.core.application.port.out.Repositories.InvitationRepositoryPort;
import com.coreflows.campaign.core.application.port.out.Repositories.MessageRepositoryPort;
import com.coreflows.campaign.core.application.port.out.Repositories.TaskRepositoryPort;
import com.coreflows.campaign.core.application.port.out.Repositories.WorkspaceRepositoryPort;
import com.coreflows.campaign.core.application.port.out.TransactionPort;
import com.coreflows.campaign.core.domain.exception.DomainRuleViolationException;
import com.coreflows.campaign.core.domain.exception.OperationNotPermittedException;
import com.coreflows.campaign.core.domain.model.*;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.ValueSource;

import java.lang.reflect.Proxy;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Supplier;

import static org.assertj.core.api.Assertions.*;

/**
 * Biên của CollaborationService: chốt điểm (tổng 100% / lệch 0,01, danh sách rỗng, campaign kết thúc),
 * quyền (Business khác chủ, KOC khác, staff), đổi trạng thái sau khi chốt, reconcile, job quá hạn.
 */
class CollaborationEdgeCaseTest {

    private final Instant now = Instant.parse("2026-12-08T00:00:00Z");
    private final UUID businessId = UUID.randomUUID();
    private final UUID kocId = UUID.randomUUID();
    private final Actor business = new Actor(UUID.randomUUID(), UserRole.BUSINESS, businessId, null);
    private final Actor otherBusiness = new Actor(UUID.randomUUID(), UserRole.BUSINESS, UUID.randomUUID(), null);
    private final Actor koc = new Actor(UUID.randomUUID(), UserRole.KOC, null, kocId);
    private final Actor otherKoc = new Actor(UUID.randomUUID(), UserRole.KOC, null, UUID.randomUUID());
    private final Actor admin = new Actor(UUID.randomUUID(), UserRole.ADMIN, null, null);
    private final List<Task> tasks = new ArrayList<>();
    private final List<String> notified = new ArrayList<>();

    private Campaign campaign;
    private Workspace workspace;
    private boolean draftApproved = true;

    // ---------------------------------------------------------------- finalizeScores

    @ParameterizedTest
    @EnumSource(PaymentModel.class)
    void finalizeWithNoTaskIsRejected(PaymentModel model) {
        var service = service(model);
        assertThatThrownBy(() -> service.finalizeScores(business, workspace.getId()))
                .isInstanceOf(DomainRuleViolationException.class).hasMessageContaining("chưa có nhiệm vụ nào");
        assertThat(workspace.isScoresFinalized()).isFalse();
    }

    @Test
    void weightedTotalOffBy001IsRejectedEitherSide() {
        var service = service(PaymentModel.TASK_WEIGHTED);
        Task a = scoredDone(service, "60", 8);
        Task b = scoredDone(service, "39.99", 8);
        assertThatThrownBy(() -> service.finalizeScores(business, workspace.getId()))
                .hasMessageContaining("đúng 100%").hasMessageContaining("99.99%");
        assertThat(workspace.isScoresFinalized()).isFalse();
        // Vượt 100% một chút thì service chặn ngay ở bước đổi tỷ lệ.
        assertThatThrownBy(() -> service.changeTaskWeight(business, b.getId(), new BigDecimal("40.01")))
                .hasMessageContaining("vượt 100%");
        service.changeTaskWeight(business, b.getId(), new BigDecimal("40"));
        assertThat(service.finalizeScores(business, workspace.getId()).workspace().isScoresFinalized()).isTrue();
        assertThat(a.getScore()).isEqualTo(8);
    }

    @Test
    void weightedFractionalWeightsSummingExactly100Finalize() {
        var service = service(PaymentModel.TASK_WEIGHTED);
        scoredDone(service, "33.33", 0);
        scoredDone(service, "33.33", 10);
        scoredDone(service, "33.34", 5);
        assertThat(service.finalizeScores(business, workspace.getId()).workspace().isScoresFinalized()).isTrue();
    }

    @Test
    void singleTaskWith100PercentAndScoreZeroFinalizes() {
        var service = service(PaymentModel.TASK_WEIGHTED);
        scoredDone(service, "100", 0);
        assertThat(service.finalizeScores(business, workspace.getId()).workspace().getScoresFinalizedAt())
                .isEqualTo(now);
    }

    @Test
    void completedCampaignWithNoDoneTaskFinalizesWithoutScores() {
        var service = service(PaymentModel.TASK_WEIGHTED);
        Task a = service.createTask(business, workspace.getId(), "A", null, deadline(), new BigDecimal("70"));
        Task b = service.createTask(business, workspace.getId(), "B", null, deadline(), new BigDecimal("30"));
        a.start();
        finishCampaign(CampaignStatus.COMPLETED);
        assertThat(service.finalizeScores(business, workspace.getId()).workspace().isScoresFinalized()).isTrue();
        assertThat(a.getScore()).isNull();
        assertThat(b.getScore()).isNull();
    }

    @Test
    void completedCampaignStillNeedsWeightsTotal100() {
        var service = service(PaymentModel.TASK_WEIGHTED);
        scoredDone(service, "70", 9);
        finishCampaign(CampaignStatus.COMPLETED);
        assertThatThrownBy(() -> service.finalizeScores(business, workspace.getId()))
                .hasMessageContaining("đúng 100%").hasMessageContaining("70%");
    }

    @Test
    void weightedActiveCampaignBlocksFinalizeForEveryUnfinishedStatus() {
        var service = service(PaymentModel.TASK_WEIGHTED);
        scoredDone(service, "60", 9);
        Task pending = service.createTask(business, workspace.getId(), "P", null, deadline(), new BigDecimal("10"));
        Task inProgress = service.createTask(business, workspace.getId(), "I", null, deadline(), new BigDecimal("10"));
        Task submitted = service.createTask(business, workspace.getId(), "S", null, deadline(), new BigDecimal("10"));
        Task overdue = service.createTask(business, workspace.getId(), "O", null, deadline(), new BigDecimal("10"));
        inProgress.start();
        submitted.start();
        submitted.submit();
        overdue.markOverdueIfLate(deadline().plusSeconds(1));
        assertThatThrownBy(() -> service.finalizeScores(business, workspace.getId()))
                .hasMessageContaining("Còn 4 nhiệm vụ chưa hoàn thành");
        assertThat(pending.getStatus()).isEqualTo(TaskStatus.PENDING);
    }

    @Test
    void fixedModelIgnoresScoresAndUnfinishedTasks() {
        var service = service(PaymentModel.FIXED);
        Task a = service.createTask(business, workspace.getId(), "A", null, deadline(), new BigDecimal("99.99"));
        service.createTask(business, workspace.getId(), "B", null, deadline(), new BigDecimal("0.01"));
        done(a); // không chấm điểm vẫn chốt được
        assertThat(service.finalizeScores(business, workspace.getId()).workspace().isScoresFinalized()).isTrue();
    }

    @Test
    void fixedModelWithSomeTasksMissingWeightIsRejected() {
        var service = service(PaymentModel.FIXED);
        tasks.add(Task.create(workspace.getId(), "Cũ", null, deadline())); // không có tỷ lệ
        service.createTask(business, workspace.getId(), "Mới", null, deadline(), new BigDecimal("100"));
        assertThatThrownBy(() -> service.finalizeScores(business, workspace.getId()))
                .hasMessageContaining("đúng 100%");
    }

    @Test
    void onlyCampaignOwnerCanFinalize() {
        var service = service(PaymentModel.TASK_WEIGHTED);
        scoredDone(service, "100", 5);
        for (Actor actor : List.of(otherBusiness, koc, otherKoc, admin)) {
            assertThatThrownBy(() -> service.finalizeScores(actor, workspace.getId()))
                    .isInstanceOf(OperationNotPermittedException.class);
        }
        assertThat(workspace.isScoresFinalized()).isFalse();
    }

    @Test
    void finalizeAgainAfterFinalizedIsNoOpEvenIfTasksChangedUnderneath() {
        var service = service(PaymentModel.TASK_WEIGHTED);
        scoredDone(service, "100", 5);
        service.finalizeScores(business, workspace.getId());
        tasks.clear(); // danh sách rỗng sau khi chốt không làm lỗi lần gọi lặp (payment-service gọi lại)
        assertThat(service.finalizeScores(business, workspace.getId()).workspace().getScoresFinalizedAt())
                .isEqualTo(now);
    }

    // ---------------------------------------------------------------- tạo / sửa task, tỷ lệ, điểm

    @ParameterizedTest
    @ValueSource(strings = {"-1", "0", "100.01"})
    void createTaskRejectsInvalidWeight(String weight) {
        var service = service(PaymentModel.TASK_WEIGHTED);
        assertThatThrownBy(() -> service.createTask(business, workspace.getId(), "X", null, deadline(),
                new BigDecimal(weight))).isInstanceOf(DomainRuleViolationException.class);
        assertThat(tasks).isEmpty();
    }

    @Test
    void createTaskAt100LeavesNoRoom() {
        var service = service(PaymentModel.TASK_WEIGHTED);
        service.createTask(business, workspace.getId(), "Tất cả", null, deadline(), new BigDecimal("100"));
        assertThatThrownBy(() -> service.createTask(business, workspace.getId(), "Thêm", null, deadline(),
                new BigDecimal("0.01"))).hasMessageContaining("còn lại 0%");
        assertThat(tasks).hasSize(1);
    }

    @Test
    void nonOwnerCannotCreateUpdateDeleteReweightOrScore() {
        var service = service(PaymentModel.TASK_WEIGHTED);
        Task t = service.createTask(business, workspace.getId(), "A", null, deadline(), new BigDecimal("50"));
        for (Actor actor : List.of(otherBusiness, koc, admin)) {
            assertThatThrownBy(() -> service.createTask(actor, workspace.getId(), "X", null, deadline(), BigDecimal.ONE))
                    .isInstanceOf(OperationNotPermittedException.class);
            assertThatThrownBy(() -> service.updateTask(actor, t.getId(), "X", null, deadline(), BigDecimal.ONE, null, null))
                    .isInstanceOf(OperationNotPermittedException.class);
            assertThatThrownBy(() -> service.deleteTask(actor, t.getId()))
                    .isInstanceOf(OperationNotPermittedException.class);
            assertThatThrownBy(() -> service.changeTaskWeight(actor, t.getId(), BigDecimal.ONE))
                    .isInstanceOf(OperationNotPermittedException.class);
            assertThatThrownBy(() -> service.scoreTask(actor, t.getId(), 5))
                    .isInstanceOf(OperationNotPermittedException.class);
        }
        assertThat(tasks).singleElement().satisfies(x -> {
            assertThat(x.getTitle()).isEqualTo("A");
            assertThat(x.getWeightPercent()).isEqualByComparingTo("50");
        });
    }

    @Test
    void updateTaskWithoutWeightIsRejected() {
        var service = service(PaymentModel.TASK_WEIGHTED);
        Task t = service.createTask(business, workspace.getId(), "A", null, deadline(), new BigDecimal("50"));
        assertThatThrownBy(() -> service.updateTask(business, t.getId(), "B", null, deadline(), null, null, null))
                .hasMessageContaining("tỷ lệ");
        assertThat(t.getTitle()).isEqualTo("A");
    }

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void closedWorkspaceBlocksCreateUpdateDelete(boolean cancelled) {
        var service = service(PaymentModel.TASK_WEIGHTED);
        Task t = service.createTask(business, workspace.getId(), "A", null, deadline(), new BigDecimal("50"));
        finishCampaign(cancelled ? CampaignStatus.CANCELLED : CampaignStatus.COMPLETED);
        assertThatThrownBy(() -> service.createTask(business, workspace.getId(), "X", null, deadline(), BigDecimal.ONE))
                .isInstanceOf(DomainRuleViolationException.class);
        assertThatThrownBy(() -> service.updateTask(business, t.getId(), "X", null, deadline(), BigDecimal.ONE, null, null))
                .isInstanceOf(DomainRuleViolationException.class);
        assertThatThrownBy(() -> service.deleteTask(business, t.getId()))
                .isInstanceOf(DomainRuleViolationException.class);
        assertThat(tasks).hasSize(1);
    }

    @Test
    void completedCampaignStillAllowsScoringButLocksWeight() {
        var service = service(PaymentModel.TASK_WEIGHTED);
        Task t = service.createTask(business, workspace.getId(), "A", null, deadline(), new BigDecimal("100"));
        done(t);
        finishCampaign(CampaignStatus.COMPLETED);
        service.scoreTask(business, t.getId(), 7);
        // Kết thúc rồi thì khoá tỷ lệ (complete() đã bắt tổng 100%), kể cả tăng.
        assertThatThrownBy(() -> service.changeTaskWeight(business, t.getId(), new BigDecimal("100")))
                .isInstanceOf(DomainRuleViolationException.class)
                .hasMessage("Chiến dịch đã kết thúc — không đổi tỷ lệ nhiệm vụ được nữa");
        assertThat(service.finalizeScores(business, workspace.getId()).workspace().isScoresFinalized()).isTrue();
    }

    @Test
    void cancelledWorkspaceAllowsScoringButBlocksReweight() {
        var service = service(PaymentModel.TASK_WEIGHTED);
        Task t = service.createTask(business, workspace.getId(), "A", null, deadline(), new BigDecimal("90"));
        done(t);
        finishCampaign(CampaignStatus.CANCELLED);
        // Campaign huỷ vẫn chấm task DONE để chốt / trả phần đã làm; đổi tỷ lệ vẫn chặn.
        assertThat(service.scoreTask(business, t.getId(), 7).getScore()).isEqualTo(7);
        assertThatThrownBy(() -> service.changeTaskWeight(business, t.getId(), new BigDecimal("100")))
                .hasMessageContaining("đã huỷ");
        assertThat(t.getWeightPercent()).isEqualByComparingTo("90");
    }

    @ParameterizedTest
    @ValueSource(ints = {0, 10})
    void serviceAcceptsScoreBoundaries(int score) {
        var service = service(PaymentModel.TASK_WEIGHTED);
        Task t = service.createTask(business, workspace.getId(), "A", null, deadline(), new BigDecimal("100"));
        done(t);
        assertThat(service.scoreTask(business, t.getId(), score).getScore()).isEqualTo(score);
    }

    @ParameterizedTest
    @ValueSource(ints = {-1, 11})
    void serviceRejectsScoreOutOfRange(int score) {
        var service = service(PaymentModel.TASK_WEIGHTED);
        Task t = service.createTask(business, workspace.getId(), "A", null, deadline(), new BigDecimal("100"));
        done(t);
        assertThatThrownBy(() -> service.scoreTask(business, t.getId(), score))
                .isInstanceOf(DomainRuleViolationException.class);
        assertThat(t.getScore()).isNull();
    }

    @Test
    void reweightAfterScoringCannotDecreaseEvenWhenTotalWouldBeFine() {
        var service = service(PaymentModel.TASK_WEIGHTED);
        Task good = scoredDone(service, "70", 10);
        Task bad = scoredDone(service, "20", 1);
        assertThatThrownBy(() -> service.changeTaskWeight(business, good.getId(), new BigDecimal("69.99")))
                .hasMessageContaining("không được giảm");
        assertThat(service.changeTaskWeight(business, bad.getId(), new BigDecimal("30")).getWeightPercent())
                .isEqualByComparingTo("30");
    }

    // ---------------------------------------------------------------- changeTaskStatus

    @Test
    void completeAfterWeightedScoresFinalizedIsBlocked() {
        var service = service(PaymentModel.TASK_WEIGHTED);
        Task a = scoredDone(service, "70", 8);
        Task b = service.createTask(business, workspace.getId(), "B", null, deadline(), new BigDecimal("30"));
        b.start();
        b.submit();
        // Campaign kết thúc để chốt được khi B chưa DONE, rồi mở lại workspace để thử COMPLETE (chỉ chặn bởi chốt điểm).
        finishCampaign(CampaignStatus.COMPLETED);
        service.finalizeScores(business, workspace.getId());
        workspace = Workspace.restore(workspace.getId(), workspace.getInvitationId(), WorkspaceStatus.ACTIVE,
                workspace.getAgreements(), workspace.getScoresFinalizedAt(), null);
        assertThatThrownBy(() -> service.changeTaskStatus(business, b.getId(), TaskAction.COMPLETE))
                .hasMessageContaining("đã được chốt");
        assertThat(b.getStatus()).isEqualTo(TaskStatus.SUBMITTED);
        assertThat(a.getStatus()).isEqualTo(TaskStatus.DONE);
    }

    @Test
    void kocActionsRequireOnboardingAndOwnInvitation() {
        var service = service(PaymentModel.FIXED);
        Task t = service.createTask(business, workspace.getId(), "A", null, deadline(), new BigDecimal("100"));
        assertThatThrownBy(() -> service.changeTaskStatus(koc, t.getId(), TaskAction.START))
                .isInstanceOf(OperationNotPermittedException.class).hasMessageContaining("agreement");
        workspace.confirmAgreement(now);
        assertThatThrownBy(() -> service.changeTaskStatus(otherKoc, t.getId(), TaskAction.START))
                .isInstanceOf(OperationNotPermittedException.class);
        assertThatThrownBy(() -> service.changeTaskStatus(business, t.getId(), TaskAction.START))
                .isInstanceOf(OperationNotPermittedException.class);
        assertThat(t.getStatus()).isEqualTo(TaskStatus.PENDING);
        service.changeTaskStatus(koc, t.getId(), TaskAction.START);
        service.changeTaskStatus(koc, t.getId(), TaskAction.SUBMIT);
        assertThat(t.getStatus()).isEqualTo(TaskStatus.SUBMITTED);
    }

    @Test
    void businessActionsRequireCampaignOwner() {
        var service = service(PaymentModel.FIXED);
        Task t = service.createTask(business, workspace.getId(), "A", null, deadline(), new BigDecimal("100"));
        t.start();
        t.submit();
        for (Actor actor : List.of(koc, otherBusiness, admin)) {
            assertThatThrownBy(() -> service.changeTaskStatus(actor, t.getId(), TaskAction.COMPLETE))
                    .isInstanceOf(OperationNotPermittedException.class);
            assertThatThrownBy(() -> service.changeTaskStatus(actor, t.getId(), TaskAction.REQUEST_REVISION))
                    .isInstanceOf(OperationNotPermittedException.class);
        }
        assertThat(t.getStatus()).isEqualTo(TaskStatus.SUBMITTED);
    }

    @Test
    void requestRevisionThroughServiceUsesClockAgainstDeadline() {
        var service = service(PaymentModel.FIXED);
        Task exact = Task.create(workspace.getId(), "Đúng hạn", null, now, new BigDecimal("50"));
        Task late = Task.create(workspace.getId(), "Quá hạn", null, now.minusNanos(1), new BigDecimal("50"));
        for (Task t : List.of(exact, late)) {
            t.start();
            t.submit();
            tasks.add(t);
        }
        service.changeTaskStatus(business, exact.getId(), TaskAction.REQUEST_REVISION); // deadline == now: còn hạn
        assertThat(exact.getStatus()).isEqualTo(TaskStatus.IN_PROGRESS);
        assertThatThrownBy(() -> service.changeTaskStatus(business, late.getId(), TaskAction.REQUEST_REVISION))
                .hasMessageContaining("hạn nộp lại mới");
        assertThat(late.getStatus()).isEqualTo(TaskStatus.SUBMITTED);
    }

    @ParameterizedTest
    @EnumSource(TaskAction.class)
    void noStatusChangeOnClosedWorkspace(TaskAction action) {
        var service = service(PaymentModel.FIXED);
        Task t = service.createTask(business, workspace.getId(), "A", null, deadline(), new BigDecimal("100"));
        workspace.confirmAgreement(now);
        t.start();
        t.submit();
        finishCampaign(CampaignStatus.COMPLETED);
        Actor actor = action == TaskAction.START || action == TaskAction.SUBMIT ? koc : business;
        assertThatThrownBy(() -> service.changeTaskStatus(actor, t.getId(), action))
                .isInstanceOf(DomainRuleViolationException.class);
        assertThat(t.getStatus()).isEqualTo(TaskStatus.SUBMITTED);
    }

    // ---------------------------------------------------------------- reconcileApprovedDraft

    @Test
    void reconcileAfterScoresFinalizedIsBlocked() {
        var service = service(PaymentModel.FIXED);
        Task a = service.createTask(business, workspace.getId(), "A", null, deadline(), new BigDecimal("60"));
        Task b = service.createTask(business, workspace.getId(), "B", null, deadline(), new BigDecimal("40"));
        done(a);
        b.start();
        service.finalizeScores(business, workspace.getId());
        assertThatThrownBy(() -> service.reconcileApprovedDraft(koc, b.getId(), "jwt"))
                .hasMessageContaining("đã được chốt");
        assertThat(b.getStatus()).isEqualTo(TaskStatus.IN_PROGRESS);
    }

    @ParameterizedTest
    @ValueSource(strings = {"", "  "})
    void reconcileNeedsCallerToken(String token) {
        var service = service(PaymentModel.FIXED);
        Task t = service.createTask(business, workspace.getId(), "A", null, deadline(), new BigDecimal("100"));
        t.start();
        assertThatThrownBy(() -> service.reconcileApprovedDraft(koc, t.getId(), token))
                .isInstanceOf(OperationNotPermittedException.class);
        assertThatThrownBy(() -> service.reconcileApprovedDraft(koc, t.getId(), null))
                .isInstanceOf(OperationNotPermittedException.class);
        assertThat(t.getStatus()).isEqualTo(TaskStatus.IN_PROGRESS);
    }

    @Test
    void reconcileByOwnerBusinessWorksButOtherBusinessAndStaffCannot() {
        var service = service(PaymentModel.FIXED);
        Task t = service.createTask(business, workspace.getId(), "A", null, deadline(), new BigDecimal("100"));
        t.start();
        for (Actor actor : List.of(otherBusiness, admin, otherKoc)) {
            assertThatThrownBy(() -> service.reconcileApprovedDraft(actor, t.getId(), "jwt"))
                    .isInstanceOf(OperationNotPermittedException.class);
        }
        assertThat(service.reconcileApprovedDraft(business, t.getId(), "jwt").getStatus()).isEqualTo(TaskStatus.DONE);
    }

    @Test
    void reconcileDoneTaskIsNoOpEvenWhenDraftNotApprovedOrFinalized() {
        var service = service(PaymentModel.FIXED);
        Task t = service.createTask(business, workspace.getId(), "A", null, deadline(), new BigDecimal("100"));
        done(t);
        service.finalizeScores(business, workspace.getId());
        draftApproved = false;
        assertThat(service.reconcileApprovedDraft(koc, t.getId(), "jwt").getStatus()).isEqualTo(TaskStatus.DONE);
    }

    // ---------------------------------------------------------------- flagOverdueTasks (B3)

    @Test
    void jobFlagsOnlyLateUnsubmittedTasksAndNotifiesBothSides() {
        var service = service(PaymentModel.FIXED);
        Task pendingLate = Task.create(workspace.getId(), "P", null, now.minusSeconds(1));
        Task inProgressLate = Task.create(workspace.getId(), "I", null, now.minusSeconds(1));
        inProgressLate.start();
        Task submittedLate = Task.restore(UUID.randomUUID(), workspace.getId(), "S", null, now.minusSeconds(1),
                TaskStatus.SUBMITTED, null);
        Task doneLate = Task.restore(UUID.randomUUID(), workspace.getId(), "D", null, now.minusSeconds(1),
                TaskStatus.DONE, null);
        Task exactlyNow = Task.create(workspace.getId(), "N", null, now);
        Task noDeadline = Task.create(workspace.getId(), "Z", null, null);
        tasks.addAll(List.of(pendingLate, inProgressLate, submittedLate, doneLate, exactlyNow, noDeadline));

        assertThat(service.flagOverdueTasks()).isEqualTo(2);
        assertThat(pendingLate.getStatus()).isEqualTo(TaskStatus.OVERDUE);
        assertThat(inProgressLate.getStatus()).isEqualTo(TaskStatus.OVERDUE);
        assertThat(submittedLate.getStatus()).isEqualTo(TaskStatus.SUBMITTED);
        assertThat(doneLate.getStatus()).isEqualTo(TaskStatus.DONE);
        assertThat(exactlyNow.getStatus()).isEqualTo(TaskStatus.PENDING);
        assertThat(noDeadline.getStatus()).isEqualTo(TaskStatus.PENDING);
        assertThat(notified).hasSize(4); // 2 task × (Business + KOC)

        assertThat(service.flagOverdueTasks()).isZero(); // chạy lại không gắn/báo lần nữa
        assertThat(notified).hasSize(4);
    }

    @Test
    void jobSkipsTasksOfStoppedCampaignWorkspace() {
        var service = service(PaymentModel.FIXED);
        Task pendingLate = Task.create(workspace.getId(), "P", null, now.minusSeconds(1));
        tasks.add(pendingLate);
        workspace.close(true); // campaign bị dừng
        assertThat(service.flagOverdueTasks()).isZero();
        assertThat(pendingLate.getStatus()).isEqualTo(TaskStatus.PENDING);
        assertThat(notified).isEmpty();
    }

    @Test
    void jobWithNoCandidatesFlagsNothing() {
        var service = service(PaymentModel.FIXED);
        assertThat(service.flagOverdueTasks()).isZero();
        assertThat(notified).isEmpty();
    }

    @Test
    void notificationFailureDoesNotBreakTheJob() {
        var service = service(PaymentModel.FIXED, true);
        Task late = Task.create(workspace.getId(), "P", null, now.minusSeconds(1));
        tasks.add(late);
        assertThat(service.flagOverdueTasks()).isEqualTo(1);
        assertThat(late.getStatus()).isEqualTo(TaskStatus.OVERDUE);
    }

    // ------------------------------------------------------------------ fixtures

    private CollaborationService service(PaymentModel model) {
        return service(model, false);
    }

    private CollaborationService service(PaymentModel model, boolean notificationFails) {
        campaign = Campaign.draft(businessId, "CPNTEST",
                new CampaignDetails("Fixture", null, null, null, model, null, null, List.of()));
        Invitation invitation = Invitation.send(campaign.getId(), kocId, 1_000_000, now.plusSeconds(3600), now);
        workspace = Workspace.openFor(invitation.getId());
        var campaigns = (CampaignRepositoryPort) Proxy.newProxyInstance(getClass().getClassLoader(),
                new Class<?>[]{CampaignRepositoryPort.class}, (proxy, method, args) -> Optional.of(campaign));
        var invitations = (InvitationRepositoryPort) Proxy.newProxyInstance(getClass().getClassLoader(),
                new Class<?>[]{InvitationRepositoryPort.class}, (proxy, method, args) -> Optional.of(invitation));
        var workspaces = (WorkspaceRepositoryPort) Proxy.newProxyInstance(getClass().getClassLoader(),
                new Class<?>[]{WorkspaceRepositoryPort.class}, (proxy, method, args) ->
                        method.getName().equals("save") ? args[0] : Optional.of(workspace));
        var taskRepo = (TaskRepositoryPort) Proxy.newProxyInstance(getClass().getClassLoader(),
                new Class<?>[]{TaskRepositoryPort.class}, (proxy, method, args) -> switch (method.getName()) {
                    case "save" -> {
                        Task t = (Task) args[0];
                        int i = indexOf(t.getId());
                        if (i >= 0) tasks.set(i, t); else tasks.add(t);
                        yield t;
                    }
                    case "findByWorkspaceId", "findByWorkspaceIdForUpdate", "findOverdueCandidates" -> List.copyOf(tasks);
                    case "delete" -> {
                        tasks.removeIf(x -> x.getId().equals(args[0]));
                        yield null;
                    }
                    case "findById", "findByIdForUpdate" ->
                            tasks.stream().filter(t -> t.getId().equals(args[0])).findFirst();
                    default -> throw new UnsupportedOperationException(method.getName());
                });
        var messages = (MessageRepositoryPort) Proxy.newProxyInstance(getClass().getClassLoader(),
                new Class<?>[]{MessageRepositoryPort.class}, (proxy, method, args) -> args[0]);
        IdentityInternalPort identity = new IdentityInternalPort() {
            @Override public UUID userIdByBusinessProfile(UUID id) { return UUID.randomUUID(); }
            @Override public UUID userIdByKocProfile(UUID id) { return UUID.randomUUID(); }
            @Override public UserIdAndEmail userIdAndEmailByKocProfile(UUID id) { return null; }
        };
        NotificationPort notification = (NotificationPort) Proxy.newProxyInstance(getClass().getClassLoader(),
                new Class<?>[]{NotificationPort.class}, (proxy, method, args) -> {
                    if (notificationFails) throw new IllegalStateException("notification-service down");
                    notified.add((String) args[1]);
                    return null;
                });
        ApprovedDraftLookupPort lookup = (taskId, campaignId, owner, token) -> draftApproved;
        TransactionPort tx = new TransactionPort() {
            @Override public <T> T inTransaction(Supplier<T> action) { return action.get(); }
        };
        return new CollaborationService(campaigns, invitations, workspaces, taskRepo, messages, tx,
                identity, notification, Clock.fixed(now, ZoneOffset.UTC), lookup, null);
    }

    private int indexOf(UUID id) {
        for (int i = 0; i < tasks.size(); i++) if (tasks.get(i).getId().equals(id)) return i;
        return -1;
    }

    private Task scoredDone(CollaborationService service, String weight, int score) {
        Task t = service.createTask(business, workspace.getId(), "T" + tasks.size(), null, deadline(),
                new BigDecimal(weight));
        done(t);
        service.scoreTask(business, t.getId(), score);
        return t;
    }

    private Instant deadline() {
        return now.plusSeconds(86_400);
    }

    /** Như CampaignService.complete / cancel: campaign kết thúc, workspace CLOSED / CANCELLED. */
    private void finishCampaign(CampaignStatus status) {
        campaign = Campaign.restore(campaign.getId(), campaign.getCode(), businessId, campaign.getDetails(),
                status, null, List.of(), List.of(), List.of(), null);
        workspace.close(status == CampaignStatus.CANCELLED);
    }

    private static void done(Task task) {
        task.start();
        task.submit();
        task.complete();
    }
}
