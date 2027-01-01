package com.coreflows.campaign.core.application.port.in;

import com.coreflows.campaign.core.domain.model.Invitation;
import com.coreflows.campaign.core.domain.model.Message;
import com.coreflows.campaign.core.domain.model.Task;
import com.coreflows.campaign.core.domain.model.Workspace;
import com.coreflows.campaign.core.application.port.out.TaskRevisionRepositoryPort.Revision;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

/**
 * Workspace Business ↔ KOC: điều khoản, task, tin nhắn. Người tham gia = Business chủ campaign + KOC được mời;
 * Admin/Moderator xem được để xử lý tranh chấp (FC7).
 */
public interface CollaborationUseCase {

    WorkspaceView get(Actor actor, UUID workspaceId);

    /** KOC đồng ý điều khoản hiện tại → chính thức tham gia campaign (BR-10.1). */
    WorkspaceView confirmAgreement(Actor actor, UUID workspaceId);

    /** Business đổi điều khoản → KOC phải xác nhận lại (BR-10.2). */
    WorkspaceView reviseTerms(Actor actor, UUID workspaceId, String termsVersion);

    /** {@code weightPercent}: bắt buộc với mọi mô hình chi trả; tổng các task của KOC ≤ 100%. */
    default Task createTask(Actor actor, UUID workspaceId, String title, String description, Instant deadline,
                            BigDecimal weightPercent) {
        return createTask(actor, workspaceId, title, description, deadline, weightPercent, null, null);
    }

    /**
     * Kèm mục tiêu KPI tuỳ chọn (lượt xem / lượt like, mỗi cái null hoặc &gt; 0) — chỉ campaign task_weighted.
     * Task có KPI trả theo % đạt thay vì điểm.
     */
    Task createTask(Actor actor, UUID workspaceId, String title, String description, Instant deadline,
                    BigDecimal weightPercent, Long kpiTargetViews, Long kpiTargetLikes);

    /**
     * Business sửa nhiệm vụ KOC chưa bắt đầu (PENDING), kèm tỷ lệ %; trước khi chốt. Tổng các task ≤ 100%.
     */
    default Task updateTask(Actor actor, UUID taskId, String title, String description, Instant deadline,
                            BigDecimal weightPercent) {
        return updateTask(actor, taskId, title, description, deadline, weightPercent, null, null);
    }

    /** Như trên, thay luôn mục tiêu KPI (null = bỏ mục tiêu đó). Chỉ task PENDING. */
    Task updateTask(Actor actor, UUID taskId, String title, String description, Instant deadline,
                    BigDecimal weightPercent, Long kpiTargetViews, Long kpiTargetLikes);

    /** Business xoá nhiệm vụ KOC chưa bắt đầu (PENDING), trước khi chốt. */
    void deleteTask(Actor actor, UUID taskId);

    /** Business đổi tỷ lệ % của task (trước khi chốt). Tổng các task ≤ 100%. */
    Task changeTaskWeight(Actor actor, UUID taskId, BigDecimal weightPercent);

    /** Business chấm điểm số nguyên 0–10 cho task DONE (mô hình task_weighted, trước khi chốt điểm). */
    Task scoreTask(Actor actor, UUID taskId, int score);

    /** Business chủ campaign chỉnh tay % đạt KPI (0–100) cho task KPI đã DONE, trước khi chốt điểm. */
    Task overrideAchievedPercent(Actor actor, UUID taskId, BigDecimal achievedPercent);

    /**
     * Nội bộ (content-service): số liệu KPI thực tế tại mốc đăng + 7 ngày. Trả {@code false} nếu task không có KPI
     * (hoặc campaign không theo tỷ lệ task) — bỏ qua. Đã chốt điểm / workspace huỷ → ConflictException.
     */
    boolean recordKpiResult(UUID taskId, long views, long likes, Instant measuredAt);

    /**
     * Chốt workspace trước khi chi: tổng tỷ lệ = 100%; mô hình task_weighted thêm điều kiện mọi task DONE + có điểm
     * (giá cố định: task chưa xong tính 0%). Sau khi chốt không sửa tỷ lệ / điểm, không thêm task được nữa. payment-service gọi trước khi tạo lệnh chi; chạy lại không lỗi.
     */
    WorkspaceView finalizeScores(Actor actor, UUID workspaceId);

    List<Task> listTasks(Actor actor, UUID workspaceId);

    Task changeTaskStatus(Actor actor, UUID taskId, TaskAction action);

    Task reconcileApprovedDraft(Actor actor, UUID taskId, String callerToken);

    Task reopenRevision(Actor actor, UUID taskId, UUID draftId, Instant deadline, String callerToken);

    Task extendOverdue(Actor actor, UUID taskId, Instant deadline);

    Optional<Revision> taskRevision(Actor actor, UUID taskId, UUID draftId);

    List<Revision> lateSubmissions(Actor actor, int limit, long offset);

    Message sendMessage(Actor actor, UUID workspaceId, String message);

    PageResult<Message> listMessages(Actor actor, UUID workspaceId, PageQuery page);

    PageResult<TaskWithContext> listMyKocTasks(Actor actor, PageQuery page);

    /**
     * B-02: danh sách task OVERDUE của business — kèm context chiến dịch
     * (campaignId + campaignName) để FE hiển thị trong bảng Cần xử lý.
     * Join nội bộ: task → workspace → invitation → campaign (cùng DB).
     */
    List<TaskWithContext> listOverdueTasks(Actor actor);

    /** Job hệ thống — số task vừa gắn overdue (BR-5.3). */
    int flagOverdueTasks();

    /**
     * Gửi lại notification cho tất cả message chưa có notified_at trong tất cả workspace.
     * Trả về số message vừa được backfill. Gọi 1 lần sau khi secret được đồng bộ.
     */
    int backfillNotifications();

    /**
     * Tra workspace theo invitationId — FE cần workspaceId + agreementStatus trong danh sách lời mời (K-04).
     * Caller đã kiểm quyền các invitation (endpoint KOC/business scope).
     */
    Map<UUID, Workspace> findWorkspacesByInvitationIds(Collection<UUID> invitationIds);

    /** START/SUBMIT: KOC. REQUEST_REVISION/COMPLETE: Business chủ campaign. */
    enum TaskAction {
        START, SUBMIT, REQUEST_REVISION, COMPLETE
    }

    record WorkspaceView(Workspace workspace, Invitation invitation) {
    }

    /** Task OVERDUE kèm context chiến dịch — FE cần campaignId/campaignName để hiển thị và điều hướng. */
    record TaskWithContext(Task task, UUID campaignId, String campaignName, UUID kocId) {
    }
}
