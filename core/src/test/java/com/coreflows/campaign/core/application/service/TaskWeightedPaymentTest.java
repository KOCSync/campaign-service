package com.coreflows.campaign.core.application.service;

import com.coreflows.campaign.core.application.port.in.Actor;
import com.coreflows.campaign.core.application.port.in.CollaborationUseCase.TaskAction;
import com.coreflows.campaign.core.application.port.out.Repositories.CampaignRepositoryPort;
import com.coreflows.campaign.core.application.port.out.Repositories.InvitationRepositoryPort;
import com.coreflows.campaign.core.application.port.out.Repositories.TaskRepositoryPort;
import com.coreflows.campaign.core.application.port.out.Repositories.WorkspaceRepositoryPort;
import com.coreflows.campaign.core.application.port.out.TransactionPort;
import com.coreflows.campaign.core.domain.exception.DomainRuleViolationException;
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

/** Mô hình chi trả theo tỷ lệ task: tỷ lệ % mỗi task, tổng 100%, điểm 0–10, chốt điểm. */
class TaskWeightedPaymentTest {

    private final Instant now = Instant.parse("2026-12-08T00:00:00Z");
    private final UUID businessId = UUID.randomUUID();
    private final UUID kocId = UUID.randomUUID();
    private final Actor business = new Actor(UUID.randomUUID(), UserRole.BUSINESS, businessId, null);
    private final Actor koc = new Actor(UUID.randomUUID(), UserRole.KOC, null, kocId);
    private final List<Task> tasks = new ArrayList<>();

    @Test
    void createTaskNeedsWeightAndTotalNeverExceeds100() {
        var service = service(PaymentModel.TASK_WEIGHTED);
        UUID ws = workspace.getId();

        assertThatThrownBy(() -> service.createTask(business, ws, "Video 1", null, deadline(), null))
                .isInstanceOf(DomainRuleViolationException.class).hasMessageContaining("tỷ lệ");
        service.createTask(business, ws, "Video 1", null, deadline(), new BigDecimal("60"));
        assertThatThrownBy(() -> service.createTask(business, ws, "Video 2", null, deadline(), new BigDecimal("40.01")))
                .isInstanceOf(DomainRuleViolationException.class).hasMessageContaining("còn lại 40%");
        Task second = service.createTask(business, ws, "Video 2", null, deadline(), new BigDecimal("40"));
        assertThat(second.getWeightPercent()).isEqualByComparingTo("40");
        assertThatThrownBy(() -> service.createTask(business, ws, "Story", null, deadline(), new BigDecimal("1")))
                .isInstanceOf(DomainRuleViolationException.class);

        // Đổi tỷ lệ: tính tổng không gồm chính task đó.
        assertThat(service.changeTaskWeight(business, second.getId(), new BigDecimal("30")).getWeightPercent())
                .isEqualByComparingTo("30");
        assertThatThrownBy(() -> service.changeTaskWeight(business, second.getId(), new BigDecimal("41")))
                .isInstanceOf(DomainRuleViolationException.class);
        assertThatThrownBy(() -> service.createTask(koc, ws, "X", null, deadline(), BigDecimal.TEN))
                .isInstanceOf(OperationNotPermittedException.class);
    }

    @Test
    void fixedPriceCampaignNeedsWeightsTotal100ButNoScoring() {
        var service = service(PaymentModel.FIXED);
        UUID ws = workspace.getId();
        assertThatThrownBy(() -> service.createTask(business, ws, "Video", null, deadline(), null))
                .isInstanceOf(DomainRuleViolationException.class).hasMessageContaining("tỷ lệ");
        Task task = service.createTask(business, ws, "Video", null, deadline(), new BigDecimal("50"));
        assertThat(task.getWeightPercent()).isEqualByComparingTo("50");
        assertThatThrownBy(() -> service.createTask(business, ws, "Story", null, deadline(), new BigDecimal("60")))
                .isInstanceOf(DomainRuleViolationException.class).hasMessageContaining("còn lại 50%");
        done(task);
        assertThatThrownBy(() -> service.scoreTask(business, task.getId(), 8))
                .isInstanceOf(DomainRuleViolationException.class).hasMessageContaining("giá cố định");
        assertThatThrownBy(() -> service.finalizeScores(business, ws)).hasMessageContaining("đúng 100%");

        // Task chưa xong vẫn chốt được (tính 0%); chốt rồi thì khoá tỷ lệ.
        service.createTask(business, ws, "Story", null, deadline(), new BigDecimal("50"));
        assertThat(service.finalizeScores(business, ws).workspace().isScoresFinalized()).isTrue();
        assertThatThrownBy(() -> service.changeTaskWeight(business, task.getId(), BigDecimal.TEN))
                .hasMessageContaining("đã được chốt");
    }

    @Test
    void legacyFixedTasksWithoutWeightsCanStillBeFinalized() {
        var service = service(PaymentModel.FIXED);
        tasks.add(Task.create(workspace.getId(), "Cũ", null, deadline()));
        assertThat(service.finalizeScores(business, workspace.getId()).workspace().isScoresFinalized()).isTrue();
    }

    @Test
    void scoreOnlyDoneTasksThenFinalizeLocksEverything() {
        var service = service(PaymentModel.TASK_WEIGHTED);
        UUID ws = workspace.getId();
        Task a = service.createTask(business, ws, "Video", null, deadline(), new BigDecimal("70"));
        Task b = service.createTask(business, ws, "Story", null, deadline(), new BigDecimal("20"));

        assertThatThrownBy(() -> service.scoreTask(business, a.getId(), 8))
                .isInstanceOf(DomainRuleViolationException.class).hasMessageContaining("đã hoàn thành");
        done(a);
        assertThatThrownBy(() -> service.scoreTask(business, a.getId(), 11))
                .isInstanceOf(DomainRuleViolationException.class);
        service.scoreTask(business, a.getId(), 6);
        assertThat(service.scoreTask(business, a.getId(), 8).getScore()).isEqualTo(8); // chấm lại được

        assertThatThrownBy(() -> service.finalizeScores(business, ws)).hasMessageContaining("chưa hoàn thành");
        done(b);
        assertThatThrownBy(() -> service.finalizeScores(business, ws)).hasMessageContaining("chưa chấm điểm");
        service.scoreTask(business, b.getId(), 10);
        assertThatThrownBy(() -> service.finalizeScores(business, ws)).hasMessageContaining("đúng 100%")
                .hasMessageContaining("90%");
        service.changeTaskWeight(business, b.getId(), new BigDecimal("30"));
        assertThatThrownBy(() -> service.finalizeScores(koc, ws)).isInstanceOf(OperationNotPermittedException.class);

        Instant finalizedAt = service.finalizeScores(business, ws).workspace().getScoresFinalizedAt();
        assertThat(finalizedAt).isEqualTo(now);
        assertThat(service.finalizeScores(business, ws).workspace().getScoresFinalizedAt()).isEqualTo(finalizedAt);
        assertThatThrownBy(() -> service.scoreTask(business, a.getId(), 9)).hasMessageContaining("đã được chốt");
        assertThatThrownBy(() -> service.changeTaskWeight(business, a.getId(), BigDecimal.TEN))
                .hasMessageContaining("đã được chốt");
        assertThatThrownBy(() -> service.createTask(business, ws, "Thêm", null, deadline(), BigDecimal.ONE))
                .hasMessageContaining("đã được chốt");
    }

    @Test
    void businessEditsAndDeletesOnlyTasksNotStarted() {
        var service = service(PaymentModel.FIXED);
        UUID ws = workspace.getId();
        Task a = service.createTask(business, ws, "A", null, deadline(), new BigDecimal("60"));
        Task b = service.createTask(business, ws, "B", null, deadline(), new BigDecimal("40"));

        Task edited = service.updateTask(business, a.getId(), "A mới", "mô tả", deadline(), new BigDecimal("50"), null, null);
        assertThat(edited.getTitle()).isEqualTo("A mới");
        assertThat(edited.getWeightPercent()).isEqualByComparingTo("50");
        assertThatThrownBy(() -> service.updateTask(business, a.getId(), "A", null, deadline(), new BigDecimal("61"), null, null))
                .hasMessageContaining("vượt 100%");
        assertThat(a.getTitle()).isEqualTo("A mới"); // lỗi tổng % thì không đổi gì

        b.start();
        assertThatThrownBy(() -> service.updateTask(business, b.getId(), "B", null, deadline(), new BigDecimal("40"), null, null))
                .hasMessageContaining("chưa bắt đầu");
        assertThatThrownBy(() -> service.deleteTask(business, b.getId())).hasMessageContaining("chưa bắt đầu");

        service.deleteTask(business, a.getId());
        assertThat(tasks).extracting(Task::getId).containsExactly(b.getId());
    }

    @Test
    void overdueTaskBlocksWeightedFinalizeUntilCampaignEnds() {
        var service = service(PaymentModel.TASK_WEIGHTED);
        UUID ws = workspace.getId();
        Task a = service.createTask(business, ws, "Video", null, deadline(), new BigDecimal("70"));
        Task b = service.createTask(business, ws, "Story", null, deadline(), new BigDecimal("30"));
        done(a);
        service.scoreTask(business, a.getId(), 8);
        b.start();
        assertThat(b.markOverdueIfLate(deadline().plusSeconds(1))).isTrue(); // KOC bỏ dở, quá hạn

        // Chiến dịch còn chạy: KOC còn nộp trễ / Business còn gia hạn được → chưa chốt.
        assertThatThrownBy(() -> service.finalizeScores(business, ws)).hasMessageContaining("chưa hoàn thành");

        // Chiến dịch kết thúc (COMPLETED, workspace đóng): task chưa xong tính 0%, không cần chấm điểm → chốt được để trả phần đã làm.
        completeCampaign();
        assertThat(service.finalizeScores(business, ws).workspace().isScoresFinalized()).isTrue();
        assertThat(b.getScore()).isNull();
    }

    @Test
    void endedWeightedCampaignStillNeedsDoneTasksScored() {
        var service = service(PaymentModel.TASK_WEIGHTED);
        UUID ws = workspace.getId();
        Task a = service.createTask(business, ws, "Video", null, deadline(), new BigDecimal("70"));
        service.createTask(business, ws, "Story", null, deadline(), new BigDecimal("30"));
        done(a);
        completeCampaign();
        assertThatThrownBy(() -> service.finalizeScores(business, ws)).hasMessageContaining("1 nhiệm vụ chưa chấm điểm");
    }

    @Test
    void taskCannotBecomeDoneAfterScoresFinalized() {
        var service = service(PaymentModel.FIXED);
        UUID ws = workspace.getId();
        Task a = service.createTask(business, ws, "Video", null, deadline(), new BigDecimal("60"));
        Task b = service.createTask(business, ws, "Story", null, deadline(), new BigDecimal("40"));
        done(a);
        b.start();
        b.submit();
        service.finalizeScores(business, ws); // giá cố định: B chưa xong tính 0%
        assertThatThrownBy(() -> service.changeTaskStatus(business, b.getId(), TaskAction.COMPLETE))
                .hasMessageContaining("đã được chốt");
        assertThat(b.getStatus()).isEqualTo(TaskStatus.SUBMITTED);
    }

    @Test
    void startedTaskWeightCanOnlyIncrease() {
        var service = service(PaymentModel.TASK_WEIGHTED);
        UUID ws = workspace.getId();
        Task a = service.createTask(business, ws, "A", null, deadline(), new BigDecimal("70"));
        Task b = service.createTask(business, ws, "B", null, deadline(), new BigDecimal("20"));

        // Chưa bắt đầu: giảm thoải mái.
        assertThat(service.changeTaskWeight(business, a.getId(), new BigDecimal("60")).getWeightPercent())
                .isEqualByComparingTo("60");
        service.changeTaskWeight(business, a.getId(), new BigDecimal("70"));

        // Đã DONE + chấm điểm: không giảm được (chặn dồn % khỏi task làm tốt), tăng thì được.
        done(a);
        done(b);
        service.scoreTask(business, a.getId(), 10);
        service.scoreTask(business, b.getId(), 2);
        assertThatThrownBy(() -> service.changeTaskWeight(business, a.getId(), new BigDecimal("30")))
                .isInstanceOf(DomainRuleViolationException.class).hasMessageContaining("không được giảm");
        assertThat(a.getWeightPercent()).isEqualByComparingTo("70");
        assertThat(service.changeTaskWeight(business, b.getId(), new BigDecimal("30")).getWeightPercent())
                .isEqualByComparingTo("30");
        assertThat(service.finalizeScores(business, ws).workspace().isScoresFinalized()).isTrue();

        // Đang làm (IN_PROGRESS) cũng không giảm được.
        Task c = Task.create(ws, "C", null, deadline(), new BigDecimal("10"));
        c.start();
        assertThatThrownBy(() -> c.changeWeight(new BigDecimal("5"))).hasMessageContaining("không được giảm");
    }

    @Test
    void weightKeepsAtMostTwoDecimals() {
        assertThat(Task.validWeight(new BigDecimal("33.330"))).isEqualByComparingTo("33.33");
        assertThatThrownBy(() -> Task.validWeight(new BigDecimal("33.333")))
                .isInstanceOf(DomainRuleViolationException.class);
        assertThatThrownBy(() -> Task.validWeight(BigDecimal.ZERO)).isInstanceOf(DomainRuleViolationException.class);
        assertThatThrownBy(() -> Task.validWeight(new BigDecimal("100.01")))
                .isInstanceOf(DomainRuleViolationException.class);
    }

    @Test
    void legacyPaymentModelsReadAsFixed() {
        assertThat(PaymentModel.fromCode("kpi_bonus")).isEqualTo(PaymentModel.FIXED);
        assertThat(PaymentModel.fromCode("COMMISSION")).isEqualTo(PaymentModel.FIXED);
        assertThat(PaymentModel.fromCode("task_weighted")).isEqualTo(PaymentModel.TASK_WEIGHTED);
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
        var service = new CollaborationService(campaigns, invitations, workspaces, taskRepo, null, tx,
                null, null, Clock.fixed(now, ZoneOffset.UTC));
        service.setTaskDrafts(id -> false); // content-service giả: chưa có bản nháp
        return service;
    }

    private Instant deadline() {
        return now.plusSeconds(86_400);
    }

    /** Như CampaignService.finish: campaign COMPLETED, workspace CLOSED. */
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
