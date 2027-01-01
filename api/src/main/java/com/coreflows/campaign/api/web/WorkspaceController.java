package com.coreflows.campaign.api.web;

import com.coreflows.campaign.api.security.JwtClaims;
import com.coreflows.campaign.api.web.dto.Dtos.AchievedPercentRequest;
import com.coreflows.campaign.api.web.dto.Dtos.MessageRequest;
import com.coreflows.campaign.api.web.dto.Dtos.MessageResponse;
import com.coreflows.campaign.api.web.dto.Dtos.PageResponse;
import com.coreflows.campaign.api.web.dto.Dtos.ReviseTermsRequest;
import com.coreflows.campaign.api.web.dto.Dtos.TaskRequest;
import com.coreflows.campaign.api.web.dto.Dtos.TaskResponse;
import com.coreflows.campaign.api.web.dto.Dtos.TaskScoreRequest;
import com.coreflows.campaign.api.web.dto.Dtos.TaskWeightRequest;
import com.coreflows.campaign.api.web.dto.Dtos.TaskWithCampaignResponse;
import com.coreflows.campaign.api.web.dto.Dtos.WorkspaceResponse;
import com.coreflows.campaign.core.application.port.in.CollaborationUseCase;
import com.coreflows.campaign.core.application.port.in.CollaborationUseCase.TaskAction;
import com.coreflows.campaign.core.application.port.in.PageQuery;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import org.springframework.http.HttpStatus;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;
import com.coreflows.campaign.core.application.port.out.TaskRevisionRepositoryPort.Revision;

import java.time.Instant;
import java.util.List;
import java.util.Locale;
import java.util.UUID;

/** Workspace Business ↔ KOC: điều khoản (BR-10.x), task (BR-5.3), tin nhắn (BR-3.4). */
@RestController
@RequestMapping("/api/v1")
public class WorkspaceController {

    private final CollaborationUseCase collaboration;

    public WorkspaceController(CollaborationUseCase collaboration) {
        this.collaboration = collaboration;
    }

    @GetMapping("/workspaces/{id}")
    public WorkspaceResponse get(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID id) {
        return WorkspaceResponse.from(collaboration.get(JwtClaims.toActor(jwt), id));
    }

    /** KOC đồng ý điều khoản → chính thức tham gia campaign. */
    @PostMapping("/workspaces/{id}/agreement/confirm")
    @PreAuthorize("hasRole('KOC')")
    public WorkspaceResponse confirmAgreement(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID id) {
        return WorkspaceResponse.from(collaboration.confirmAgreement(JwtClaims.toActor(jwt), id));
    }

    /** Business đổi điều khoản → bản cũ superseded, KOC phải xác nhận lại. */
    @PostMapping("/workspaces/{id}/agreements")
    @PreAuthorize("hasRole('BUSINESS')")
    public WorkspaceResponse reviseTerms(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID id,
                                         @Valid @RequestBody ReviseTermsRequest request) {
        return WorkspaceResponse.from(collaboration.reviseTerms(JwtClaims.toActor(jwt), id, request.termsVersion()));
    }

    @PostMapping("/workspaces/{id}/tasks")
    @PreAuthorize("hasRole('BUSINESS')")
    @ResponseStatus(HttpStatus.CREATED)
    public TaskResponse createTask(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID id,
                                   @Valid @RequestBody TaskRequest request) {
        return TaskResponse.from(collaboration.createTask(JwtClaims.toActor(jwt), id, request.title(),
                request.description(), request.deadline(), request.weightPercent(),
                request.kpiTargetViews(), request.kpiTargetLikes()));
    }

    /** Sửa nhiệm vụ KOC chưa bắt đầu (tiêu đề, mô tả, hạn, tỷ lệ %). */
    @PutMapping("/tasks/{id}")
    @PreAuthorize("hasRole('BUSINESS')")
    public TaskResponse updateTask(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID id,
                                   @Valid @RequestBody TaskRequest request) {
        return TaskResponse.from(collaboration.updateTask(JwtClaims.toActor(jwt), id, request.title(),
                request.description(), request.deadline(), request.weightPercent(),
                request.kpiTargetViews(), request.kpiTargetLikes()));
    }

    /** Xoá nhiệm vụ KOC chưa bắt đầu. */
    @DeleteMapping("/tasks/{id}")
    @PreAuthorize("hasRole('BUSINESS')")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void deleteTask(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID id) {
        collaboration.deleteTask(JwtClaims.toActor(jwt), id);
    }

    /** Đổi tỷ lệ % thù lao của task (tổng các task của KOC ≤ 100%), trước khi chốt điểm. */
    @PutMapping("/tasks/{id}/weight")
    @PreAuthorize("hasRole('BUSINESS')")
    public TaskResponse changeTaskWeight(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID id,
                                         @Valid @RequestBody TaskWeightRequest request) {
        return TaskResponse.from(collaboration.changeTaskWeight(JwtClaims.toActor(jwt), id, request.weightPercent()));
    }

    /** Mô hình task_weighted: chấm điểm 0–10 cho task DONE; chấm lại được tới khi chốt điểm. */
    @PutMapping("/tasks/{id}/score")
    @PreAuthorize("hasRole('BUSINESS')")
    public TaskResponse scoreTask(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID id,
                                  @Valid @RequestBody TaskScoreRequest request) {
        return TaskResponse.from(collaboration.scoreTask(JwtClaims.toActor(jwt), id, request.score()));
    }

    /**
     * Mô hình task_weighted, task có mục tiêu KPI: Business chỉnh tay % đạt (0–100) cho task DONE, trước khi chốt.
     * Thấp hơn % tự tính từ số đo (hoặc chưa có số đo) thì bắt buộc {@code reason}.
     */
    @PutMapping("/tasks/{id}/achieved-percent")
    @PreAuthorize("hasRole('BUSINESS')")
    public TaskResponse overrideAchievedPercent(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID id,
                                                @Valid @RequestBody AchievedPercentRequest request) {
        return TaskResponse.from(collaboration.overrideAchievedPercent(JwtClaims.toActor(jwt), id,
                request.achievedPercent(), request.reason()));
    }

    /** Mô hình task_weighted: chốt điểm (mọi task DONE + có điểm, tổng 100%). payment-service cũng gọi trước khi chi. */
    @PostMapping("/workspaces/{id}/scores/finalize")
    @PreAuthorize("hasRole('BUSINESS')")
    public WorkspaceResponse finalizeScores(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID id) {
        return WorkspaceResponse.from(collaboration.finalizeScores(JwtClaims.toActor(jwt), id));
    }

    @GetMapping("/workspaces/{id}/tasks")
    public List<TaskResponse> listTasks(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID id) {
        return collaboration.listTasks(JwtClaims.toActor(jwt), id).stream().map(TaskResponse::from).toList();
    }

    /** KOC: start, submit. Business: request-revision, complete. */
    @PostMapping("/tasks/{id}/{action}")
    public TaskResponse changeTaskStatus(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID id,
                                         @PathVariable String action) {
        TaskAction taskAction = TaskAction.valueOf(action.replace('-', '_').toUpperCase(Locale.ROOT));
        return TaskResponse.from(collaboration.changeTaskStatus(JwtClaims.toActor(jwt), id, taskAction));
    }

    @PostMapping("/tasks/{id}/sync-approved-draft")
    @PreAuthorize("hasAnyRole('KOC', 'BUSINESS')")
    public TaskResponse reconcileApprovedDraft(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID id) {
        return TaskResponse.from(collaboration.reconcileApprovedDraft(JwtClaims.toActor(jwt), id, jwt.getTokenValue()));
    }

    @PostMapping("/tasks/{id}/reopen-revision")
    @PreAuthorize("hasRole('BUSINESS')")
    public TaskResponse reopenRevision(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID id,
                                       @Valid @RequestBody ReopenRevisionRequest request) {
        return TaskResponse.from(collaboration.reopenRevision(JwtClaims.toActor(jwt), id,
                request.draftId(), request.deadline(), jwt.getTokenValue()));
    }

    @PostMapping("/tasks/{id}/extend-deadline")
    @PreAuthorize("hasRole('BUSINESS')")
    public TaskResponse extendDeadline(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID id,
                                       @Valid @RequestBody ExtendDeadlineRequest request) {
        return TaskResponse.from(collaboration.extendOverdue(JwtClaims.toActor(jwt), id, request.deadline()));
    }

    public record ExtendDeadlineRequest(@NotNull Instant deadline) {}

    @GetMapping("/tasks/{id}/revision-deadline")
    @PreAuthorize("hasRole('BUSINESS')")
    public RevisionDeadlineResponse revisionDeadline(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID id,
                                                      @RequestParam UUID draftId) {
        return new RevisionDeadlineResponse(collaboration.taskRevision(JwtClaims.toActor(jwt), id, draftId)
                .map(Revision::newDeadline).orElse(null));
    }

    @GetMapping("/tasks/late-submissions")
    @PreAuthorize("hasAnyRole('ADMIN', 'MODERATOR')")
    public LateSubmissionPage lateSubmissions(@AuthenticationPrincipal Jwt jwt,
                                               @RequestParam(defaultValue = "0") int page,
                                               @RequestParam(defaultValue = "20") int size) {
        if (page < 0 || size < 1 || size > 100) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Invalid page or size");
        }
        var rows = collaboration.lateSubmissions(JwtClaims.toActor(jwt), size + 1, (long) page * size);
        return new LateSubmissionPage(rows.subList(0, Math.min(size, rows.size())), rows.size() > size);
    }

    public record ReopenRevisionRequest(@NotNull UUID draftId, @NotNull Instant deadline) {}

    public record RevisionDeadlineResponse(Instant deadline) {}

    public record LateSubmissionPage(List<Revision> items, boolean hasMore) {}

/** KOC: danh sách task của họ trên mọi workspace đang hoạt động — kèm campaignId/campaignName. */
    @GetMapping("/tasks/mine")
    @PreAuthorize("hasRole('KOC')")
    public PageResponse<TaskWithCampaignResponse> listMyKocTasks(@AuthenticationPrincipal Jwt jwt,
                                                                   @RequestParam(defaultValue = "0") int page,
                                                                   @RequestParam(defaultValue = "10") int size) {
        return PageResponse.from(
                collaboration.listMyKocTasks(JwtClaims.toActor(jwt), new PageQuery(page, size))
                        .map(TaskWithCampaignResponse::from));
    }

    /** B-02: tasks OVERDUE cua business (hoac admin/moderator) — kèm campaignId/campaignName. */
    @GetMapping("/tasks")
    @PreAuthorize("hasAnyRole('BUSINESS', 'ADMIN', 'MODERATOR')")
    public List<TaskWithCampaignResponse> listTasks(@AuthenticationPrincipal Jwt jwt,
                                                    @RequestParam(required = false) String status) {
        return collaboration.listOverdueTasks(JwtClaims.toActor(jwt)).stream()
                .map(TaskWithCampaignResponse::from).toList();
    }

    @PostMapping("/workspaces/{id}/messages")
    @ResponseStatus(HttpStatus.CREATED)
    public MessageResponse sendMessage(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID id,
                                       @Valid @RequestBody MessageRequest request) {
        return MessageResponse.from(collaboration.sendMessage(JwtClaims.toActor(jwt), id, request.message()));
    }

    @GetMapping("/workspaces/{id}/messages")
    public PageResponse<MessageResponse> listMessages(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID id,
                                                      @RequestParam(defaultValue = "0") int page,
                                                      @RequestParam(defaultValue = "50") int size) {
        return PageResponse.from(collaboration.listMessages(JwtClaims.toActor(jwt), id, new PageQuery(page, size))
                .map(MessageResponse::from));
    }
}
