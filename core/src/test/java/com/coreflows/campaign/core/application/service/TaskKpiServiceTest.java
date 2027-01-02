package com.coreflows.campaign.core.application.service;

import com.coreflows.campaign.core.application.port.in.Actor;
import com.coreflows.campaign.core.application.port.out.Repositories.CampaignRepositoryPort;
import com.coreflows.campaign.core.application.port.out.Repositories.InvitationRepositoryPort;
import com.coreflows.campaign.core.application.port.out.Repositories.TaskRepositoryPort;
import com.coreflows.campaign.core.application.port.out.Repositories.WorkspaceRepositoryPort;
import com.coreflows.campaign.core.application.port.out.TransactionPort;
import com.coreflows.campaign.core.domain.exception.ConflictException;
import com.coreflows.campaign.core.domain.exception.DomainRuleViolationException;
import com.coreflows.campaign.core.domain.exception.NotFoundException;
import com.coreflows.campaign.core.domain.exception.OperationNotPermittedException;
import com.coreflows.campaign.core.domain.model.*;
import org.junit.jupiter.api.Test;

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

/** Task theo KPI (mô hình task_weighted): đặt mục tiêu, nhận số liệu nội bộ, Business chỉnh % đạt, chốt điểm. */
class TaskKpiServiceTest {

    private final Instant now = Instant.parse("2027-01-01T00:00:00Z");
    private final Instant measured = Instant.parse("2027-01-08T02:30:00Z");
    private final UUID businessId = UUID.randomUUID();
    private final UUID kocId = UUID.randomUUID();
    private final Actor business = new Actor(UUID.randomUUID(), UserRole.BUSINESS, businessId, null);
    private final Actor otherBusiness = new Actor(UUID.randomUUID(), UserRole.BUSINESS, UUID.randomUUID(), null);
    private final Actor koc = new Actor(UUID.randomUUID(), UserRole.KOC, null, kocId);
    private final List<Task> tasks = new ArrayList<>();
    private int saves;

    @Test
    void createTaskWithKpiTargetsOnlyForTaskWeighted() {
        var service = service(PaymentModel.TASK_WEIGHTED);
        UUID ws = workspace.getId();
        Task views = service.createTask(business, ws, "A", null, deadline(), new BigDecimal("30"), 10_000L, null);
        Task likes = service.createTask(business, ws, "B", null, deadline(), new BigDecimal("30"), null, 500L);
        Task both = service.createTask(business, ws, "C", null, deadline(), new BigDecimal("20"), 10_000L, 500L);
        Task none = service.createTask(business, ws, "D", null, deadline(), new BigDecimal("20"), null, null);
        assertThat(views.getKpiTargetViews()).isEqualTo(10_000L);
        assertThat(likes.getKpiTargetLikes()).isEqualTo(500L);
        assertThat(both.hasKpi()).isTrue();
        assertThat(none.hasKpi()).isFalse();
        assertThat(tasks).hasSize(4);

        assertThatThrownBy(() -> service(PaymentModel.TASK_WEIGHTED).createTask(business, workspace.getId(), "E",
                null, deadline(), BigDecimal.TEN, 0L, null)).isInstanceOf(DomainRuleViolationException.class);
    }

    @Test
    void fixedCampaignRejectsKpiTargets() {
        var service = service(PaymentModel.FIXED);
        UUID ws = workspace.getId();
        assertThatThrownBy(() -> service.createTask(business, ws, "A", null, deadline(), BigDecimal.TEN, 100L, null))
                .isInstanceOf(DomainRuleViolationException.class).hasMessageContaining("giá cố định");
        Task plain = service.createTask(business, ws, "A", null, deadline(), BigDecimal.TEN, null, null);
        assertThatThrownBy(() -> service.updateTask(business, plain.getId(), "A", null, deadline(), BigDecimal.TEN,
                null, 5L)).hasMessageContaining("giá cố định");
        assertThat(plain.hasKpi()).isFalse();
    }

    @Test
    void updateTaskChangesTargetsOnlyWhilePending() {
        var service = service(PaymentModel.TASK_WEIGHTED);
        UUID ws = workspace.getId();
        Task t = service.createTask(business, ws, "A", null, deadline(), new BigDecimal("50"), 1000L, null);
        Task edited = service.updateTask(business, t.getId(), "A", null, deadline(), new BigDecimal("50"), null, 80L);
        assertThat(edited.getKpiTargetViews()).isNull();
        assertThat(edited.getKpiTargetLikes()).isEqualTo(80L);
        // Bỏ hết mục tiêu → quay về chấm điểm tay.
        assertThat(service.updateTask(business, t.getId(), "A", null, deadline(), new BigDecimal("50"), null, null)
                .hasKpi()).isFalse();
        service.updateTask(business, t.getId(), "A", null, deadline(), new BigDecimal("50"), 1000L, null);

        t.start();
        assertThatThrownBy(() -> service.updateTask(business, t.getId(), "A", null, deadline(), new BigDecimal("50"),
                2000L, null)).hasMessageContaining("chưa bắt đầu");
        assertThat(t.getKpiTargetViews()).isEqualTo(1000L);
    }

    @Test
    void recordKpiResultComputesPercentAndIsIdempotent() {
        var service = service(PaymentModel.TASK_WEIGHTED);
        Task t = service.createTask(business, workspace.getId(), "A", null, deadline(), new BigDecimal("100"),
                10_000L, 800L);
        done(t);
        assertThat(service.recordKpiResult(t.getId(), 12_000, 400, measured)).isTrue();
        assertThat(t.getAchievedPercent()).isEqualByComparingTo("75");
        assertThat(service.recordKpiResult(t.getId(), 12_000, 400, measured)).isTrue();
        assertThat(t.getAchievedPercent()).isEqualByComparingTo("75");
        assertThat(t.getKpiMeasuredAt()).isEqualTo(measured);
        assertThatThrownBy(() -> service.recordKpiResult(t.getId(), -1, 0, measured))
                .isInstanceOf(DomainRuleViolationException.class);
    }

    @Test
    void recordKpiResultSkipsTaskWithoutKpiOrFixedCampaign() {
        var service = service(PaymentModel.TASK_WEIGHTED);
        Task plain = service.createTask(business, workspace.getId(), "A", null, deadline(), new BigDecimal("100"));
        done(plain);
        int before = saves;
        assertThat(service.recordKpiResult(plain.getId(), 100, 10, measured)).isFalse();
        assertThat(plain.getKpiActualViews()).isNull();
        assertThat(saves).isEqualTo(before);

        // Campaign giá cố định: luôn bỏ qua (dữ liệu cũ có mục tiêu cũng không tính).
        var fixed = service(PaymentModel.FIXED);
        Task legacy = Task.create(workspace.getId(), "Cũ", null, deadline(), BigDecimal.TEN, 100L, null);
        tasks.add(legacy);
        assertThat(fixed.recordKpiResult(legacy.getId(), 100, 0, measured)).isFalse();
        assertThat(legacy.getAchievedPercent()).isNull();

        assertThatThrownBy(() -> service.recordKpiResult(UUID.randomUUID(), 1, 1, measured))
                .isInstanceOf(NotFoundException.class);
    }

    @Test
    void recordKpiResultAfterFinalizeOrCancelIsConflict() {
        var service = service(PaymentModel.TASK_WEIGHTED);
        Task t = service.createTask(business, workspace.getId(), "A", null, deadline(), new BigDecimal("100"),
                1000L, null);
        done(t);
        service.recordKpiResult(t.getId(), 500, 0, measured);
        service.finalizeScores(business, workspace.getId());
        assertThatThrownBy(() -> service.recordKpiResult(t.getId(), 1000, 0, measured))
                .isInstanceOf(ConflictException.class);
        assertThat(t.getAchievedPercent()).isEqualByComparingTo("50");
        assertThatThrownBy(() -> service.overrideAchievedPercent(business, t.getId(), BigDecimal.TEN, "Lý do kiểm thử"))
                .hasMessageContaining("đã được chốt");
        assertThat(t.getAchievedPercent()).isEqualByComparingTo("50");

        var cancelled = service(PaymentModel.TASK_WEIGHTED);
        Task c = cancelled.createTask(business, workspace.getId(), "B", null, deadline(), new BigDecimal("100"),
                1000L, null);
        done(c);
        workspace.close(true);
        assertThatThrownBy(() -> cancelled.recordKpiResult(c.getId(), 1000, 0, measured))
                .isInstanceOf(ConflictException.class);
    }

    @Test
    void businessOwnerOverridesPercentAndLaterMeasurementKeepsIt() {
        var service = service(PaymentModel.TASK_WEIGHTED);
        Task t = service.createTask(business, workspace.getId(), "A", null, deadline(), new BigDecimal("100"),
                1000L, null);
        assertThatThrownBy(() -> service.overrideAchievedPercent(business, t.getId(), BigDecimal.TEN, "Lý do kiểm thử"))
                .hasMessageContaining("đã hoàn thành");
        done(t);
        service.recordKpiResult(t.getId(), 300, 0, measured);
        assertThatThrownBy(() -> service.overrideAchievedPercent(koc, t.getId(), BigDecimal.TEN, "Lý do kiểm thử"))
                .isInstanceOf(OperationNotPermittedException.class);
        assertThatThrownBy(() -> service.overrideAchievedPercent(otherBusiness, t.getId(), BigDecimal.TEN, "Lý do kiểm thử"))
                .isInstanceOf(OperationNotPermittedException.class);
        assertThat(t.getAchievedPercent()).isEqualByComparingTo("30");

        Task overridden = service.overrideAchievedPercent(business, t.getId(), new BigDecimal("85.5"), "Lý do kiểm thử");
        assertThat(overridden.getAchievedPercent()).isEqualByComparingTo("85.5");
        assertThat(overridden.isAchievedPercentOverridden()).isTrue();
        service.recordKpiResult(t.getId(), 1000, 0, measured.plusSeconds(86_400));
        assertThat(t.getAchievedPercent()).isEqualByComparingTo("85.5");
        assertThat(t.getKpiActualViews()).isEqualTo(1000L);
        assertThatThrownBy(() -> service.overrideAchievedPercent(business, t.getId(), new BigDecimal("101"), "Lý do kiểm thử"))
                .isInstanceOf(DomainRuleViolationException.class);
    }

    @Test
    void kpiTaskCannotBeScoredAndPlainTaskCannotBeOverridden() {
        var service = service(PaymentModel.TASK_WEIGHTED);
        UUID ws = workspace.getId();
        Task kpi = service.createTask(business, ws, "A", null, deadline(), new BigDecimal("50"), 1000L, null);
        Task plain = service.createTask(business, ws, "B", null, deadline(), new BigDecimal("50"));
        done(kpi);
        done(plain);
        assertThatThrownBy(() -> service.scoreTask(business, kpi.getId(), 8))
                .hasMessage("Nhiệm vụ theo KPI: chỉnh % đạt thay vì chấm điểm");
        assertThatThrownBy(() -> service.overrideAchievedPercent(business, plain.getId(), BigDecimal.TEN, "Lý do kiểm thử"))
                .hasMessageContaining("không có mục tiêu KPI");
    }

    @Test
    void finalizeNeedsPercentForKpiTasksAndScoreForOthers() {
        var service = service(PaymentModel.TASK_WEIGHTED);
        UUID ws = workspace.getId();
        Task kpi = service.createTask(business, ws, "A", null, deadline(), new BigDecimal("60"), null, 100L);
        Task plain = service.createTask(business, ws, "B", null, deadline(), new BigDecimal("40"));
        done(kpi);
        done(plain);
        assertThatThrownBy(() -> service.finalizeScores(business, ws))
                .hasMessage("Còn 1 nhiệm vụ chưa chấm điểm, 1 nhiệm vụ chưa có % KPI");
        service.scoreTask(business, plain.getId(), 7);
        assertThatThrownBy(() -> service.finalizeScores(business, ws))
                .hasMessage("Còn 1 nhiệm vụ chưa có % KPI");
        service.recordKpiResult(kpi.getId(), 0, 0, measured); // 0% vẫn là đã có kết quả
        assertThat(service.finalizeScores(business, ws).workspace().isScoresFinalized()).isTrue();
    }

    @Test
    void finalizeAcceptsOverrideWithoutMeasurement() {
        var service = service(PaymentModel.TASK_WEIGHTED);
        UUID ws = workspace.getId();
        Task kpi = service.createTask(business, ws, "A", null, deadline(), new BigDecimal("100"), 1000L, 100L);
        done(kpi);
        assertThatThrownBy(() -> service.finalizeScores(business, ws)).hasMessageContaining("chưa có % KPI");
        service.overrideAchievedPercent(business, kpi.getId(), new BigDecimal("60"), "Lý do kiểm thử");
        assertThat(service.finalizeScores(business, ws).workspace().isScoresFinalized()).isTrue();
    }

    @Test
    void endedCampaignCountsUnfinishedKpiTaskAsZeroWithoutPercent() {
        var service = service(PaymentModel.TASK_WEIGHTED);
        UUID ws = workspace.getId();
        Task kpi = service.createTask(business, ws, "A", null, deadline(), new BigDecimal("50"), 1000L, null);
        Task other = service.createTask(business, ws, "B", null, deadline(), new BigDecimal("50"), 1000L, null);
        done(other);
        service.recordKpiResult(other.getId(), 2000, 0, measured);
        kpi.start();
        completeCampaign();
        assertThat(service.finalizeScores(business, ws).workspace().isScoresFinalized()).isTrue();
        assertThat(kpi.getAchievedPercent()).isNull();
    }

    @Test
    void overrideBelowMeasurementNeedsReasonThroughService() {
        var service = service(PaymentModel.TASK_WEIGHTED);
        Task t = service.createTask(business, workspace.getId(), "A", null, deadline(), new BigDecimal("100"),
                1000L, null);
        done(t);
        service.recordKpiResult(t.getId(), 700, 0, measured); // 70%
        int before = saves;
        assertThatThrownBy(() -> service.overrideAchievedPercent(business, t.getId(), new BigDecimal("60"), null))
                .isInstanceOf(DomainRuleViolationException.class).hasMessageContaining("nhập lý do");
        assertThatThrownBy(() -> service.overrideAchievedPercent(business, t.getId(), new BigDecimal("60"), "abc"))
                .hasMessageContaining("từ 5 đến 500");
        assertThat(saves).isEqualTo(before); // lỗi thì không lưu
        assertThat(t.getAchievedPercent()).isEqualByComparingTo("70");

        Task lowered = service.overrideAchievedPercent(business, t.getId(), new BigDecimal("60"), "  Đăng trễ 2 ngày ");
        assertThat(lowered.getAchievedPercentReason()).isEqualTo("Đăng trễ 2 ngày");
        Task raised = service.overrideAchievedPercent(business, t.getId(), new BigDecimal("75"), null);
        assertThat(raised.getAchievedPercentReason()).isNull();
    }

    @Test
    void overrideWithoutMeasurementNeedsReasonThroughService() {
        var service = service(PaymentModel.TASK_WEIGHTED);
        Task t = service.createTask(business, workspace.getId(), "A", null, deadline(), new BigDecimal("100"),
                1000L, null);
        done(t);
        assertThatThrownBy(() -> service.overrideAchievedPercent(business, t.getId(), new BigDecimal("100"), null))
                .hasMessageContaining("Chưa có số đo");
        assertThat(t.getAchievedPercent()).isNull();
    }

    @Test
    void overdueFromPendingTaskCanBeUpdatedAndReturnsToPending() {
        var service = service(PaymentModel.TASK_WEIGHTED);
        Task t = service.createTask(business, workspace.getId(), "A", null, now.minusSeconds(60),
                new BigDecimal("50"), 1000L, null);
        assertThat(t.markOverdueIfLate(now)).isTrue();

        Task edited = service.updateTask(business, t.getId(), "A2", "mô tả", deadline(), new BigDecimal("40"),
                2000L, null);
        assertThat(edited.getStatus()).isEqualTo(TaskStatus.PENDING);
        assertThat(edited.getTitle()).isEqualTo("A2");
        assertThat(edited.getWeightPercent()).isEqualByComparingTo("40");
        assertThat(edited.getKpiTargetViews()).isEqualTo(2000L);
        assertThatThrownBy(() -> service.updateTask(otherBusiness, t.getId(), "X", null, deadline(),
                new BigDecimal("40"), null, null)).isInstanceOf(OperationNotPermittedException.class);
    }

    @Test
    void overdueFromPendingKeepsOverdueWhenDeadlineStillPast() {
        var service = service(PaymentModel.TASK_WEIGHTED);
        Task t = service.createTask(business, workspace.getId(), "A", null, now.minusSeconds(60),
                new BigDecimal("50"));
        t.markOverdueIfLate(now);
        Task edited = service.updateTask(business, t.getId(), "A2", null, now.minusSeconds(1), new BigDecimal("50"),
                null, null);
        assertThat(edited.getStatus()).isEqualTo(TaskStatus.OVERDUE);
        assertThat(edited.isNotStarted()).isTrue();
    }

    @Test
    void overdueFromPendingTaskCanBeDeletedButNotFromInProgress() {
        var service = service(PaymentModel.TASK_WEIGHTED);
        Task neverStarted = service.createTask(business, workspace.getId(), "A", null, now.minusSeconds(60),
                new BigDecimal("50"));
        Task started = service.createTask(business, workspace.getId(), "B", null, now.minusSeconds(60),
                new BigDecimal("50"));
        started.start();
        neverStarted.markOverdueIfLate(now);
        started.markOverdueIfLate(now);

        assertThatThrownBy(() -> service.deleteTask(koc, neverStarted.getId()))
                .isInstanceOf(OperationNotPermittedException.class);
        service.deleteTask(business, neverStarted.getId());
        assertThat(tasks).extracting(Task::getId).doesNotContain(neverStarted.getId());

        assertThatThrownBy(() -> service.deleteTask(business, started.getId())).hasMessageContaining("chưa bắt đầu");
        assertThatThrownBy(() -> service.updateTask(business, started.getId(), "B2", null, deadline(),
                new BigDecimal("50"), null, null)).hasMessageContaining("chưa bắt đầu");
        assertThat(tasks).extracting(Task::getId).contains(started.getId());
        assertThat(started.getTitle()).isEqualTo("B");
    }

    @Test
    void overdueFromPendingWithKocDraftCannotBeDeleted() {
        var service = service(PaymentModel.TASK_WEIGHTED);
        Task late = service.createTask(business, workspace.getId(), "A", null, now.minusSeconds(60),
                new BigDecimal("50"));
        late.markOverdueIfLate(now);
        draftLookup = id -> {
            draftLookups.add(id);
            return true;
        };

        assertThatThrownBy(() -> service.deleteTask(business, late.getId()))
                .isInstanceOf(DomainRuleViolationException.class)
                .hasMessage(CollaborationService.TASK_HAS_DRAFT_MESSAGE);
        assertThat(draftLookups).containsExactly(late.getId());
        assertThat(tasks).contains(late);
        // Sửa vẫn được như trước (chỉ chặn xoá).
        assertThat(service.updateTask(business, late.getId(), "A2", null, deadline(), new BigDecimal("50"), null, null)
                .getStatus()).isEqualTo(TaskStatus.PENDING);
    }

    @Test
    void overdueFromPendingDeleteBlockedWhenContentUnavailable() {
        var service = service(PaymentModel.TASK_WEIGHTED);
        Task late = service.createTask(business, workspace.getId(), "A", null, now.minusSeconds(60),
                new BigDecimal("50"));
        late.markOverdueIfLate(now);
        draftLookup = id -> {
            throw new com.coreflows.campaign.core.domain.exception.DependencyUnavailableException("content down");
        };
        assertThatThrownBy(() -> service.deleteTask(business, late.getId()))
                .isInstanceOf(com.coreflows.campaign.core.domain.exception.DependencyUnavailableException.class);
        assertThat(tasks).contains(late);

        // Chưa nối content-service (port null) cũng chặn, không xoá liều.
        var unwired = service(PaymentModel.TASK_WEIGHTED);
        unwired.setTaskDrafts(null);
        Task late2 = unwired.createTask(business, workspace.getId(), "B", null, now.minusSeconds(60),
                new BigDecimal("50"));
        late2.markOverdueIfLate(now);
        assertThatThrownBy(() -> unwired.deleteTask(business, late2.getId()))
                .isInstanceOf(com.coreflows.campaign.core.domain.exception.DependencyUnavailableException.class);
        assertThat(tasks).contains(late2);
    }

    @Test
    void pendingTaskWithKocDraftCannotBeDeleted() {
        var service = service(PaymentModel.TASK_WEIGHTED);
        Task pending = service.createTask(business, workspace.getId(), "A", null, deadline(), new BigDecimal("50"));
        draftLookup = id -> true;
        assertThatThrownBy(() -> service.deleteTask(business, pending.getId()))
                .hasMessage(CollaborationService.TASK_HAS_DRAFT_MESSAGE);
        assertThat(tasks).contains(pending);

        draftLookup = id -> false;
        service.deleteTask(business, pending.getId());
        assertThat(tasks).doesNotContain(pending);
    }

    /** Lách bằng cách dời hạn (OVERDUE → PENDING) rồi xoá vẫn bị chặn. */
    @Test
    void overdueWithDraftEditedBackToPendingStillCannotBeDeleted() {
        var service = service(PaymentModel.TASK_WEIGHTED);
        Task late = service.createTask(business, workspace.getId(), "A", null, now.minusSeconds(60),
                new BigDecimal("50"));
        late.markOverdueIfLate(now);
        draftLookup = id -> true;
        service.updateTask(business, late.getId(), "A", null, deadline(), new BigDecimal("50"), null, null);
        assertThat(late.getStatus()).isEqualTo(TaskStatus.PENDING);
        assertThatThrownBy(() -> service.deleteTask(business, late.getId()))
                .hasMessage(CollaborationService.TASK_HAS_DRAFT_MESSAGE);
        assertThat(tasks).contains(late);
    }

    @Test
    void nonOwnerRejectedBeforeAskingContent() {
        var service = service(PaymentModel.TASK_WEIGHTED);
        Task pending = service.createTask(business, workspace.getId(), "A", null, deadline(), new BigDecimal("50"));
        draftLookup = id -> {
            throw new AssertionError("không phải chủ campaign: 403 trước, không hỏi content-service");
        };
        assertThatThrownBy(() -> service.deleteTask(otherBusiness, pending.getId()))
                .isInstanceOf(OperationNotPermittedException.class);
        assertThat(tasks).contains(pending);
    }

    @Test
    void overdueFromInProgressRejectedBeforeAskingContent() {
        var service = service(PaymentModel.TASK_WEIGHTED);
        Task started = service.createTask(business, workspace.getId(), "A", null, now.minusSeconds(60),
                new BigDecimal("50"));
        started.start();
        started.markOverdueIfLate(now);
        draftLookup = id -> {
            throw new AssertionError("task đã bắt đầu bị chặn trước, không hỏi content-service");
        };
        assertThatThrownBy(() -> service.deleteTask(business, started.getId())).hasMessageContaining("chưa bắt đầu");
    }

    @Test
    void overdueFromPendingCannotBeEditedAfterScoresFinalized() {
        var service = service(PaymentModel.TASK_WEIGHTED);
        Task done = service.createTask(business, workspace.getId(), "A", null, deadline(), new BigDecimal("100"));
        done(done);
        service.scoreTask(business, done.getId(), 8);
        service.finalizeScores(business, workspace.getId());
        Task late = Task.create(workspace.getId(), "B", null, now.minusSeconds(60), new BigDecimal("10"));
        late.markOverdueIfLate(now);
        tasks.add(late);
        assertThatThrownBy(() -> service.deleteTask(business, late.getId())).hasMessageContaining("đã được chốt");
        assertThat(tasks).contains(late);
    }

    // ------------------------------------------------------------------ fixtures

    private Workspace workspace;
    private Campaign campaign;
    /** content-service giả: mặc định task chưa có bản nháp. */
    private com.coreflows.campaign.core.application.port.out.TaskDraftLookupPort draftLookup = id -> false;
    private final List<UUID> draftLookups = new ArrayList<>();

    private CollaborationService service(PaymentModel model) {
        campaign = Campaign.draft(businessId, "CPNTEST",
                new CampaignDetails("Fixture", null, null, null, model, null, null, List.of()));
        Invitation invitation = Invitation.send(campaign.getId(), kocId, 1_000_000, now.plusSeconds(3600), now);
        workspace = Workspace.openFor(invitation.getId());
        var campaigns = (CampaignRepositoryPort) Proxy.newProxyInstance(getClass().getClassLoader(),
                new Class<?>[]{CampaignRepositoryPort.class}, (proxy, method, args) -> Optional.of(campaign));
        var invitations = stub(InvitationRepositoryPort.class, Optional.of(invitation));
        var workspaces = (WorkspaceRepositoryPort) Proxy.newProxyInstance(getClass().getClassLoader(),
                new Class<?>[]{WorkspaceRepositoryPort.class}, (proxy, method, args) ->
                        method.getName().equals("save") ? args[0] : Optional.of(workspace));
        var taskRepo = (TaskRepositoryPort) Proxy.newProxyInstance(getClass().getClassLoader(),
                new Class<?>[]{TaskRepositoryPort.class}, (proxy, method, args) -> switch (method.getName()) {
                    case "save" -> {
                        saves++;
                        Task t = (Task) args[0];
                        tasks.removeIf(x -> x.getId().equals(t.getId()));
                        tasks.add(t);
                        yield t;
                    }
                    case "findByWorkspaceId", "findByWorkspaceIdForUpdate" -> List.copyOf(tasks);
                    case "delete" -> {
                        tasks.removeIf(x -> x.getId().equals(args[0]));
                        yield null;
                    }
                    case "findById", "findByIdForUpdate" ->
                            tasks.stream().filter(t -> t.getId().equals(args[0])).findFirst();
                    default -> throw new UnsupportedOperationException(method.getName());
                });
        TransactionPort tx = new TransactionPort() {
            @Override public <T> T inTransaction(Supplier<T> action) { return action.get(); }
        };
        tasks.clear();
        var service = new CollaborationService(campaigns, invitations, workspaces, taskRepo, null, tx,
                null, null, Clock.fixed(now, ZoneOffset.UTC));
        service.setTaskDrafts(id -> draftLookup.hasDrafts(id));
        return service;
    }

    private Instant deadline() {
        return now.plusSeconds(86_400);
    }

    private void completeCampaign() {
        campaign = Campaign.restore(campaign.getId(), campaign.getCode(), businessId, campaign.getDetails(),
                CampaignStatus.COMPLETED, null, List.of(), List.of(), List.of(), null);
        workspace.close(false);
    }

    private static void done(Task task) {
        task.start();
        task.submit();
        task.complete();
    }

    private static <T> T stub(Class<T> type, Object result) {
        return type.cast(Proxy.newProxyInstance(type.getClassLoader(), new Class<?>[]{type},
                (proxy, method, args) -> result));
    }
}
