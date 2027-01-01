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
        assertThatThrownBy(() -> service.overrideAchievedPercent(business, t.getId(), BigDecimal.TEN))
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
        assertThatThrownBy(() -> service.overrideAchievedPercent(business, t.getId(), BigDecimal.TEN))
                .hasMessageContaining("đã hoàn thành");
        done(t);
        service.recordKpiResult(t.getId(), 300, 0, measured);
        assertThatThrownBy(() -> service.overrideAchievedPercent(koc, t.getId(), BigDecimal.TEN))
                .isInstanceOf(OperationNotPermittedException.class);
        assertThatThrownBy(() -> service.overrideAchievedPercent(otherBusiness, t.getId(), BigDecimal.TEN))
                .isInstanceOf(OperationNotPermittedException.class);
        assertThat(t.getAchievedPercent()).isEqualByComparingTo("30");

        Task overridden = service.overrideAchievedPercent(business, t.getId(), new BigDecimal("85.5"));
        assertThat(overridden.getAchievedPercent()).isEqualByComparingTo("85.5");
        assertThat(overridden.isAchievedPercentOverridden()).isTrue();
        service.recordKpiResult(t.getId(), 1000, 0, measured.plusSeconds(86_400));
        assertThat(t.getAchievedPercent()).isEqualByComparingTo("85.5");
        assertThat(t.getKpiActualViews()).isEqualTo(1000L);
        assertThatThrownBy(() -> service.overrideAchievedPercent(business, t.getId(), new BigDecimal("101")))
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
        assertThatThrownBy(() -> service.overrideAchievedPercent(business, plain.getId(), BigDecimal.TEN))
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
        service.overrideAchievedPercent(business, kpi.getId(), new BigDecimal("60"));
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

    // ------------------------------------------------------------------ fixtures

    private Workspace workspace;
    private Campaign campaign;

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
                    case "findById", "findByIdForUpdate" ->
                            tasks.stream().filter(t -> t.getId().equals(args[0])).findFirst();
                    default -> throw new UnsupportedOperationException(method.getName());
                });
        TransactionPort tx = new TransactionPort() {
            @Override public <T> T inTransaction(Supplier<T> action) { return action.get(); }
        };
        tasks.clear();
        return new CollaborationService(campaigns, invitations, workspaces, taskRepo, null, tx,
                null, null, Clock.fixed(now, ZoneOffset.UTC));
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
