package com.coreflows.campaign.core.application.service;

import com.coreflows.campaign.core.application.port.in.Actor;
import com.coreflows.campaign.core.application.port.in.CollaborationUseCase;
import com.coreflows.campaign.core.application.port.in.PageQuery;
import com.coreflows.campaign.core.application.port.in.PageResult;
import com.coreflows.campaign.core.application.port.out.IdentityInternalPort;
import com.coreflows.campaign.core.application.port.out.NotificationPort;
import com.coreflows.campaign.core.application.port.out.Repositories.CampaignRepositoryPort;
import com.coreflows.campaign.core.application.port.out.Repositories.InvitationRepositoryPort;
import com.coreflows.campaign.core.application.port.out.Repositories.MessageRepositoryPort;
import com.coreflows.campaign.core.application.port.out.Repositories.TaskRepositoryPort;
import com.coreflows.campaign.core.application.port.out.Repositories.WorkspaceRepositoryPort;
import com.coreflows.campaign.core.application.port.out.TransactionPort;
import com.coreflows.campaign.core.domain.exception.NotFoundException;
import com.coreflows.campaign.core.domain.exception.OperationNotPermittedException;
import com.coreflows.campaign.core.domain.model.Campaign;
import com.coreflows.campaign.core.domain.model.Invitation;
import com.coreflows.campaign.core.domain.model.Message;
import com.coreflows.campaign.core.domain.model.Task;
import com.coreflows.campaign.core.domain.model.TaskStatus;
import com.coreflows.campaign.core.domain.model.Workspace;

import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.stream.Collectors;
import java.util.function.Function;

public class CollaborationService implements CollaborationUseCase {

    private final CampaignRepositoryPort campaigns;
    private final InvitationRepositoryPort invitations;
    private final WorkspaceRepositoryPort workspaces;
    private final TaskRepositoryPort tasks;
    private final MessageRepositoryPort messages;
    private final TransactionPort tx;
    private final IdentityInternalPort identity;
    private final NotificationPort notification;
    private final Clock clock;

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

    @Override
    public WorkspaceView get(Actor actor, UUID workspaceId) {
        Context ctx = load(workspaceId);
        Access.requireParticipantOrStaff(actor, ctx.campaign(), ctx.invitation());
        return ctx.view();
    }

    @Override
    public WorkspaceView confirmAgreement(Actor actor, UUID workspaceId) {
        return tx.inTransaction(() -> {
            Context ctx = load(workspaceId);
            Access.requireKoc(actor, ctx.invitation());
            ctx.workspace().confirmAgreement(clock.instant());
            return new WorkspaceView(workspaces.save(ctx.workspace()), ctx.invitation());
        });
    }

    @Override
    public WorkspaceView reviseTerms(Actor actor, UUID workspaceId, String termsVersion) {
        return tx.inTransaction(() -> {
            Context ctx = load(workspaceId);
            Access.requireOwner(actor, ctx.campaign());
            ctx.workspace().reviseTerms(termsVersion);
            return new WorkspaceView(workspaces.save(ctx.workspace()), ctx.invitation());
        });
    }

    @Override
    public Task createTask(Actor actor, UUID workspaceId, String title, String description, Instant deadline) {
        Context ctx = load(workspaceId);
        Access.requireOwner(actor, ctx.campaign());
        ctx.workspace().requireActive();
        return tasks.save(Task.create(workspaceId, title, description, deadline));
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
            Task task = tasks.findById(taskId).orElseThrow(() -> new NotFoundException("Task", taskId));
            Context ctx = load(task.getWorkspaceId());
            ctx.workspace().requireActive();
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
                    task.requestRevision();
                }
                case COMPLETE -> {
                    Access.requireOwner(actor, ctx.campaign());
                    task.complete();
                }
            }
            return tasks.save(task);
        });
    }

    @Override
    public Message sendMessage(Actor actor, UUID workspaceId, String message) {
        Context ctx = load(workspaceId);
        Access.requireParticipant(actor, ctx.campaign(), ctx.invitation());
        ctx.workspace().requireActive();
        Message saved = messages.save(Message.send(workspaceId, actor.userId(), message, clock.instant()));
        notifyParticipant(actor, ctx, workspaceId);
        return saved;
    }

    private void notifyParticipant(Actor actor, Context ctx, UUID workspaceId) {
        try {
            String campaignName = ctx.campaign().getDetails().name();
            if (actor.isKoc(ctx.invitation().getKocId())) {
                UUID toId = identity.userIdByBusinessProfile(ctx.campaign().getBusinessId());
                if (toId == null) return;
                String title = "Tin nhắn mới từ KOC";
                String body = "Bạn có tin nhắn mới từ chiến dịch \"" + campaignName + "\"";
                notification.notify(toId, title, body, "SYSTEM");
            } else {
                IdentityInternalPort.UserIdAndEmail koc = identity.userIdAndEmailByKocProfile(ctx.invitation().getKocId());
                if (koc == null || koc.userId() == null) return;
                String title = "Nhắc nhở từ doanh nghiệp";
                String body = "Bạn có tin nhắn mới từ chiến dịch \"" + campaignName + "\"";
                notification.notify(koc.userId(), title, body, "SYSTEM", koc.email(),
                        Map.of("workspaceId", workspaceId.toString(),
                                "campaignId", ctx.campaign().getId().toString()));
            }
        } catch (Exception e) {
            // Không làm gián đoạn gửi tin nhắn nếu notify lỗi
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
                if (task.markOverdueIfLate(now)) {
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
            // Không làm gián đoạn scheduler nếu notify lỗi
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

    private Context load(UUID workspaceId) {
        Workspace workspace = workspaces.findById(workspaceId)
                .orElseThrow(() -> new NotFoundException("Workspace", workspaceId));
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
