package com.coreflows.campaign.core.application.service;

import com.coreflows.campaign.core.application.port.in.Actor;
import com.coreflows.campaign.core.application.port.in.CollaborationUseCase;
import com.coreflows.campaign.core.application.port.in.PageQuery;
import com.coreflows.campaign.core.application.port.in.PageResult;
import com.coreflows.campaign.core.application.port.out.IdentityInternalPort;
import com.coreflows.campaign.core.application.port.out.ApprovedDraftLookupPort;
import com.coreflows.campaign.core.application.port.out.NotificationPort;
import com.coreflows.campaign.core.application.port.out.Repositories.CampaignRepositoryPort;
import com.coreflows.campaign.core.application.port.out.Repositories.InvitationRepositoryPort;
import com.coreflows.campaign.core.application.port.out.Repositories.MessageRepositoryPort;
import com.coreflows.campaign.core.application.port.out.Repositories.TaskRepositoryPort;
import com.coreflows.campaign.core.application.port.out.Repositories.WorkspaceRepositoryPort;
import com.coreflows.campaign.core.application.port.out.TransactionPort;
import com.coreflows.campaign.core.application.port.out.TaskRevisionRepositoryPort;
import com.coreflows.campaign.core.application.port.out.TaskRevisionRepositoryPort.Revision;
import com.coreflows.campaign.core.domain.exception.ConflictException;
import com.coreflows.campaign.core.application.port.out.TaskDraftLookupPort;
import com.coreflows.campaign.core.domain.exception.DependencyUnavailableException;
import com.coreflows.campaign.core.domain.exception.DomainRuleViolationException;
import com.coreflows.campaign.core.domain.exception.NotFoundException;
import com.coreflows.campaign.core.domain.exception.OperationNotPermittedException;
import com.coreflows.campaign.core.domain.model.Campaign;
import com.coreflows.campaign.core.domain.model.CampaignStatus;
import com.coreflows.campaign.core.domain.model.Invitation;
import com.coreflows.campaign.core.domain.model.Message;
import com.coreflows.campaign.core.domain.model.PaymentModel;
import com.coreflows.campaign.core.domain.model.Task;
import com.coreflows.campaign.core.domain.model.TaskStatus;
import com.coreflows.campaign.core.domain.model.Workspace;
import com.coreflows.campaign.core.domain.model.WorkspaceStatus;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.logging.Logger;
import java.time.Duration;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.stream.Collectors;
import java.util.function.Function;

public class CollaborationService implements CollaborationUseCase {

    private static final Logger log = Logger.getLogger(CollaborationService.class.getName());

    private final CampaignRepositoryPort campaigns;
    private final InvitationRepositoryPort invitations;
    private final WorkspaceRepositoryPort workspaces;
    private final TaskRepositoryPort tasks;
    private final MessageRepositoryPort messages;
    private final TransactionPort tx;
    private final IdentityInternalPort identity;
    private final NotificationPort notification;
    private final Clock clock;
    private ApprovedDraftLookupPort approvedDrafts;
    private TaskRevisionRepositoryPort revisions;
    /** content-service: task đã có bản nháp chưa — null (chưa nối) thì coi như không kiểm được → chặn xoá task quá hạn. */
    private TaskDraftLookupPort taskDrafts;

    public static final String CAMPAIGN_STOPPED_MESSAGE = "Chiến dịch đã dừng — không thực hiện thao tác này được nữa";
    public static final String TASK_HAS_DRAFT_MESSAGE =
            "KOC đã có bản nháp cho nhiệm vụ này — không xoá được nhiệm vụ quá hạn";
    /** Sau khi campaign COMPLETED bao lâu mới tự tính 0% cho task KPI chưa có số đo (chờ số đo đăng + 7 ngày về). */
    private Duration kpiSettleGrace = DEFAULT_KPI_SETTLE_GRACE;

    public static final Duration DEFAULT_KPI_SETTLE_GRACE = Duration.ofDays(10);
    private static final DateTimeFormatter VN_DATE_TIME =
            DateTimeFormatter.ofPattern("HH:mm dd/MM/yyyy").withZone(ZoneId.of("Asia/Ho_Chi_Minh"));

    public CollaborationService(CampaignRepositoryPort campaigns, InvitationRepositoryPort invitations,
                                WorkspaceRepositoryPort workspaces, TaskRepositoryPort tasks,
                                MessageRepositoryPort messages, TransactionPort tx,
                                IdentityInternalPort identity, NotificationPort notification,
                                Clock clock) {
        this.campaigns = campaigns;
        this.invitations = invitations;
        this.workspaces = workspaces;
        this.tasks = tasks;
        this.messages = messages;
        this.tx = tx;
        this.identity = identity;
        this.notification = notification;
        this.clock = clock;
    }

    public CollaborationService(CampaignRepositoryPort campaigns, InvitationRepositoryPort invitations,
                                WorkspaceRepositoryPort workspaces, TaskRepositoryPort tasks,
                                MessageRepositoryPort messages, TransactionPort tx,
                                IdentityInternalPort identity, NotificationPort notification,
                                Clock clock, ApprovedDraftLookupPort approvedDrafts) {
        this(campaigns, invitations, workspaces, tasks, messages, tx, identity, notification, clock);
        this.approvedDrafts = approvedDrafts;
    }

    public CollaborationService(CampaignRepositoryPort campaigns, InvitationRepositoryPort invitations,
                                WorkspaceRepositoryPort workspaces, TaskRepositoryPort tasks,
                                MessageRepositoryPort messages, TransactionPort tx,
                                IdentityInternalPort identity, NotificationPort notification,
                                Clock clock, ApprovedDraftLookupPort approvedDrafts, TaskRevisionRepositoryPort revisions) {
        this(campaigns, invitations, workspaces, tasks, messages, tx, identity, notification, clock, approvedDrafts);
        this.revisions = revisions;
    }

    @Override
    public WorkspaceView get(Actor actor, UUID workspaceId) {
        Context ctx = load(workspaceId);
        Access.requireParticipantOrStaff(actor, ctx.campaign(), ctx.invitation());
        return ctx.view();
    }

    @Override
    public WorkspaceView confirmAgreement(Actor actor, UUID workspaceId) {
        return tx.inTransaction(() -> {
            // Khoá workspace như stop/finish: đọc cũ rồi save sẽ ghi đè trạng thái CANCELLED về ACTIVE.
            Context ctx = loadForUpdate(workspaceId);
            Access.requireKoc(actor, ctx.invitation());
            requireOpen(ctx);
            ctx.workspace().confirmAgreement(clock.instant());
            return new WorkspaceView(workspaces.save(ctx.workspace()), ctx.invitation());
        });
    }

    @Override
    public WorkspaceView reviseTerms(Actor actor, UUID workspaceId, String termsVersion) {
        return tx.inTransaction(() -> {
            Context ctx = loadForUpdate(workspaceId);
            Access.requireOwner(actor, ctx.campaign());
            requireOpen(ctx);
            ctx.workspace().reviseTerms(termsVersion);
            return new WorkspaceView(workspaces.save(ctx.workspace()), ctx.invitation());
        });
    }

    @Override
    public Task createTask(Actor actor, UUID workspaceId, String title, String description, Instant deadline,
                           BigDecimal weightPercent, Long kpiTargetViews, Long kpiTargetLikes) {
        return tx.inTransaction(() -> {
            Context ctx = loadForUpdate(workspaceId);
            Access.requireOwner(actor, ctx.campaign());
            requireOpen(ctx);
            // Cả hai mô hình chi trả: mỗi nhiệm vụ một tỷ lệ % thù lao, tổng các nhiệm vụ của KOC ≤ 100%.
            ctx.workspace().requireScoresOpen();
            if (weightPercent == null) {
                throw new DomainRuleViolationException("Nhập tỷ lệ % thù lao cho nhiệm vụ");
            }
            requireKpiAllowed(ctx.campaign(), kpiTargetViews, kpiTargetLikes);
            BigDecimal weight = Task.validWeight(weightPercent);
            requireWeightTotal(workspaceId, null, weight);
            return tasks.save(Task.create(workspaceId, title, description, deadline, weight,
                    kpiTargetViews, kpiTargetLikes));
        });
    }

    @Override
    public Task updateTask(Actor actor, UUID taskId, String title, String description, Instant deadline,
                           BigDecimal weightPercent, Long kpiTargetViews, Long kpiTargetLikes) {
        return tx.inTransaction(() -> {
            Task task = tasks.findByIdForUpdate(taskId).orElseThrow(() -> new NotFoundException("Task", taskId));
            Context ctx = loadForUpdate(task.getWorkspaceId());
            Access.requireOwner(actor, ctx.campaign());
            requireOpen(ctx);
            ctx.workspace().requireScoresOpen();
            if (weightPercent == null) {
                throw new DomainRuleViolationException("Nhập tỷ lệ % thù lao cho nhiệm vụ");
            }
            task.requireNotStarted();
            requireKpiAllowed(ctx.campaign(), kpiTargetViews, kpiTargetLikes);
            BigDecimal weight = Task.validWeight(weightPercent);
            requireWeightTotal(task.getWorkspaceId(), taskId, weight);
            task.edit(title, description, deadline, clock.instant());
            task.changeWeight(weight);
            task.changeKpiTargets(kpiTargetViews, kpiTargetLikes);
            return tasks.save(task);
        });
    }

    @Override
    public void deleteTask(Actor actor, UUID taskId) {
        // KOC đã có bản nháp cho task bên content-service (PENDING, hoặc OVERDUE từ PENDING — kể cả task quá hạn vừa
        // được dời hạn về PENDING): không xoá, tránh bản nháp mồ côi. Không hỏi được content-service → 503, không xoá
        // liều. Hỏi TRƯỚC transaction (không giữ khoá task / workspace trong lúc gọi HTTP, tối đa vài giây); kiểm quyền
        // và trạng thái trước để lỗi 403/422 không bị che bởi 503 và không gọi content thừa.
        Task current = tasks.findById(taskId).orElseThrow(() -> new NotFoundException("Task", taskId));
        requireDeletable(actor, current, load(current.getWorkspaceId()));
        if (taskDrafts == null) {
            throw new DependencyUnavailableException("Chưa kiểm tra được bản nháp của nhiệm vụ, thử lại sau");
        }
        if (taskDrafts.hasDrafts(taskId)) {
            throw new DomainRuleViolationException(TASK_HAS_DRAFT_MESSAGE);
        }
        tx.inTransaction(() -> {
            Task task = tasks.findByIdForUpdate(taskId).orElseThrow(() -> new NotFoundException("Task", taskId));
            // Kiểm lại dưới khoá: campaign có thể vừa dừng / KOC vừa bắt đầu task trong lúc hỏi content-service.
            requireDeletable(actor, task, loadForUpdate(task.getWorkspaceId()));
            tasks.delete(taskId);
            return null;
        });
    }

    private static void requireDeletable(Actor actor, Task task, Context ctx) {
        Access.requireOwner(actor, ctx.campaign());
        requireOpen(ctx);
        ctx.workspace().requireScoresOpen();
        task.requireNotStarted();
    }

    @Override
    public Task changeTaskWeight(Actor actor, UUID taskId, BigDecimal weightPercent) {
        return tx.inTransaction(() -> {
            Task task = tasks.findByIdForUpdate(taskId).orElseThrow(() -> new NotFoundException("Task", taskId));
            Context ctx = loadForUpdate(task.getWorkspaceId());
            Access.requireOwner(actor, ctx.campaign());
            ctx.workspace().requireScoresOpen();
            // Campaign kết thúc thì khoá tỷ lệ (complete() đã bắt mọi workspace đủ 100%): tránh dồn % sang task chưa
            // xong (tính 0%) để trả KOC ít hơn.
            if (ctx.campaign().isFinished()) {
                throw new DomainRuleViolationException("Chiến dịch đã kết thúc — không đổi tỷ lệ nhiệm vụ được nữa");
            }
            BigDecimal weight = Task.validWeight(weightPercent);
            requireWeightTotal(task.getWorkspaceId(), taskId, weight);
            task.changeWeight(weight);
            return tasks.save(task);
        });
    }

    @Override
    public Task scoreTask(Actor actor, UUID taskId, int score) {
        return tx.inTransaction(() -> {
            Task task = tasks.findByIdForUpdate(taskId).orElseThrow(() -> new NotFoundException("Task", taskId));
            Context ctx = loadForUpdate(task.getWorkspaceId());
            Access.requireOwner(actor, ctx.campaign());
            requireTaskWeighted(ctx.campaign());
            ctx.workspace().requireScoringOpen(); // workspace huỷ vẫn chấm được task DONE để chốt
            task.score(score);
            return tasks.save(task);
        });
    }

    @Override
    public Task overrideAchievedPercent(Actor actor, UUID taskId, BigDecimal achievedPercent, String reason) {
        return tx.inTransaction(() -> {
            Task task = tasks.findByIdForUpdate(taskId).orElseThrow(() -> new NotFoundException("Task", taskId));
            Context ctx = loadForUpdate(task.getWorkspaceId());
            Access.requireOwner(actor, ctx.campaign());
            requireTaskWeighted(ctx.campaign());
            ctx.workspace().requireScoringOpen(); // workspace huỷ vẫn chỉnh % KPI được để chốt
            task.overrideAchievedPercent(achievedPercent, reason);
            return tasks.save(task);
        });
    }

    @Override
    public boolean recordKpiResult(UUID taskId, long views, long likes, Instant measuredAt) {
        return tx.inTransaction(() -> {
            // Cùng thứ tự khoá như scoreTask / finalizeScores (task rồi workspace): không ghi % sau khi đã chốt.
            Task task = tasks.findByIdForUpdate(taskId).orElseThrow(() -> new NotFoundException("Task", taskId));
            Context ctx = loadForUpdate(task.getWorkspaceId());
            if (!isTaskWeighted(ctx.campaign()) || !task.hasKpi()) {
                return false;
            }
            // Workspace huỷ: không nhận số đo tự động nữa (Business vẫn chỉnh tay % được; chốt thì task thiếu số đo tính 0%).
            if (ctx.workspace().isScoresFinalized() || ctx.workspace().getStatus() == WorkspaceStatus.CANCELLED) {
                throw new ConflictException("Điểm và tỷ lệ task đã được chốt, không ghi số liệu KPI nữa");
            }
            task.recordKpiResult(views, likes, measuredAt);
            tasks.save(task);
            return true;
        });
    }

    /** Mục tiêu KPI chỉ dùng cho mô hình trả theo tỷ lệ task; giá cố định không có KPI. */
    private static void requireKpiAllowed(Campaign campaign, Long kpiTargetViews, Long kpiTargetLikes) {
        if ((kpiTargetViews != null || kpiTargetLikes != null) && !isTaskWeighted(campaign)) {
            throw new DomainRuleViolationException("Chiến dịch trả giá cố định — không đặt mục tiêu KPI cho nhiệm vụ");
        }
    }

    public void setTaskDrafts(TaskDraftLookupPort taskDrafts) {
        this.taskDrafts = taskDrafts;
    }

    /**
     * Thao tác làm việc trên workspace (điều khoản, nhiệm vụ, tin nhắn): campaign đã dừng / huỷ (CANCELLED) thì chặn
     * với thông báo rõ, rồi mới tới kiểm workspace ACTIVE. Chấm điểm, chỉnh % KPI, chốt điểm và ghi nhận bản nháp đã
     * duyệt không đi qua đây (vẫn cần để chốt chi trả KOC).
     */
    private static void requireOpen(Context ctx) {
        if (ctx.campaign().getStatus() == CampaignStatus.CANCELLED) {
            throw new DomainRuleViolationException(CAMPAIGN_STOPPED_MESSAGE);
        }
        ctx.workspace().requireActive();
    }

    /** Cấu hình {@code campaign.kpi.settle-grace}; không âm. */
    public void setKpiSettleGrace(Duration grace) {
        if (grace == null || grace.isNegative()) {
            throw new IllegalArgumentException("campaign.kpi.settle-grace phải >= 0");
        }
        this.kpiSettleGrace = grace;
    }

    /**
     * Mốc được tự tính 0% cho task KPI chưa có số đo. Campaign CANCELLED: workspace huỷ không nhận số đo nữa → ngay
     * (trả {@link Instant#MIN}). COMPLETED: {@code completedAt} + grace; campaign hoàn thành trước khi có cột
     * completed_at (null) thì dùng updatedAt như trước. Chưa kết thúc, hoặc thiếu cả hai mốc (dữ liệu rất cũ — không biết
     * thời điểm kết thúc thật nên không đoán theo endDate) → null: chưa được tự tính 0%, Business vẫn chỉnh tay % đạt (kèm lý do) để chốt.
     */
    private Instant kpiSettleAt(Campaign campaign) {
        if (campaign.getStatus() == CampaignStatus.CANCELLED) {
            return Instant.MIN;
        }
        if (campaign.getStatus() != CampaignStatus.COMPLETED) {
            return null;
        }
        Instant completedAt = campaign.getCompletedAt() != null ? campaign.getCompletedAt()
                : campaign.getAudit() == null ? null : campaign.getAudit().updatedAt();
        return completedAt == null ? null : completedAt.plus(kpiSettleGrace);
    }

    @Override
    public WorkspaceView finalizeScores(Actor actor, UUID workspaceId) {
        return tx.inTransaction(() -> {
            // Khoá task TRƯỚC workspace (cùng thứ tự scoreTask / overrideAchievedPercent / recordKpiResult): chốt có
            // thể ghi task (KPI thiếu số đo → 0%), khoá ngược thứ tự sẽ deadlock với job ghi số đo KPI.
            tasks.findByWorkspaceIdForUpdate(workspaceId);
            Context ctx = loadForUpdate(workspaceId);
            Access.requireOwner(actor, ctx.campaign());
            if (ctx.workspace().isScoresFinalized()) {
                return ctx.view();
            }
            // Đọc lại sau khi giữ khoá workspace: task tạo chen giữa hai lần khoá (createTask khoá workspace) vẫn được tính.
            List<Task> list = tasks.findByWorkspaceId(workspaceId);
            if (list.isEmpty()) {
                throw new DomainRuleViolationException("KOC chưa có nhiệm vụ nào");
            }
            // Giá cố định: chỉ khoá tỷ lệ (nhiệm vụ xong ăn đủ %, chưa xong 0%) — payment-service gọi trước khi chi.
            // Theo tỷ lệ task: cần xong hết, trừ khi chiến dịch đã kết thúc / huỷ — khi đó task chưa xong (vd. KOC bỏ,
            // OVERDUE) tính 0% giống giá cố định, để KOC vẫn được trả phần đã làm thay vì kẹt chi trả mãi.
            boolean settleUnmeasured = false;
            if (isTaskWeighted(ctx.campaign())) {
                long notDone = list.stream().filter(t -> t.getStatus() != TaskStatus.DONE).count();
                if (notDone > 0 && !ctx.campaign().isFinished()) {
                    throw new DomainRuleViolationException("Còn " + notDone + " nhiệm vụ chưa hoàn thành");
                }
                // "Chưa chấm": task KPI chưa có % đạt (chờ số liệu đăng + 7 ngày hoặc Business chỉnh tay), task thường chưa có điểm.
                // Task KPI không có số đo tính 0% (đặt ngay dưới, khi chốt) chỉ khi: campaign huỷ, hoặc campaign
                // COMPLETED đã quá grace — số đo (đăng + 7 ngày) có thể về sau khi kết thúc, chốt sớm thì KOC mất tiền.
                Instant settleAt = kpiSettleAt(ctx.campaign());
                settleUnmeasured = settleAt != null && !clock.instant().isBefore(settleAt);
                long unscored = list.stream().filter(t -> t.isUnrated() && !t.hasKpi()).count();
                long unmeasured = settleUnmeasured ? 0 : list.stream().filter(t -> t.isUnrated() && t.hasKpi()).count();
                if (unscored > 0 || unmeasured > 0) {
                    List<String> parts = new ArrayList<>();
                    if (unscored > 0) parts.add(unscored + " nhiệm vụ chưa chấm điểm");
                    if (unmeasured > 0) parts.add(unmeasured + " nhiệm vụ chưa có % KPI");
                    String message = "Còn " + String.join(", ", parts);
                    if (unmeasured > 0 && ctx.campaign().isFinished()) {
                        message += settleAt == null ? " — Chờ số đo KPI"
                                : " — Chờ số đo KPI tới " + VN_DATE_TIME.format(settleAt)
                                + " (hoặc chỉnh tay % đạt)";
                    }
                    throw new DomainRuleViolationException(message);
                }
            }
            boolean legacyFixed = !isTaskWeighted(ctx.campaign())
                    && list.stream().allMatch(t -> t.getWeightPercent() == null);
            BigDecimal total = weightTotal(list, null);
            // Campaign bị dừng / huỷ: không đòi tổng tỷ lệ = 100% — KOC nhận theo phần task DONE (task khác = 0%), tỷ
            // lệ không chỉnh được nữa trên workspace huỷ nên đòi 100% sẽ kẹt chi trả mãi.
            boolean cancelled = ctx.campaign().getStatus() == CampaignStatus.CANCELLED;
            // Dữ liệu cũ (giá cố định, chưa nhiệm vụ nào có tỷ lệ) vẫn chốt được — trả như trước: xong hết = 100%.
            if (!legacyFixed && !cancelled && (list.stream().anyMatch(t -> t.getWeightPercent() == null)
                    || total.compareTo(Task.FULL_WEIGHT) != 0)) {
                throw new DomainRuleViolationException("Tổng tỷ lệ các nhiệm vụ phải đúng 100% (hiện tại "
                        + total.stripTrailingZeros().toPlainString() + "%)");
            }
            if (settleUnmeasured) {
                for (Task t : list) {
                    if (t.settleUnmeasuredKpi()) {
                        tasks.save(t);
                    }
                }
            }
            ctx.workspace().finalizeScores(clock.instant());
            return new WorkspaceView(workspaces.save(ctx.workspace()), ctx.invitation());
        });
    }

    private static boolean isTaskWeighted(Campaign campaign) {
        return campaign.getDetails().paymentModel() == PaymentModel.TASK_WEIGHTED;
    }

    private static void requireTaskWeighted(Campaign campaign) {
        if (!isTaskWeighted(campaign)) {
            throw new DomainRuleViolationException("Chiến dịch trả giá cố định — không dùng tỷ lệ / điểm nhiệm vụ");
        }
    }

    /** Tổng tỷ lệ các task khác của workspace + tỷ lệ mới không được quá 100%. */
    private void requireWeightTotal(UUID workspaceId, UUID excludeTaskId, BigDecimal newWeight) {
        BigDecimal others = weightTotal(tasks.findByWorkspaceId(workspaceId), excludeTaskId);
        if (others.add(newWeight).compareTo(Task.FULL_WEIGHT) > 0) {
            throw new DomainRuleViolationException("Tổng tỷ lệ các nhiệm vụ của KOC vượt 100% (còn lại "
                    + Task.FULL_WEIGHT.subtract(others).stripTrailingZeros().toPlainString() + "%)");
        }
    }

    private static BigDecimal weightTotal(List<Task> list, UUID excludeTaskId) {
        return list.stream()
                .filter(t -> excludeTaskId == null || !t.getId().equals(excludeTaskId))
                .map(Task::getWeightPercent)
                .filter(java.util.Objects::nonNull)
                .reduce(BigDecimal.ZERO, BigDecimal::add);
    }

    @Override
    public List<Task> listTasks(Actor actor, UUID workspaceId) {
        Context ctx = load(workspaceId);
        Access.requireParticipantOrStaff(actor, ctx.campaign(), ctx.invitation());
        return tasks.findByWorkspaceId(workspaceId);
    }

    @Override
    public Task changeTaskStatus(Actor actor, UUID taskId, TaskAction action) {
        return tx.inTransaction(() -> {
            Task task = tasks.findByIdForUpdate(taskId).orElseThrow(() -> new NotFoundException("Task", taskId));
            // Khoá workspace (task rồi workspace như scoreTask): kết thúc campaign cũng khoá workspace trước khi đếm task
            // SUBMITTED, nên KOC nộp bài đồng thời không lọt qua kiểm tra "còn task chờ duyệt".
            Context ctx = loadForUpdate(task.getWorkspaceId());
            requireOpen(ctx);
            switch (action) {
                case START, SUBMIT -> {
                    Access.requireKoc(actor, ctx.invitation());
                    // Chỉ làm task khi đã chính thức tham gia (đồng ý điều khoản — BR-10.1)
                    if (!ctx.workspace().isKocOnboarded()) {
                        throw new OperationNotPermittedException("Confirm the collaboration agreement first");
                    }
                    if (action == TaskAction.START) {
                        task.start();
                    } else {
                        task.submit();
                    }
                }
                case REQUEST_REVISION -> {
                    Access.requireOwner(actor, ctx.campaign());
                    task.requestRevision(clock.instant());
                }
                case COMPLETE -> {
                    Access.requireOwner(actor, ctx.campaign());
                    ctx.workspace().requireScoresOpen(); // đã chốt điểm thì không đổi kết quả nhiệm vụ
                    task.complete();
                }
            }
            return tasks.save(task);
        });
    }

    @Override
    public Task extendOverdue(Actor actor, UUID taskId, Instant deadline) {
        Task saved = tx.inTransaction(() -> {
            Task task = tasks.findByIdForUpdate(taskId).orElseThrow(() -> new NotFoundException("Task", taskId));
            // Khoá workspace (task rồi workspace): dừng campaign đồng thời không lọt qua kiểm tra workspace ACTIVE.
            Context ctx = loadForUpdate(task.getWorkspaceId());
            Access.requireOwner(actor, ctx.campaign());
            requireOpen(ctx);
            Instant previous = task.getDeadline();
            Instant now = clock.instant();
            task.extendOverdue(deadline, now);
            messages.save(Message.send(task.getWorkspaceId(), actor.userId(),
                    "Doanh nghiệp gia hạn nhiệm vụ \"" + task.getTitle() + "\": " + previous + " → " + deadline,
                    now));
            return tasks.save(task);
        });
        notifyParticipant(actor, load(saved.getWorkspaceId()), saved.getWorkspaceId());
        return saved;
    }

    @Override
    public Task reopenRevision(Actor actor, UUID taskId, UUID draftId, Instant deadline, String callerToken) {
        Task current = tasks.findById(taskId).orElseThrow(() -> new NotFoundException("Task", taskId));
        Context ctx = load(current.getWorkspaceId());
        Access.requireOwner(actor, ctx.campaign());
        var revision = revisions.find(draftId);
        if (revision.isPresent()) return repeatedRevision(current, revision.get(), deadline);

        UUID campaignId = ctx.campaign().getId();
        UUID kocId = ctx.invitation().getKocId();
        var draft = approvedDrafts.latestRevision(taskId, campaignId, kocId, callerToken)
                .filter(item -> item.id().equals(draftId))
                .orElseThrow(() -> new ConflictException("Bản nháp mới nhất chưa được yêu cầu sửa hoặc đã thay đổi"));

        record Update(Task task, boolean created) {}
        var update = tx.inTransaction(() -> {
            var task = tasks.findByIdForUpdate(taskId).orElseThrow(() -> new NotFoundException("Task", taskId));
            var recorded = revisions.find(draftId);
            if (recorded.isPresent()) return new Update(repeatedRevision(task, recorded.get(), deadline), false);
            // Đọc lại workspace có khoá: ctx đọc ngoài transaction có thể đã cũ (campaign vừa bị dừng).
            requireOpen(loadForUpdate(task.getWorkspaceId()));
            var previousDeadline = task.getDeadline();
            var now = clock.instant();
            task.reopenForRevision(deadline, now);
            revisions.save(new Revision(draftId, taskId, campaignId, kocId, actor.userId(),
                    task.getTitle(), previousDeadline, deadline, draft.submittedAt(), now));
            return new Update(tasks.save(task), true);
        });
        if (update.created()) notifyRevision(ctx, update.task());
        return update.task();
    }

    private Task repeatedRevision(Task task, Revision revision, Instant deadline) {
        if (!task.getId().equals(revision.taskId()) || !revision.newDeadline().equals(deadline)) {
            throw new ConflictException("Bản nháp đã có hạn nộp lại");
        }
        return task;
    }

    @Override
    public Optional<Revision> taskRevision(Actor actor, UUID taskId, UUID draftId) {
        var task = tasks.findById(taskId).orElseThrow(() -> new NotFoundException("Task", taskId));
        Access.requireOwner(actor, load(task.getWorkspaceId()).campaign());
        return revisions.find(draftId).filter(revision -> revision.taskId().equals(taskId));
    }

    private void notifyRevision(Context ctx, Task task) {
        try {
            var koc = identity.userIdAndEmailByKocProfile(ctx.invitation().getKocId());
            if (koc != null && koc.userId() != null) {
                notification.notify(koc.userId(), "Có yêu cầu sửa bản nháp",
                        "Doanh nghiệp đã đặt hạn nộp lại cho nhiệm vụ \"" + task.getTitle() + "\". Mở workspace để xem chi tiết.",
                        "SYSTEM", koc.email(), Map.of("workspaceId", task.getWorkspaceId().toString(),
                                "campaignId", ctx.campaign().getId().toString(), "taskId", task.getId().toString()));
            }
        } catch (Exception e) {
            log.warning("Unable to notify about task revision " + task.getId() + ": " + e.getClass().getSimpleName());
        }
    }

    @Override
    public List<Revision> lateSubmissions(Actor actor, int limit, long offset) {
        if (!actor.isStaff()) throw new OperationNotPermittedException("Chỉ kiểm duyệt viên được xem bản ghi nộp trễ");
        return revisions.listLateSubmissions(limit, offset);
    }

    @Override
    public Task reconcileApprovedDraft(Actor actor, UUID taskId, String callerToken) {
        Task current = tasks.findById(taskId).orElseThrow(() -> new NotFoundException("Task", taskId));
        Context ctx = load(current.getWorkspaceId());
        Access.requireParticipant(actor, ctx.campaign(), ctx.invitation());
        if (current.getStatus() == TaskStatus.DONE) return current;
        if (approvedDrafts == null || callerToken == null || callerToken.isBlank()
                || !approvedDrafts.latestDraftApproved(taskId, ctx.campaign().getId(), ctx.invitation().getKocId(), callerToken)) {
            throw new OperationNotPermittedException("Bản nháp mới nhất của nhiệm vụ chưa được duyệt");
        }
        return tx.inTransaction(() -> {
            Task task = tasks.findByIdForUpdate(taskId).orElseThrow(() -> new NotFoundException("Task", taskId));
            // Khoá workspace như finalizeScores: đã chốt điểm thì không cho task thành DONE nữa (DONE mà thiếu điểm
            // sẽ chặn chi trả vĩnh viễn, và phần chốt đã tính task này 0%).
            Context fresh = loadForUpdate(task.getWorkspaceId());
            Access.requireParticipant(actor, fresh.campaign(), fresh.invitation());
            // Workspace huỷ (campaign bị dừng) vẫn ghi nhận bản nháp đã được duyệt trước khi chốt điểm: nộp / duyệt là
            // 2 lệnh gọi riêng, chặn ở đây thì KOC mất tiền phần Business đã duyệt.
            fresh.workspace().requireScoringOpen();
            task.completeApprovedDraft();
            return tasks.save(task);
        });
    }

    @Override
    public Message sendMessage(Actor actor, UUID workspaceId, String message) {
        Context ctx = load(workspaceId);
        Access.requireParticipant(actor, ctx.campaign(), ctx.invitation());
        requireOpen(ctx);
        // Ghi tin trong transaction có khoá workspace: campaign dừng chen giữa thì không lọt tin mới.
        Message saved = tx.inTransaction(() -> {
            requireOpen(loadForUpdate(workspaceId));
            return messages.save(Message.send(workspaceId, actor.userId(), message, clock.instant()));
        });
        notifyParticipant(actor, ctx, workspaceId);
        if (saved.notifiedAt() == null) {
            messages.save(saved.markNotified(clock.instant()));
        }
        return saved;
    }

    private void notifyParticipant(Actor actor, Context ctx, UUID workspaceId) {
        try {
            String campaignName = ctx.campaign().getDetails().name();
            if (actor.isKoc(ctx.invitation().getKocId())) {
                UUID toId = identity.userIdByBusinessProfile(ctx.campaign().getBusinessId());
                if (toId == null) {
                    log.warning("Cannot notify Business for workspace " + workspaceId + ": identity lookup returned null");
                    return;
                }
                String title = "Tin nhắn mới từ KOC";
                String body = "Bạn có tin nhắn mới từ chiến dịch \"" + campaignName + "\"";
                notification.notify(toId, title, body, "SYSTEM");
            } else {
                IdentityInternalPort.UserIdAndEmail koc = identity.userIdAndEmailByKocProfile(ctx.invitation().getKocId());
                if (koc == null || koc.userId() == null) {
                    log.warning("Cannot notify KOC for workspace " + workspaceId + ": identity lookup returned null");
                    return;
                }
                String title = "Nhắc nhở từ doanh nghiệp";
                String body = "Bạn có tin nhắn mới từ chiến dịch \"" + campaignName + "\"";
                notification.notify(koc.userId(), title, body, "SYSTEM", koc.email(),
                        Map.of("workspaceId", workspaceId.toString(),
                                "campaignId", ctx.campaign().getId().toString()));
            }
        } catch (Exception e) {
            log.warning("Failed to notify participant of workspace " + workspaceId + ": "
                    + e.getClass().getSimpleName() + " — " + (e.getMessage() != null ? e.getMessage() : ""));
        }
    }

    @Override
    public PageResult<Message> listMessages(Actor actor, UUID workspaceId, PageQuery page) {
        Context ctx = load(workspaceId);
        Access.requireParticipantOrStaff(actor, ctx.campaign(), ctx.invitation());
        return messages.findByWorkspaceId(workspaceId, page);
    }

    @Override
    public int flagOverdueTasks() {
        return tx.inTransaction(() -> {
            Instant now = clock.instant();
            int flagged = 0;
            for (Task task : tasks.findOverdueCandidates(now)) {
                // Campaign đã dừng / kết thúc: task không làm tiếp được → không gắn cờ / báo quá hạn.
                boolean workspaceActive = workspaces.findById(task.getWorkspaceId())
                        .map(w -> w.getStatus() == WorkspaceStatus.ACTIVE).orElse(true);
                if (workspaceActive && task.markOverdueIfLate(now)) {
                    tasks.save(task);
                    notifyTaskOverdue(task);
                    flagged++;
                }
            }
            return flagged;
        });
    }

    private void notifyTaskOverdue(Task task) {
        try {
            var workspace = workspaces.findById(task.getWorkspaceId()).orElse(null);
            if (workspace == null) return;
            var invitation = invitations.findById(workspace.getInvitationId()).orElse(null);
            if (invitation == null) return;
            var campaign = campaigns.findById(invitation.getCampaignId()).orElse(null);
            if (campaign == null) return;

            String title = "Task quá hạn";
            String body = "Task \"" + task.getTitle() + "\" trong chiến dịch \""
                    + campaign.getDetails().name() + "\" đã quá hạn.";

            UUID businessUserId = identity.userIdByBusinessProfile(campaign.getBusinessId());
            if (businessUserId != null) {
                notification.notify(businessUserId, title, body, "SYSTEM");
            }
            UUID kocUserId = identity.userIdByKocProfile(invitation.getKocId());
            if (kocUserId != null) {
                notification.notify(kocUserId, title, body, "SYSTEM");
            }
        } catch (Exception e) {
            log.warning("Failed to notify about overdue task " + task.getId() + ": "
                    + e.getClass().getSimpleName() + " — " + (e.getMessage() != null ? e.getMessage() : ""));
        }
    }

    @Override
    public PageResult<TaskWithContext> listMyKocTasks(Actor actor, PageQuery page) {
        if (actor.kocProfileId() == null) {
            throw new OperationNotPermittedException("Only KOC can list their tasks");
        }
        // N+1: mỗi task → workspace → invitation → campaign. Backlog: batch join.
        PageResult<Task> result = tasks.findByKocId(actor.kocProfileId(), page);
        List<TaskWithContext> enriched = result.items()
                .stream().map(task -> {
                    Context ctx = load(task.getWorkspaceId());
                    return new TaskWithContext(task, ctx.campaign().getId(),
                            ctx.campaign().getDetails().name(), ctx.invitation().getKocId());
                }).toList();
        return new PageResult<>(enriched, result.page(), result.size(), result.totalElements());
    }

    @Override
    public List<TaskWithContext> listOverdueTasks(Actor actor) {
        List<Task> overdue;
        if (actor.isStaff()) {
            // Staff (ADMIN/MODERATOR) xem toàn bộ — scope không giới hạn theo business
            List<Workspace> all = workspaces.findAll();
            overdue = tasks.findByWorkspaceIds(all.stream().map(Workspace::getId).toList()).stream()
                    .filter(t -> t.getStatus() == TaskStatus.OVERDUE).toList();
        } else {
            Access.requireBusiness(actor);
            List<Campaign> owned = campaigns.findByBusinessId(actor.businessProfileId());
            List<UUID> workspaceIds = owned.stream()
                    .flatMap(c -> workspaces.findByCampaignId(c.getId()).stream())
                    .map(Workspace::getId)
                    .collect(Collectors.toList());
            overdue = tasks.findByWorkspaceIds(workspaceIds).stream()
                    .filter(t -> t.getStatus() == TaskStatus.OVERDUE).toList();
        }
        // Enrich: task → workspace → invitation → campaign (join nội bộ, cùng DB)
        Map<UUID, TaskWithContext> cache = new HashMap<>();
        List<TaskWithContext> result = new ArrayList<>();
        for (Task task : overdue) {
            TaskWithContext enriched = cache.get(task.getWorkspaceId());
            if (enriched == null) {
                Context ctx = load(task.getWorkspaceId());
                enriched = new TaskWithContext(task, ctx.campaign().getId(),
                        ctx.campaign().getDetails().name(), ctx.invitation().getKocId());
                cache.put(task.getWorkspaceId(), enriched);
            } else {
                // workspace cùng nhưng task khác → tạo bản mới với task hiện tại
                enriched = new TaskWithContext(task, enriched.campaignId(), enriched.campaignName(), enriched.kocId());
            }
            result.add(enriched);
        }
        return result;
    }

    @Override
    public Map<UUID, Workspace> findWorkspacesByInvitationIds(Collection<UUID> invitationIds) {
        if (invitationIds.isEmpty()) return Map.of();
        return workspaces.findByInvitationIds(invitationIds).stream()
                .collect(Collectors.toMap(ws -> ws.getInvitationId(), Function.identity()));
    }

    @Override
    public int backfillNotifications() {
        List<Workspace> allWorkspaces = workspaces.findAll();
        List<UUID> allWorkspaceIds = allWorkspaces.stream().map(Workspace::getId).toList();
        if (allWorkspaceIds.isEmpty()) {
            log.info("Backfill notification: no workspaces found");
            return 0;
        }
        List<Message> unnotified = messages.findUnnotifiedByWorkspaceIds(allWorkspaceIds);
        if (unnotified.isEmpty()) {
            log.info("Backfill notification: all messages already notified");
            return 0;
        }
        // Build workspace→invitation→campaign context cache
        Map<UUID, Context> workspaceContextCache = new HashMap<>();
        for (Workspace ws : allWorkspaces) {
            Invitation inv = invitations.findById(ws.getInvitationId()).orElse(null);
            if (inv == null) continue;
            Campaign c = campaigns.findById(inv.getCampaignId()).orElse(null);
            if (c == null) continue;
            workspaceContextCache.put(ws.getId(), new Context(ws, inv, c));
        }

        int count = 0;
        for (Message msg : unnotified) {
            try {
                Context ctx = workspaceContextCache.get(msg.workspaceId());
                if (ctx == null) {
                    log.warning("Backfill: no context for workspace " + msg.workspaceId());
                    continue;
                }
                String campaignName = ctx.campaign().getDetails().name();

                UUID businessOwner = ctx.campaign().getBusinessId();
                if (msg.senderId().equals(businessOwner)) {
                    // Business sent → notify KOC
                    IdentityInternalPort.UserIdAndEmail koc = identity.userIdAndEmailByKocProfile(ctx.invitation().getKocId());
                    if (koc != null && koc.userId() != null) {
                        String title = "Bạn có tin nhắn cũ từ doanh nghiệp";
                        String body = "Bạn có tin nhắn cũ từ chiến dịch \"" + campaignName + "\"";
                        notification.notify(koc.userId(), title, body, "SYSTEM", koc.email(),
                                Map.of("workspaceId", msg.workspaceId().toString(),
                                        "campaignId", ctx.campaign().getId().toString()));
                    }
                } else {
                    // KOC sent → notify Business
                    UUID toId = identity.userIdByBusinessProfile(businessOwner);
                    if (toId != null) {
                        String title = "Bạn có tin nhắn cũ từ KOC";
                        String body = "Bạn có tin nhắn cũ từ chiến dịch \"" + campaignName + "\"";
                        notification.notify(toId, title, body, "SYSTEM");
                    }
                }
                messages.save(msg.markNotified(clock.instant()));
                count++;
            } catch (Exception e) {
                log.warning("Backfill notification failed for message " + msg.id() + ": "
                        + e.getClass().getSimpleName() + " — " + (e.getMessage() != null ? e.getMessage() : ""));
            }
        }
        log.info("Backfill notification completed: " + count + " messages processed");
        return count;
    }

    private Context load(UUID workspaceId) {
        return context(workspaces.findById(workspaceId)
                .orElseThrow(() -> new NotFoundException("Workspace", workspaceId)));
    }

    /** Như {@link #load} nhưng khoá dòng workspace — gọi trong transaction. */
    private Context loadForUpdate(UUID workspaceId) {
        return context(workspaces.findByIdForUpdate(workspaceId)
                .orElseThrow(() -> new NotFoundException("Workspace", workspaceId)));
    }

    private Context context(Workspace workspace) {
        Invitation invitation = invitations.findById(workspace.getInvitationId())
                .orElseThrow(() -> new NotFoundException("Invitation", workspace.getInvitationId()));
        Campaign campaign = campaigns.findById(invitation.getCampaignId())
                .orElseThrow(() -> new NotFoundException("Campaign", invitation.getCampaignId()));
        return new Context(workspace, invitation, campaign);
    }

    private record Context(Workspace workspace, Invitation invitation, Campaign campaign) {

        WorkspaceView view() {
            return new WorkspaceView(workspace, invitation);
        }
    }
}
