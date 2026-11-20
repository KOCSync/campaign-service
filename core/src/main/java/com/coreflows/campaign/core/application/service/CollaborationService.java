package com.coreflows.campaign.core.application.service;

import com.coreflows.campaign.core.application.port.in.Actor;
import com.coreflows.campaign.core.application.port.in.CollaborationUseCase;
import com.coreflows.campaign.core.application.port.in.PageQuery;
import com.coreflows.campaign.core.application.port.in.PageResult;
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
import java.util.List;
import java.util.UUID;
import java.util.stream.Collectors;

public class CollaborationService implements CollaborationUseCase {

    private final CampaignRepositoryPort campaigns;
    private final InvitationRepositoryPort invitations;
    private final WorkspaceRepositoryPort workspaces;
    private final TaskRepositoryPort tasks;
    private final MessageRepositoryPort messages;
    private final TransactionPort tx;
    private final Clock clock;

    public CollaborationService(CampaignRepositoryPort campaigns, InvitationRepositoryPort invitations,
                                WorkspaceRepositoryPort workspaces, TaskRepositoryPort tasks,
                                MessageRepositoryPort messages, TransactionPort tx, Clock clock) {
        this.campaigns = campaigns;
        this.invitations = invitations;
        this.workspaces = workspaces;
        this.tasks = tasks;
        this.messages = messages;
        this.tx = tx;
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
        return messages.save(Message.send(workspaceId, actor.userId(), message, clock.instant()));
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
                    flagged++;
                }
            }
            return flagged;
        });
    }

    @Override
    public PageResult<Task> listMyKocTasks(Actor actor, PageQuery page) {
        if (actor.kocProfileId() == null) {
            throw new OperationNotPermittedException("Only KOC can list their tasks");
        }
        return tasks.findByKocId(actor.kocProfileId(), page);
    }

    @Override
    public List<Task> listOverdueTasks(Actor actor) {
        if (actor.isStaff()) {
            List<Workspace> all = workspaces.findByCampaignId(null);
            // staff: lấy workspace từ mọi campaign — tạm lấy hết
            return tasks.findByWorkspaceIds(all.stream().map(Workspace::getId).toList()).stream()
                    .filter(t -> t.getStatus() == TaskStatus.OVERDUE).toList();
        }
        Access.requireBusiness(actor);
        List<Campaign> owned = campaigns.search(actor.businessProfileId(), null, new PageQuery(0, 1000)).items();
        List<UUID> workspaceIds = owned.stream()
                .flatMap(c -> workspaces.findByCampaignId(c.getId()).stream())
                .map(Workspace::getId)
                .collect(Collectors.toList());
        return tasks.findByWorkspaceIds(workspaceIds).stream()
                .filter(t -> t.getStatus() == TaskStatus.OVERDUE).toList();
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
