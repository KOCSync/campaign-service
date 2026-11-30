package com.coreflows.campaign.core.application.service;

import com.coreflows.campaign.core.application.port.in.Actor;
import com.coreflows.campaign.core.application.port.out.ApprovedDraftLookupPort;
import com.coreflows.campaign.core.application.port.out.Repositories.*;
import com.coreflows.campaign.core.application.port.out.TransactionPort;
import com.coreflows.campaign.core.domain.exception.OperationNotPermittedException;
import com.coreflows.campaign.core.domain.model.*;
import org.junit.jupiter.api.Test;
import java.lang.reflect.Proxy;
import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Supplier;
import static org.assertj.core.api.Assertions.*;

class ApprovedDraftReconciliationTest {
    private final Instant now = Instant.parse("2026-11-30T00:00:00Z");
    private final UUID kocId = UUID.randomUUID();
    private final UUID businessId = UUID.randomUUID();
    private final Campaign campaign = Campaign.draft(businessId, "CPNTEST",
            new CampaignDetails("Fixture", null, null, null, null, null, null, List.of()));
    private final Invitation invitation = Invitation.send(campaign.getId(), kocId, 1, now.plusSeconds(3600), now);
    private final Workspace workspace = Workspace.openFor(invitation.getId());
    private final Task task = Task.create(workspace.getId(), "Task", null, now.plusSeconds(3600));
    private final Actor owner = new Actor(UUID.randomUUID(), UserRole.KOC, null, kocId);

    @Test
    void approvedDraftRepairsAnInProgressTaskAndIsIdempotent() {
        task.start();
        var service = service((taskId, campaignId, ownerId, token) ->
                taskId.equals(task.getId()) && campaignId.equals(campaign.getId()) && ownerId.equals(kocId));
        assertThat(service.reconcileApprovedDraft(owner, task.getId(), "jwt").getStatus()).isEqualTo(TaskStatus.DONE);
        assertThat(service.reconcileApprovedDraft(owner, task.getId(), "jwt").getStatus()).isEqualTo(TaskStatus.DONE);
    }

    @Test
    void unapprovedDraftOrAnotherKocCannotCompleteTheTask() {
        task.start();
        var service = service((taskId, campaignId, ownerId, token) -> false);
        assertThatThrownBy(() -> service.reconcileApprovedDraft(owner, task.getId(), "jwt"))
                .isInstanceOf(OperationNotPermittedException.class);
        Actor other = new Actor(UUID.randomUUID(), UserRole.KOC, null, UUID.randomUUID());
        assertThatThrownBy(() -> service.reconcileApprovedDraft(other, task.getId(), "jwt"))
                .isInstanceOf(OperationNotPermittedException.class);
        assertThat(task.getStatus()).isEqualTo(TaskStatus.IN_PROGRESS);
    }

    @Test
    void approvedLateDraftRepairsOverdueTask() {
        task.start();
        task.markOverdueIfLate(now.plusSeconds(7200));
        var service = service((taskId, campaignId, ownerId, token) -> true);
        assertThat(service.reconcileApprovedDraft(owner, task.getId(), "jwt").getStatus()).isEqualTo(TaskStatus.DONE);
    }

    private CollaborationService service(ApprovedDraftLookupPort lookup) {
        var campaigns = stub(CampaignRepositoryPort.class, Optional.of(campaign));
        var invitations = stub(InvitationRepositoryPort.class, Optional.of(invitation));
        var workspaces = stub(WorkspaceRepositoryPort.class, Optional.of(workspace));
        var tasks = (TaskRepositoryPort) Proxy.newProxyInstance(getClass().getClassLoader(),
                new Class<?>[]{TaskRepositoryPort.class}, (proxy, method, args) ->
                        method.getName().equals("save") ? args[0] : Optional.of(task));
        TransactionPort tx = new TransactionPort() {
            @Override public <T> T inTransaction(Supplier<T> action) { return action.get(); }
        };
        return new CollaborationService(campaigns, invitations, workspaces, tasks, null, tx,
                null, null, Clock.systemUTC(), lookup);
    }

    private static <T> T stub(Class<T> type, Object result) {
        return type.cast(Proxy.newProxyInstance(type.getClassLoader(), new Class<?>[]{type},
                (proxy, method, args) -> result));
    }
}
