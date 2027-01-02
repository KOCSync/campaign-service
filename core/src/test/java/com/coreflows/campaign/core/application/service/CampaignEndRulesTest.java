package com.coreflows.campaign.core.application.service;

import com.coreflows.campaign.core.application.port.in.Actor;
import com.coreflows.campaign.core.application.port.in.CollaborationUseCase.TaskAction;
import com.coreflows.campaign.core.application.port.out.OnboardingPorts.BusinessReviewPort;
import com.coreflows.campaign.core.application.port.out.Repositories.CampaignRepositoryPort;
import com.coreflows.campaign.core.application.port.out.Repositories.InvitationRepositoryPort;
import com.coreflows.campaign.core.application.port.out.Repositories.TaskRepositoryPort;
import com.coreflows.campaign.core.application.port.out.Repositories.WorkspaceRepositoryPort;
import com.coreflows.campaign.core.application.port.out.TransactionPort;
import com.coreflows.campaign.core.domain.exception.ConflictException;
import com.coreflows.campaign.core.domain.exception.DomainRuleViolationException;
import com.coreflows.campaign.core.domain.model.*;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

import java.lang.reflect.Proxy;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Supplier;

import static org.assertj.core.api.Assertions.*;

/**
 * Luật kết thúc campaign:
 * (4) campaign huỷ vẫn chấm / chốt điểm được task DONE trên workspace huỷ, thao tác khác vẫn chặn;
 * (5) không kết thúc (complete) khi còn task SUBMITTED ở bất kỳ workspace nào — cancel không bị chặn;
 * (6) task KPI DONE không bao giờ có số đo: campaign đã kết thúc thì chốt điểm tính 0% (không phải chỉnh tay).
 */
class CampaignEndRulesTest {

    private final Instant now = Instant.parse("2027-01-01T00:00:00Z");
    private final Instant measured = Instant.parse("2027-01-08T00:00:00Z");
    private final UUID businessId = UUID.randomUUID();
    private final Actor business = new Actor(UUID.randomUUID(), UserRole.BUSINESS, businessId, null);

    private Campaign campaign;
    private final List<Invitation> invitations = new ArrayList<>();
    private final List<Workspace> workspaces = new ArrayList<>();
    private final List<Task> tasks = new ArrayList<>();
    private final Map<UUID, Integer> workspaceLocks = new HashMap<>();
    /** Số lần đã khoá workspace tại thời điểm khoá task của nó — 0 nghĩa là task được khoá trước workspace. */
    private final List<Integer> taskLocksBeforeWorkspace = new ArrayList<>();
    private int taskSaves;

    private Workspace ws;

    @BeforeEach
    void setUp() {
        campaign = campaign(CampaignStatus.ACTIVE, PaymentModel.TASK_WEIGHTED, 3);
        ws = workspace();
    }

    // ================================================================ (4) campaign huỷ

    @Test
    void cancelledCampaignFinalizesDoneTasksOnCancelledWorkspace() {
        Task scored = task(ws, "60", null);
        Task pending = task(ws, "40", null);
        done(scored);
        scored.score(8);
        cancel();

        var view = collab().finalizeScores(business, ws.getId());

        assertThat(view.workspace().getStatus()).isEqualTo(WorkspaceStatus.CANCELLED);
        assertThat(view.workspace().isScoresFinalized()).isTrue();
        assertThat(pending.getStatus()).isEqualTo(TaskStatus.PENDING); // task chưa xong tính 0%, không đổi trạng thái
    }

    @Test
    void cancelledWorkspaceStillAllowsScoringAndKpiOverrideOfDoneTasks() {
        Task plain = task(ws, "50", null);
        Task kpi = task(ws, "50", 1000L);
        done(plain);
        done(kpi);
        cancel();
        var service = collab();

        assertThat(service.scoreTask(business, plain.getId(), 9).getScore()).isEqualTo(9);
        assertThat(service.scoreTask(business, plain.getId(), 6).getScore()).isEqualTo(6); // chấm lại tới khi chốt
        assertThat(service.overrideAchievedPercent(business, kpi.getId(), new BigDecimal("70"), "Lý do kiểm thử").getAchievedPercent())
                .isEqualByComparingTo("70");
        assertThat(service.finalizeScores(business, ws.getId()).workspace().isScoresFinalized()).isTrue();
        assertThat(kpi.isAchievedPercentOverridden()).isTrue();
    }

    @Test
    void cancelledWorkspaceRejectsScoringTaskNotDone() {
        Task t = task(ws, "100", null);
        t.start();
        cancel();
        assertThatThrownBy(() -> collab().scoreTask(business, t.getId(), 5))
                .isInstanceOf(DomainRuleViolationException.class)
                .hasMessage("Chỉ chấm điểm được task đã hoàn thành");
    }

    @Test
    void cancelledCampaignWithoutDoneTaskStillFinalizesAtZero() {
        Task a = task(ws, "70", null);
        Task b = task(ws, "30", 500L);
        a.start();
        cancel();
        assertThat(collab().finalizeScores(business, ws.getId()).workspace().isScoresFinalized()).isTrue();
        assertThat(a.getScore()).isNull();
        assertThat(b.getAchievedPercent()).isNull(); // chưa DONE → không gán 0%, payment tính 0
    }

    @Test
    void cancelledWorkspaceWithoutTasksCannotFinalize() {
        cancel();
        assertThatThrownBy(() -> collab().finalizeScores(business, ws.getId()))
                .isInstanceOf(DomainRuleViolationException.class)
                .hasMessage("KOC chưa có nhiệm vụ nào");
        assertThat(ws.isScoresFinalized()).isFalse();
    }

    @Test
    void finalizeTwiceOnCancelledWorkspaceKeepsFirstTimestamp() {
        Task t = task(ws, "100", null);
        done(t);
        t.score(10);
        cancel();
        var service = collab();
        Instant first = service.finalizeScores(business, ws.getId()).workspace().getScoresFinalizedAt();
        Instant second = service.finalizeScores(business, ws.getId()).workspace().getScoresFinalizedAt();
        assertThat(first).isEqualTo(now).isEqualTo(second);
        // Đã chốt thì không chấm lại nữa, kể cả workspace huỷ.
        assertThatThrownBy(() -> service.scoreTask(business, t.getId(), 3)).hasMessageContaining("đã được chốt");
        assertThatThrownBy(() -> service.overrideAchievedPercent(business, t.getId(), BigDecimal.ONE, "Lý do kiểm thử"))
                .hasMessageContaining("đã được chốt");
        assertThat(t.getScore()).isEqualTo(10);
    }

    @Test
    void cancelledWorkspaceBlocksUnscoredDoneTaskButNotWeightTotal() {
        Task t = task(ws, "60", null);
        done(t);
        cancel();
        var service = collab();
        assertThatThrownBy(() -> service.finalizeScores(business, ws.getId()))
                .hasMessage("Còn 1 nhiệm vụ chưa chấm điểm");
        assertThat(ws.isScoresFinalized()).isFalse();
        service.scoreTask(business, t.getId(), 5);
        // Campaign dừng / huỷ: không đòi tổng 100% — KOC nhận theo phần task DONE.
        assertThat(service.finalizeScores(business, ws.getId()).workspace().isScoresFinalized()).isTrue();
    }

    @Test
    void completedCampaignStillRequiresWeightTotal100() {
        Task t = task(ws, "60", null);
        done(t);
        end(CampaignStatus.COMPLETED);
        var service = collab();
        service.scoreTask(business, t.getId(), 5);
        assertThatThrownBy(() -> service.finalizeScores(business, ws.getId()))
                .hasMessage("Tổng tỷ lệ các nhiệm vụ phải đúng 100% (hiện tại 60%)");
        assertThat(ws.isScoresFinalized()).isFalse();
    }

    // ================================================================ dừng campaign đang chạy

    @Test
    void stopActiveCampaignCancelsWorkspacesAndInvitationsKeepsTasks() {
        Task done = task(ws, "60", null);
        done(done);
        Task pending = task(ws, "40", null);
        Invitation open = invitation(InvitationStatus.PENDING);
        Invitation declined = invitation(InvitationStatus.DECLINED);

        Campaign stopped = campaigns().stop(business, campaign.getId(), "  Sản phẩm bị thu hồi  ");

        assertThat(stopped.getStatus()).isEqualTo(CampaignStatus.CANCELLED);
        assertThat(stopped.getStopReason()).isEqualTo("Sản phẩm bị thu hồi");
        assertThat(ws.getStatus()).isEqualTo(WorkspaceStatus.CANCELLED);
        assertThat(open.getStatus()).isEqualTo(InvitationStatus.CANCELLED);
        assertThat(declined.getStatus()).isEqualTo(InvitationStatus.DECLINED);
        assertThat(invitations.get(0).getStatus()).isEqualTo(InvitationStatus.CANCELLED); // lời mời ACCEPTED của ws
        assertThat(done.getStatus()).isEqualTo(TaskStatus.DONE);
        assertThat(pending.getStatus()).isEqualTo(TaskStatus.PENDING);
    }

    @Test
    void stopThenScoreAndFinalizeWithPartialWeight() {
        Task done = task(ws, "60", null);
        done(done);
        task(ws, "40", null);
        campaigns().stop(business, campaign.getId(), "Dừng sớm");
        var service = collab();
        assertThatThrownBy(() -> service.finalizeScores(business, ws.getId()))
                .hasMessage("Còn 1 nhiệm vụ chưa chấm điểm");
        service.scoreTask(business, done.getId(), 8);
        assertThat(service.finalizeScores(business, ws.getId()).workspace().isScoresFinalized()).isTrue();
    }

    @Test
    void stopBlockedWhileTaskSubmitted() {
        submittedTask(ws);
        Workspace other = workspace();
        submittedTask(other);
        assertThatThrownBy(() -> campaigns().stop(business, campaign.getId(), "Dừng sớm"))
                .isInstanceOf(DomainRuleViolationException.class)
                .hasMessage("Còn 2 nhiệm vụ đã nộp chờ duyệt — duyệt hoặc yêu cầu sửa trước khi dừng chiến dịch");
        assertThat(campaign.getStatus()).isEqualTo(CampaignStatus.ACTIVE);
        assertThat(ws.getStatus()).isEqualTo(WorkspaceStatus.ACTIVE);
        assertThat(campaign.getStopReason()).isNull();
    }

    @Test
    void stopRequiresReasonLength() {
        for (String bad : new String[] {null, "", "   ", "abcd", "  abcd  ", "x".repeat(501)}) {
            assertThatThrownBy(() -> campaigns().stop(business, campaign.getId(), bad))
                    .isInstanceOf(DomainRuleViolationException.class)
                    .hasMessage("Lý do dừng chiến dịch phải dài 5–500 ký tự");
        }
        assertThat(campaign.getStatus()).isEqualTo(CampaignStatus.ACTIVE);
        assertThat(campaigns().stop(business, campaign.getId(), "abcde").getStopReason()).isEqualTo("abcde");
    }

    @Test
    void stopMaxReasonLengthAccepted() {
        assertThat(campaigns().stop(business, campaign.getId(), "x".repeat(500)).getStopReason()).hasSize(500);
    }

    @ParameterizedTest
    @EnumSource(value = CampaignStatus.class, names = {"DRAFT", "READY_TO_RECRUIT", "COMPLETED", "CANCELLED"})
    void stopOnlyForActiveCampaign(CampaignStatus status) {
        campaign = campaign(status, PaymentModel.TASK_WEIGHTED, 3);
        assertThatThrownBy(() -> campaigns().stop(business, campaign.getId(), "Dừng sớm"))
                .isInstanceOf(DomainRuleViolationException.class)
                .hasMessageContaining("must be active");
        assertThat(campaign.getStatus()).isEqualTo(status);
    }

    @Test
    void stopOnlyByOwner() {
        Actor other = new Actor(UUID.randomUUID(), UserRole.BUSINESS, UUID.randomUUID(), null);
        assertThatThrownBy(() -> campaigns().stop(other, campaign.getId(), "Dừng sớm"))
                .isNotInstanceOf(DomainRuleViolationException.class);
        assertThat(campaign.getStatus()).isEqualTo(CampaignStatus.ACTIVE);
    }

    @Test
    void stopWithoutWorkspaces() {
        workspaces.clear();
        invitations.clear();
        assertThat(campaigns().stop(business, campaign.getId(), "Dừng sớm").getStatus())
                .isEqualTo(CampaignStatus.CANCELLED);
    }

    @Test
    void cancelStillRejectsActiveCampaign() {
        assertThatThrownBy(() -> campaigns().cancel(business, campaign.getId()))
                .hasMessage("Cannot cancel an active campaign with KOC already onboarded");
    }

    @Test
    void cancelledWorkspaceStillBlocksOtherOperations() {
        Task pending = task(ws, "50", null);
        Task submitted = task(ws, "50", 1000L);
        submitted.start();
        submitted.submit();
        cancel();
        var service = collab();

        assertThatThrownBy(() -> service.createTask(business, ws.getId(), "X", null, deadline(), BigDecimal.ONE,
                null, null)).isInstanceOf(DomainRuleViolationException.class);
        assertThatThrownBy(() -> service.updateTask(business, pending.getId(), "X", null, deadline(),
                new BigDecimal("50"), null, null)).isInstanceOf(DomainRuleViolationException.class);
        assertThatThrownBy(() -> service.deleteTask(business, pending.getId()))
                .isInstanceOf(DomainRuleViolationException.class);
        assertThatThrownBy(() -> service.changeTaskWeight(business, pending.getId(), new BigDecimal("40")))
                .hasMessage("Workspace đã huỷ");
        assertThatThrownBy(() -> service.changeTaskStatus(business, submitted.getId(), TaskAction.COMPLETE))
                .isInstanceOf(DomainRuleViolationException.class);
        assertThatThrownBy(() -> service.recordKpiResult(submitted.getId(), 1000, 0, measured))
                .isInstanceOf(ConflictException.class);
        assertThat(tasks).hasSize(2);
        assertThat(pending.getWeightPercent()).isEqualByComparingTo("50");
        assertThat(submitted.getStatus()).isEqualTo(TaskStatus.SUBMITTED);
    }

    @Test
    void fixedPriceCancelledCampaignFinalizesToo() {
        campaign = campaign(CampaignStatus.ACTIVE, PaymentModel.FIXED, 3);
        Task done = task(ws, "40", null);
        task(ws, "60", null);
        done(done);
        cancel();
        assertThat(collab().finalizeScores(business, ws.getId()).workspace().isScoresFinalized()).isTrue();
    }

    @Test
    void cancelThroughCampaignServiceThenFinalize() {
        campaign = campaign(CampaignStatus.READY_TO_RECRUIT, PaymentModel.TASK_WEIGHTED, 3);
        invitation(InvitationStatus.ACCEPTED);
        Task t = task(ws, "100", null);
        done(t);
        campaigns().cancel(business, campaign.getId());
        assertThat(ws.getStatus()).isEqualTo(WorkspaceStatus.CANCELLED);
        var service = collab();
        service.scoreTask(business, t.getId(), 7);
        assertThat(service.finalizeScores(business, ws.getId()).workspace().isScoresFinalized()).isTrue();
    }

    // ================================================================ (5) complete khi còn task SUBMITTED

    @Test
    void completeBlockedWhileTasksSubmittedAcrossWorkspaces() {
        Workspace other = workspace();
        submittedTask(ws);
        task(ws, "90", null);
        submittedTask(other);
        Task done = task(other, "90", null);
        done(done);

        assertThatThrownBy(() -> campaigns().complete(business, campaign.getId()))
                .isInstanceOf(DomainRuleViolationException.class)
                .hasMessage("Còn 2 nhiệm vụ đã nộp chờ duyệt — duyệt hoặc yêu cầu sửa trước khi kết thúc");
        assertThat(campaign.getStatus()).isEqualTo(CampaignStatus.ACTIVE);
        assertThat(workspaces).extracting(Workspace::getStatus).containsOnly(WorkspaceStatus.ACTIVE);
    }

    @Test
    void completeBlockedWhileActiveWorkspaceWeightIsNot100() {
        Workspace other = workspace();
        Workspace empty = workspace(); // chưa có nhiệm vụ → bỏ qua
        task(ws, "60", null);
        task(ws, "30", null); // 90%
        task(other, "100", null);
        var service = campaigns();
        assertThatThrownBy(() -> service.complete(business, campaign.getId()))
                .isInstanceOf(DomainRuleViolationException.class)
                .hasMessage("Còn 1 workspace có tổng tỷ lệ nhiệm vụ chưa đúng 100%");
        assertThat(campaign.getStatus()).isEqualTo(CampaignStatus.ACTIVE);
        assertThat(workspaces).extracting(Workspace::getStatus).containsOnly(WorkspaceStatus.ACTIVE);
        task(ws, "10", null);
        assertThat(service.complete(business, campaign.getId()).getStatus()).isEqualTo(CampaignStatus.COMPLETED);
        assertThat(empty.getStatus()).isEqualTo(WorkspaceStatus.CLOSED);
    }

    @Test
    void completeReportsSubmittedAndWeightTogether() {
        submittedTask(ws); // 10%
        Workspace other = workspace();
        task(other, "100", null);
        Workspace over = workspace();
        task(over, "50", null);
        assertThatThrownBy(() -> campaigns().complete(business, campaign.getId()))
                .hasMessage("Còn 1 nhiệm vụ đã nộp chờ duyệt — duyệt hoặc yêu cầu sửa trước khi kết thúc; "
                        + "Còn 2 workspace có tổng tỷ lệ nhiệm vụ chưa đúng 100%");
    }

    @Test
    void completeIgnoresWeightOfCancelledOrFinalizedWorkspace() {
        task(ws, "100", null);
        Workspace cancelled = workspace();
        task(cancelled, "40", null);
        cancelled.close(true);
        Workspace finalized = workspace();
        task(finalized, "40", null);
        finalized.finalizeScores(now);
        assertThat(campaigns().complete(business, campaign.getId()).getStatus()).isEqualTo(CampaignStatus.COMPLETED);
    }

    @Test
    void completeChecksWeightForFixedCampaignExceptLegacyWithoutWeights() {
        campaign = campaign(CampaignStatus.ACTIVE, PaymentModel.FIXED, 3);
        task(ws, "70", null);
        assertThatThrownBy(() -> campaigns().complete(business, campaign.getId()))
                .hasMessage("Còn 1 workspace có tổng tỷ lệ nhiệm vụ chưa đúng 100%");

        tasks.clear();
        Task legacy = Task.create(ws.getId(), "Cũ", null, deadline(), null); // giá cố định cũ, không tỷ lệ
        tasks.add(legacy);
        assertThat(campaigns().complete(business, campaign.getId()).getStatus()).isEqualTo(CampaignStatus.COMPLETED);
    }

    @Test
    void weightNullInTaskWeightedWorkspaceBlocksComplete() {
        task(ws, "100", null);
        tasks.add(Task.create(ws.getId(), "Không tỷ lệ", null, deadline(), null));
        assertThatThrownBy(() -> campaigns().complete(business, campaign.getId()))
                .hasMessage("Còn 1 workspace có tổng tỷ lệ nhiệm vụ chưa đúng 100%");
    }

    @Test
    void cancelIsNotBlockedByWeightTotal() {
        campaign = campaign(CampaignStatus.READY_TO_RECRUIT, PaymentModel.TASK_WEIGHTED, 3);
        task(ws, "30", null);
        assertThat(campaigns().cancel(business, campaign.getId()).getStatus()).isEqualTo(CampaignStatus.CANCELLED);
    }

    @Test
    void completeSucceedsOnceSubmittedTasksAreReviewed() {
        Task s = submittedTask(ws);
        task(ws, "90", null);
        var service = campaigns();
        assertThatThrownBy(() -> service.complete(business, campaign.getId()))
                .hasMessageStartingWith("Còn 1 nhiệm vụ đã nộp chờ duyệt");
        s.requestRevision(now); // Business yêu cầu sửa → IN_PROGRESS, không còn chờ duyệt
        assertThat(service.complete(business, campaign.getId()).getStatus()).isEqualTo(CampaignStatus.COMPLETED);
        assertThat(ws.getStatus()).isEqualTo(WorkspaceStatus.CLOSED);
        assertThat(workspaceLocks).containsEntry(ws.getId(), 2); // mỗi lần complete đều khoá workspace trước khi đếm
    }

    @Test
    void completeIgnoresTasksInOtherStatuses() {
        task(ws, "25", null);                         // PENDING
        task(ws, "25", null).start();                 // IN_PROGRESS
        done(task(ws, "25", null));                   // DONE
        Task late = task(ws, "25", null);
        late.markOverdueIfLate(deadline().plusSeconds(1)); // OVERDUE
        assertThat(late.getStatus()).isEqualTo(TaskStatus.OVERDUE);
        assertThat(campaigns().complete(business, campaign.getId()).getStatus()).isEqualTo(CampaignStatus.COMPLETED);
    }

    @Test
    void completeWithoutWorkspacesOrTasks() {
        workspaces.clear();
        assertThat(campaigns().complete(business, campaign.getId()).getStatus()).isEqualTo(CampaignStatus.COMPLETED);
    }

    @ParameterizedTest
    @EnumSource(value = WorkspaceStatus.class, names = {"CLOSED", "CANCELLED"})
    void submittedTaskOnAlreadyClosedWorkspaceStillBlocksComplete(WorkspaceStatus status) {
        Workspace closed = workspace();
        submittedTask(closed);
        closed.close(status == WorkspaceStatus.CANCELLED);
        assertThatThrownBy(() -> campaigns().complete(business, campaign.getId()))
                .hasMessageStartingWith("Còn 1 nhiệm vụ đã nộp chờ duyệt");
        assertThat(campaign.getStatus()).isEqualTo(CampaignStatus.ACTIVE);
    }

    @Test
    void cancelIsNotBlockedBySubmittedTasks() {
        campaign = campaign(CampaignStatus.READY_TO_RECRUIT, PaymentModel.TASK_WEIGHTED, 3);
        submittedTask(ws);
        assertThat(campaigns().cancel(business, campaign.getId()).getStatus()).isEqualTo(CampaignStatus.CANCELLED);
        assertThat(ws.getStatus()).isEqualTo(WorkspaceStatus.CANCELLED);
    }

    @Test
    void completeNonActiveCampaignKeepsOriginalError() {
        campaign = campaign(CampaignStatus.READY_TO_RECRUIT, PaymentModel.TASK_WEIGHTED, 3);
        assertThatThrownBy(() -> campaigns().complete(business, campaign.getId()))
                .isInstanceOf(DomainRuleViolationException.class)
                .hasMessageNotContaining("chờ duyệt");
    }

    @Test
    void submitAfterCompleteIsRejectedBecauseWorkspaceClosed() {
        Task t = task(ws, "100", null);
        t.start();
        campaigns().complete(business, campaign.getId());
        Actor koc = new Actor(UUID.randomUUID(), UserRole.KOC, null, invitations.get(0).getKocId());
        assertThatThrownBy(() -> collab().changeTaskStatus(koc, t.getId(), TaskAction.SUBMIT))
                .isInstanceOf(DomainRuleViolationException.class);
        assertThat(t.getStatus()).isEqualTo(TaskStatus.IN_PROGRESS);
        assertThat(workspaceLocks.get(ws.getId())).isEqualTo(2); // complete + submit đều khoá workspace
    }

    // ================================================================ (6) KPI không bao giờ có số đo

    @ParameterizedTest
    @EnumSource(value = CampaignStatus.class, names = {"COMPLETED", "CANCELLED"})
    void endedCampaignFinalizesUnmeasuredKpiAtZero(CampaignStatus ended) {
        Task unmeasured = task(ws, "50", 1000L);
        Task measuredTask = task(ws, "30", 1000L);
        Task plain = task(ws, "20", null);
        done(unmeasured);
        done(measuredTask);
        done(plain);
        collab().recordKpiResult(measuredTask.getId(), 400, 0, measured);
        plain.score(10);
        end(ended);
        int before = taskSaves;

        assertThat(collab().finalizeScores(business, ws.getId()).workspace().isScoresFinalized()).isTrue();

        assertThat(unmeasured.getAchievedPercent()).isEqualByComparingTo("0");
        assertThat(unmeasured.isAchievedPercentOverridden()).isFalse();
        assertThat(unmeasured.getAchievedPercentReason()).isEqualTo("Không có số đo khi chiến dịch kết thúc");
        assertThat(measuredTask.getAchievedPercent()).isEqualByComparingTo("40");
        assertThat(measuredTask.getAchievedPercentReason()).isNull();
        assertThat(taskSaves - before).isEqualTo(1); // chỉ lưu task được gán 0%
    }

    @Test
    void finalizeLocksTasksBeforeWorkspace() {
        Task kpi = task(ws, "100", 1000L);
        done(kpi);
        end(CampaignStatus.COMPLETED);
        collab().finalizeScores(business, ws.getId());
        // Cùng thứ tự task → workspace như recordKpiResult / scoreTask: không deadlock khi job ghi số đo chạy song song.
        assertThat(taskLocksBeforeWorkspace).containsExactly(0);
        assertThat(workspaceLocks).containsEntry(ws.getId(), 1);
    }

    @Test
    void completedWithinGraceStillWaitsForMeasurement() {
        Task kpi = task(ws, "100", 1000L);
        done(kpi);
        // Kết thúc lúc 2026-12-25 07:00 (giờ VN) → grace 10 ngày tới 2027-01-04 07:00; now = 2027-01-01.
        endAt(CampaignStatus.COMPLETED, Instant.parse("2026-12-25T00:00:00Z"));
        int before = taskSaves;
        assertThatThrownBy(() -> collab().finalizeScores(business, ws.getId()))
                .isInstanceOf(DomainRuleViolationException.class)
                .hasMessage("Còn 1 nhiệm vụ chưa có % KPI — Chờ số đo KPI tới 07:00 04/01/2027 (hoặc chỉnh tay % đạt)");
        assertThat(kpi.getAchievedPercent()).isNull();
        assertThat(taskSaves).isEqualTo(before);
        assertThat(ws.isScoresFinalized()).isFalse();
        // Số đo về trong grace (workspace COMPLETED vẫn nhận) → chốt theo số đo thật.
        collab().recordKpiResult(kpi.getId(), 600, 0, measured);
        assertThat(collab().finalizeScores(business, ws.getId()).workspace().isScoresFinalized()).isTrue();
        assertThat(kpi.getAchievedPercent()).isEqualByComparingTo("60");
        assertThat(kpi.getAchievedPercentReason()).isNull();
    }

    @Test
    void completedGraceBoundaryIsInclusive() {
        Task kpi = task(ws, "100", 1000L);
        done(kpi);
        endAt(CampaignStatus.COMPLETED, now.minus(CollaborationService.DEFAULT_KPI_SETTLE_GRACE).plusNanos(1));
        assertThatThrownBy(() -> collab().finalizeScores(business, ws.getId())).hasMessageContaining("Chờ số đo KPI tới");
        endAt(CampaignStatus.COMPLETED, now.minus(CollaborationService.DEFAULT_KPI_SETTLE_GRACE)); // đúng mốc
        assertThat(collab().finalizeScores(business, ws.getId()).workspace().isScoresFinalized()).isTrue();
        assertThat(kpi.getAchievedPercent()).isEqualByComparingTo("0");
        assertThat(kpi.getAchievedPercentReason()).isEqualTo(Task.UNMEASURED_SETTLE_REASON);
    }

    @Test
    void completedWithinGraceAllowsManualOverrideToFinalize() {
        Task kpi = task(ws, "100", 1000L);
        done(kpi);
        endAt(CampaignStatus.COMPLETED, now.minusSeconds(60));
        collab().overrideAchievedPercent(business, kpi.getId(), new BigDecimal("30"), "KOC xoá bài sau khi đăng");
        assertThat(collab().finalizeScores(business, ws.getId()).workspace().isScoresFinalized()).isTrue();
        assertThat(kpi.getAchievedPercent()).isEqualByComparingTo("30");
    }

    @Test
    void completedWithoutKnownEndTimeWaitsConservatively() {
        Task kpi = task(ws, "100", 1000L);
        done(kpi);
        endAt(CampaignStatus.COMPLETED, null);
        assertThatThrownBy(() -> collab().finalizeScores(business, ws.getId()))
                .hasMessage("Còn 1 nhiệm vụ chưa có % KPI — Chờ số đo KPI");
        assertThat(kpi.getAchievedPercent()).isNull();
    }

    @Test
    void cancelledCampaignSettlesImmediately() {
        Task kpi = task(ws, "100", 1000L);
        done(kpi);
        endAt(CampaignStatus.CANCELLED, now); // vừa huỷ
        assertThat(collab().finalizeScores(business, ws.getId()).workspace().isScoresFinalized()).isTrue();
        assertThat(kpi.getAchievedPercent()).isEqualByComparingTo("0");
    }

    @Test
    void customGraceIsUsedAndNegativeRejected() {
        Task kpi = task(ws, "100", 1000L);
        done(kpi);
        endAt(CampaignStatus.COMPLETED, now.minusSeconds(3600));
        var service = collab();
        service.setKpiSettleGrace(java.time.Duration.ofMinutes(30));
        assertThat(service.finalizeScores(business, ws.getId()).workspace().isScoresFinalized()).isTrue();
        assertThat(kpi.getAchievedPercent()).isEqualByComparingTo("0");
        assertThatThrownBy(() -> service.setKpiSettleGrace(java.time.Duration.ofSeconds(-1)))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> service.setKpiSettleGrace(null)).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void endedCampaignKeepsManualOverride() {
        Task kpi = task(ws, "100", 1000L);
        done(kpi);
        collab().overrideAchievedPercent(business, kpi.getId(), new BigDecimal("55"), "Lý do kiểm thử");
        end(CampaignStatus.COMPLETED);
        collab().finalizeScores(business, ws.getId());
        assertThat(kpi.getAchievedPercent()).isEqualByComparingTo("55");
        assertThat(kpi.isAchievedPercentOverridden()).isTrue();
    }

    @Test
    void activeCampaignStillBlocksUnmeasuredKpi() {
        Task kpi = task(ws, "100", 1000L);
        done(kpi);
        assertThatThrownBy(() -> collab().finalizeScores(business, ws.getId()))
                .hasMessage("Còn 1 nhiệm vụ chưa có % KPI");
        assertThat(kpi.getAchievedPercent()).isNull();
        assertThat(ws.isScoresFinalized()).isFalse();
    }

    @Test
    void endedCampaignDoesNotZeroKpiWhenFinalizeFails() {
        Task kpi = task(ws, "50", 1000L);
        Task plain = task(ws, "40", null);
        done(kpi);
        done(plain);
        end(CampaignStatus.COMPLETED);
        var service = collab();
        // Task thường chưa chấm vẫn chặn → không gán 0% cho task KPI.
        assertThatThrownBy(() -> service.finalizeScores(business, ws.getId()))
                .hasMessage("Còn 1 nhiệm vụ chưa chấm điểm");
        assertThat(kpi.getAchievedPercent()).isNull();
        service.scoreTask(business, plain.getId(), 8);
        // Tổng tỷ lệ 90% → vẫn chặn, vẫn chưa gán.
        assertThatThrownBy(() -> service.finalizeScores(business, ws.getId()))
                .hasMessageContaining("phải đúng 100%");
        assertThat(kpi.getAchievedPercent()).isNull();
    }

    @Test
    void zeroedKpiCannotBeChangedAfterFinalize() {
        Task kpi = task(ws, "100", 500L);
        done(kpi);
        end(CampaignStatus.CANCELLED);
        var service = collab();
        service.finalizeScores(business, ws.getId());
        assertThatThrownBy(() -> service.overrideAchievedPercent(business, kpi.getId(), BigDecimal.TEN, "Lý do kiểm thử"))
                .hasMessageContaining("đã được chốt");
        assertThat(kpi.getAchievedPercent()).isEqualByComparingTo("0");
    }

    @Test
    void settleUnmeasuredKpiOnlyTouchesDoneKpiTaskWithoutPercent() {
        Task notDone = Task.create(ws.getId(), "A", null, deadline(), BigDecimal.TEN, 100L, null);
        notDone.start();
        assertThat(notDone.settleUnmeasuredKpi()).isFalse();
        assertThat(notDone.getAchievedPercent()).isNull();

        Task plain = Task.create(ws.getId(), "B", null, deadline(), BigDecimal.TEN, null, null);
        done(plain);
        assertThat(plain.settleUnmeasuredKpi()).isFalse();
        assertThat(plain.getAchievedPercent()).isNull();

        Task measuredTask = Task.create(ws.getId(), "C", null, deadline(), BigDecimal.TEN, 100L, null);
        done(measuredTask);
        measuredTask.recordKpiResult(50, 0, measured);
        assertThat(measuredTask.settleUnmeasuredKpi()).isFalse();
        assertThat(measuredTask.getAchievedPercent()).isEqualByComparingTo("50");

        Task empty = Task.create(ws.getId(), "D", null, deadline(), BigDecimal.TEN, null, 10L);
        done(empty);
        assertThat(empty.settleUnmeasuredKpi()).isTrue();
        assertThat(empty.getAchievedPercent()).isEqualByComparingTo("0");
        assertThat(empty.getAchievedPercent().scale()).isEqualTo(2);
        assertThat(empty.settleUnmeasuredKpi()).isFalse(); // gọi lại không đổi
    }

    // ================================================================ completed_at làm mốc grace

    @Test
    void completeSetsCompletedAtButStopAndCancelDoNot() {
        campaigns().complete(business, campaign.getId());
        assertThat(campaign.getStatus()).isEqualTo(CampaignStatus.COMPLETED);
        assertThat(campaign.getCompletedAt()).isEqualTo(now);

        campaign = campaign(CampaignStatus.ACTIVE, PaymentModel.TASK_WEIGHTED, 3);
        campaigns().stop(business, campaign.getId(), "Sản phẩm bị thu hồi");
        assertThat(campaign.getCompletedAt()).isNull();

        campaign = campaign(CampaignStatus.READY_TO_RECRUIT, PaymentModel.TASK_WEIGHTED, 3);
        campaigns().cancel(business, campaign.getId());
        assertThat(campaign.getCompletedAt()).isNull();
    }

    @Test
    void graceCountsFromCompletedAtEvenIfUpdatedAtIsLater() {
        Task kpi = task(ws, "100", 1000L);
        done(kpi);
        // Hoàn thành đúng 10 ngày trước (mốc bao gồm); updatedAt bị đẩy tới hôm nay (vd. ghi lại dòng campaign).
        completedAt(now.minus(CollaborationService.DEFAULT_KPI_SETTLE_GRACE), now);
        assertThat(collab().finalizeScores(business, ws.getId()).workspace().isScoresFinalized()).isTrue();
        assertThat(kpi.getAchievedPercent()).isEqualByComparingTo("0");
        assertThat(kpi.getAchievedPercentReason()).isEqualTo(Task.UNMEASURED_SETTLE_REASON);
    }

    @Test
    void graceFromCompletedAtStillWaitsEvenIfUpdatedAtIsOld() {
        Task kpi = task(ws, "100", 1000L);
        done(kpi);
        // Hoàn thành 2026-12-31 00:00Z (07:00 VN) → chờ tới 07:00 10/01/2027, dù updatedAt đã cũ hơn 10 ngày.
        completedAt(Instant.parse("2026-12-31T00:00:00Z"), now.minus(java.time.Duration.ofDays(20)));
        assertThatThrownBy(() -> collab().finalizeScores(business, ws.getId()))
                .hasMessage("Còn 1 nhiệm vụ chưa có % KPI — Chờ số đo KPI tới 07:00 10/01/2027 (hoặc chỉnh tay % đạt)");
        assertThat(kpi.getAchievedPercent()).isNull();
        assertThat(ws.isScoresFinalized()).isFalse();
    }

    @Test
    void graceFromCompletedAtOneNanoBeforeBoundaryWaits() {
        Task kpi = task(ws, "100", 1000L);
        done(kpi);
        completedAt(now.minus(CollaborationService.DEFAULT_KPI_SETTLE_GRACE).plusNanos(1), null);
        assertThatThrownBy(() -> collab().finalizeScores(business, ws.getId())).hasMessageContaining("Chờ số đo KPI tới");
    }

    // ================================================================ chặn thao tác sau khi dừng

    @Test
    void stoppedCampaignBlocksWorkspaceOperationsWithClearMessage() {
        Task pending = task(ws, "50", null);
        Task late = task(ws, "50", null);
        late.markOverdueIfLate(deadline().plusSeconds(1));
        Invitation inv = invitations.stream().filter(i -> i.getId().equals(ws.getInvitationId())).findFirst()
                .orElseThrow();
        Actor koc = new Actor(UUID.randomUUID(), UserRole.KOC, null, inv.getKocId());
        campaigns().stop(business, campaign.getId(), "Sản phẩm bị thu hồi");
        var service = collab();
        String stopped = CollaborationService.CAMPAIGN_STOPPED_MESSAGE;

        assertThatThrownBy(() -> service.confirmAgreement(koc, ws.getId())).hasMessage(stopped);
        assertThatThrownBy(() -> service.reviseTerms(business, ws.getId(), "v2")).hasMessage(stopped);
        assertThatThrownBy(() -> service.createTask(business, ws.getId(), "X", null, deadline(), BigDecimal.ONE,
                null, null)).hasMessage(stopped);
        assertThatThrownBy(() -> service.updateTask(business, pending.getId(), "X", null, deadline(),
                new BigDecimal("50"), null, null)).hasMessage(stopped);
        assertThatThrownBy(() -> service.deleteTask(business, pending.getId())).hasMessage(stopped);
        assertThatThrownBy(() -> service.changeTaskStatus(koc, pending.getId(), TaskAction.START)).hasMessage(stopped);
        assertThatThrownBy(() -> service.extendOverdue(business, late.getId(), deadline().plusSeconds(86_400)))
                .hasMessage(stopped);
        assertThatThrownBy(() -> service.sendMessage(business, ws.getId(), "Xin chào")).hasMessage(stopped);
        assertThat(tasks).hasSize(2);
        assertThat(pending.getStatus()).isEqualTo(TaskStatus.PENDING);
        assertThat(late.getStatus()).isEqualTo(TaskStatus.OVERDUE);
        assertThat(ws.getStatus()).isEqualTo(WorkspaceStatus.CANCELLED);
    }

    /** Phòng thủ: campaign CANCELLED mà workspace còn ACTIVE (dữ liệu lệch) vẫn bị chặn theo trạng thái campaign. */
    @Test
    void cancelledCampaignBlocksEvenIfWorkspaceStillActive() {
        Task pending = task(ws, "50", null);
        campaign = campaign(CampaignStatus.CANCELLED, PaymentModel.TASK_WEIGHTED, 3);
        assertThat(ws.getStatus()).isEqualTo(WorkspaceStatus.ACTIVE);
        var service = collab();
        assertThatThrownBy(() -> service.createTask(business, ws.getId(), "X", null, deadline(), BigDecimal.ONE,
                null, null)).hasMessage(CollaborationService.CAMPAIGN_STOPPED_MESSAGE);
        assertThatThrownBy(() -> service.deleteTask(business, pending.getId()))
                .hasMessage(CollaborationService.CAMPAIGN_STOPPED_MESSAGE);
        assertThat(tasks).contains(pending);
    }

    @Test
    void completedCampaignKeepsWorkspaceClosedError() {
        task(ws, "100", null);
        end(CampaignStatus.COMPLETED);
        assertThatThrownBy(() -> collab().createTask(business, ws.getId(), "X", null, deadline(), BigDecimal.ONE,
                null, null)).hasMessage("Workspace is closed");
    }

    @Test
    void confirmAgreementLocksWorkspace() {
        ws.reviseTerms("v2");
        Invitation inv = invitations.stream().filter(i -> i.getId().equals(ws.getInvitationId())).findFirst()
                .orElseThrow();
        collab().confirmAgreement(new Actor(UUID.randomUUID(), UserRole.KOC, null, inv.getKocId()), ws.getId());
        assertThat(workspaceLocks).containsEntry(ws.getId(), 1);
        assertThat(ws.isKocOnboarded()).isTrue();
    }

    // ================================================================ fixtures

    private Campaign campaign(CampaignStatus status, PaymentModel model, Integer kocQty) {
        return campaign(status, model, kocQty, null);
    }

    private Campaign campaign(CampaignStatus status, PaymentModel model, Integer kocQty, Instant updatedAt) {
        return Campaign.restore(campaign == null ? UUID.randomUUID() : campaign.getId(), "CPNTEST", businessId,
                new CampaignDetails("C", "PR", new BigDecimal("1000000"), kocQty, model,
                        LocalDate.of(2026, 12, 1), LocalDate.of(2027, 2, 1), List.of("tiktok")),
                status, null, List.of(), List.of(), List.of(),
                updatedAt == null ? null : new AuditInfo(updatedAt, null, updatedAt, null));
    }

    /** Kết thúc đã quá grace mặc định (10 ngày) — luật cũ: task KPI chưa có số đo tính 0% khi chốt. */
    private void end(CampaignStatus status) {
        endAt(status, now.minus(CollaborationService.DEFAULT_KPI_SETTLE_GRACE).minusSeconds(1));
    }

    /** Campaign COMPLETED có cột completed_at (khác updatedAt). */
    private void completedAt(Instant completedAt, Instant updatedAt) {
        campaign = Campaign.restore(campaign.getId(), "CPNTEST", businessId, campaign.getDetails(),
                CampaignStatus.COMPLETED, null, List.of(), List.of(), List.of(), null, null, completedAt,
                updatedAt == null ? null : new AuditInfo(updatedAt, null, updatedAt, null));
        workspaces.forEach(w -> w.close(false));
    }

    private void endAt(CampaignStatus status, Instant endedAt) {
        campaign = campaign(status, campaign.getDetails().paymentModel(), 3, endedAt);
        workspaces.forEach(w -> w.close(status == CampaignStatus.CANCELLED));
    }

    private void cancel() {
        end(CampaignStatus.CANCELLED);
    }

    private Invitation invitation(InvitationStatus status) {
        Invitation inv = Invitation.restore(UUID.randomUUID(), campaign.getId(), UUID.randomUUID(), 1_000_000, status,
                now, now.plusSeconds(3600), now, null);
        invitations.add(inv);
        return inv;
    }

    /** Workspace đã xác nhận điều khoản, gắn với 1 lời mời ACCEPTED. */
    private Workspace workspace() {
        Invitation inv = Invitation.restore(UUID.randomUUID(), campaign.getId(), UUID.randomUUID(), 1_000_000,
                InvitationStatus.ACCEPTED, now, now.plusSeconds(3600), now, null);
        invitations.add(inv);
        Workspace w = Workspace.openFor(inv.getId());
        w.confirmAgreement(now);
        workspaces.add(w);
        return w;
    }

    private Task task(Workspace w, String weight, Long kpiViews) {
        Task t = Task.create(w.getId(), "T" + tasks.size(), null, deadline(), new BigDecimal(weight), kpiViews, null);
        tasks.add(t);
        return t;
    }

    private Task submittedTask(Workspace w) {
        Task t = task(w, "10", null);
        t.start();
        t.submit();
        return t;
    }

    private Instant deadline() {
        return now.plusSeconds(86_400);
    }

    private static void done(Task task) {
        task.start();
        task.submit();
        task.complete();
    }

    private CollaborationService collab() {
        return new CollaborationService(campaignRepo(), invitationRepo(), workspaceRepo(), taskRepo(), null, tx(),
                null, null, Clock.fixed(now, ZoneOffset.UTC));
    }

    private CampaignService campaigns() {
        return new CampaignService(campaignRepo(), invitationRepo(), workspaceRepo(), tx(),
                Clock.fixed(now, ZoneOffset.UTC), BusinessReviewPort.ALLOW_ALL, taskRepo());
    }

    private CampaignRepositoryPort campaignRepo() {
        return proxy(CampaignRepositoryPort.class, (name, args) -> switch (name) {
            case "findById", "findByIdForUpdate" -> Optional.of(campaign);
            case "save" -> {
                campaign = (Campaign) args[0];
                yield campaign;
            }
            default -> throw new UnsupportedOperationException(name);
        });
    }

    private InvitationRepositoryPort invitationRepo() {
        return proxy(InvitationRepositoryPort.class, (name, args) -> switch (name) {
            case "findById" -> invitations.stream().filter(i -> i.getId().equals(args[0])).findFirst();
            case "findByCampaignId" -> List.copyOf(invitations);
            case "countByCampaignIdAndStatus" -> invitations.stream().filter(i -> i.getStatus() == args[1]).count();
            case "save" -> args[0];
            default -> throw new UnsupportedOperationException(name);
        });
    }

    private WorkspaceRepositoryPort workspaceRepo() {
        return proxy(WorkspaceRepositoryPort.class, (name, args) -> switch (name) {
            case "findById" -> workspaces.stream().filter(w -> w.getId().equals(args[0])).findFirst();
            case "findByIdForUpdate" -> {
                workspaceLocks.merge((UUID) args[0], 1, Integer::sum);
                yield workspaces.stream().filter(w -> w.getId().equals(args[0])).findFirst();
            }
            case "findByCampaignId" -> List.copyOf(workspaces);
            case "save" -> args[0];
            default -> throw new UnsupportedOperationException(name);
        });
    }

    private TaskRepositoryPort taskRepo() {
        return proxy(TaskRepositoryPort.class, (name, args) -> switch (name) {
            case "findById", "findByIdForUpdate" -> tasks.stream().filter(t -> t.getId().equals(args[0])).findFirst();
            case "findByWorkspaceIdForUpdate" -> {
                taskLocksBeforeWorkspace.add(workspaceLocks.getOrDefault((UUID) args[0], 0));
                yield tasks.stream().filter(t -> t.getWorkspaceId().equals(args[0])).toList();
            }
            case "findByWorkspaceId" -> tasks.stream().filter(t -> t.getWorkspaceId().equals(args[0])).toList();
            case "findByWorkspaceIds" -> {
                @SuppressWarnings("unchecked")
                List<UUID> ids = (List<UUID>) args[0];
                yield tasks.stream().filter(t -> ids.contains(t.getWorkspaceId())).toList();
            }
            case "save" -> {
                taskSaves++;
                Task t = (Task) args[0];
                if (!tasks.contains(t)) tasks.add(t);
                yield t;
            }
            case "delete" -> {
                tasks.removeIf(t -> t.getId().equals(args[0]));
                yield null;
            }
            default -> throw new UnsupportedOperationException(name);
        });
    }

    private static TransactionPort tx() {
        return new TransactionPort() {
            @Override public <T> T inTransaction(Supplier<T> action) { return action.get(); }
        };
    }

    private interface Call { Object invoke(String name, Object[] args); }

    private static <T> T proxy(Class<T> type, Call call) {
        return type.cast(Proxy.newProxyInstance(type.getClassLoader(), new Class<?>[]{type},
                (proxy, method, args) -> call.invoke(method.getName(), args)));
    }
}
