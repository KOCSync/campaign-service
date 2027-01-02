package com.coreflows.campaign.core.application.service;

import com.coreflows.campaign.core.application.port.in.Actor;
import com.coreflows.campaign.core.application.port.out.ApprovedDraftLookupPort;
import com.coreflows.campaign.core.application.port.out.Repositories.*;
import com.coreflows.campaign.core.application.port.out.TransactionPort;
import com.coreflows.campaign.core.application.port.out.TaskRevisionRepositoryPort;
import com.coreflows.campaign.core.application.port.out.TaskRevisionRepositoryPort.Revision;
import com.coreflows.campaign.core.domain.exception.ConflictException;
import com.coreflows.campaign.core.domain.exception.OperationNotPermittedException;
import com.coreflows.campaign.core.domain.model.*;
import org.junit.jupiter.api.Test;
import java.lang.reflect.Proxy;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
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

    @Test
    void approvedDraftStillCompletesTaskOnCancelledWorkspaceUntilFinalized() {
        // Campaign bị dừng sau khi Business duyệt bản nháp nhưng trước khi sync task → KOC vẫn được tính phần này.
        task.start();
        workspace.close(true);
        var service = service((taskId, campaignId, ownerId, token) -> true);
        assertThat(service.reconcileApprovedDraft(owner, task.getId(), "jwt").getStatus()).isEqualTo(TaskStatus.DONE);
    }

    @Test
    void approvedDraftRejectedAfterScoresFinalized() {
        task.start();
        workspace.close(true);
        workspace.finalizeScores(now);
        var service = service((taskId, campaignId, ownerId, token) -> true);
        assertThatThrownBy(() -> service.reconcileApprovedDraft(owner, task.getId(), "jwt"))
                .hasMessageContaining("đã được chốt");
        assertThat(task.getStatus()).isEqualTo(TaskStatus.IN_PROGRESS);
    }

    private CollaborationService service(ApprovedDraftLookupPort lookup) {
        return service(lookup, null);
    }

    @Test
    void lateDraftReopensOnlyOnceAndKeepsTheDeadlineItMissed() {
        var originalDeadline = task.getDeadline();
        var submittedAt = originalDeadline.plusSeconds(900);
        task.start();
        task.markOverdueIfLate(submittedAt);
        var draftId = UUID.randomUUID();
        var rows = new ArrayList<Revision>();
        var store = new TaskRevisionRepositoryPort() {
            @Override public Optional<Revision> find(UUID id) {
                return rows.stream().filter(row -> row.draftId().equals(id)).findFirst();
            }
            @Override public void save(Revision revision) { rows.add(revision); }
            @Override public List<Revision> listLateSubmissions(int limit, long offset) { return rows; }
        };
        var lookup = new ApprovedDraftLookupPort() {
            @Override public boolean latestDraftApproved(UUID taskId, UUID campaignId, UUID kocId, String token) {
                return false;
            }
            @Override public Optional<RevisionDraft> latestRevision(UUID taskId, UUID campaignId, UUID kocId, String token) {
                return Optional.of(new RevisionDraft(draftId, submittedAt));
            }
        };
        var service = service(lookup, store);
        var business = new Actor(UUID.randomUUID(), UserRole.BUSINESS, businessId, null);
        var newDeadline = originalDeadline.plusSeconds(7200);

        assertThatThrownBy(() -> service.reopenRevision(owner, task.getId(), draftId, newDeadline, "jwt"))
                .isInstanceOf(OperationNotPermittedException.class);
        assertThatThrownBy(() -> service.reopenRevision(business, task.getId(), UUID.randomUUID(), newDeadline, "jwt"))
                .isInstanceOf(ConflictException.class);
        assertThat(service.reopenRevision(business, task.getId(), draftId, newDeadline, "jwt").getStatus())
                .isEqualTo(TaskStatus.IN_PROGRESS);
        service.reopenRevision(business, task.getId(), draftId, newDeadline, "jwt");
        assertThat(task.getDeadline()).isEqualTo(newDeadline);
        assertThat(rows).singleElement().satisfies(record -> {
            assertThat(record.previousDeadline()).isEqualTo(originalDeadline);
            assertThat(record.submittedAt()).isEqualTo(submittedAt);
            assertThat(record.kocId()).isEqualTo(kocId);
        });
    }

    private CollaborationService service(ApprovedDraftLookupPort lookup, TaskRevisionRepositoryPort revisions) {
        return service(lookup, revisions, task);
    }

    @Test
    void onlyCampaignOwnerCanExtendOverdueTask() {
        Task overdue = Task.create(workspace.getId(), "Late", null, now.minusSeconds(60));
        overdue.markOverdueIfLate(now);
        var service = service((a, b, c, d) -> false, null, overdue);
        var stranger = new Actor(UUID.randomUUID(), UserRole.BUSINESS, UUID.randomUUID(), null);
        var business = new Actor(UUID.randomUUID(), UserRole.BUSINESS, businessId, null);
        assertThatThrownBy(() -> service.extendOverdue(stranger, overdue.getId(), now.plusSeconds(60)))
                .isInstanceOf(OperationNotPermittedException.class);
        assertThat(overdue.getStatus()).isEqualTo(TaskStatus.OVERDUE);
        var result = service.extendOverdue(business, overdue.getId(), now.plusSeconds(3600));
        assertThat(result.getDeadline()).isEqualTo(now.plusSeconds(3600));
        assertThat(result.getStatus()).isEqualTo(TaskStatus.IN_PROGRESS);
        assertThatThrownBy(() -> service.extendOverdue(business, overdue.getId(), now.plusSeconds(7200)))
                .isInstanceOf(RuntimeException.class);
    }

    private CollaborationService service(ApprovedDraftLookupPort lookup, TaskRevisionRepositoryPort revisions, Task selectedTask) {
        var campaigns = stub(CampaignRepositoryPort.class, Optional.of(campaign));
        var invitations = stub(InvitationRepositoryPort.class, Optional.of(invitation));
        var workspaces = stub(WorkspaceRepositoryPort.class, Optional.of(workspace));
        var tasks = (TaskRepositoryPort) Proxy.newProxyInstance(getClass().getClassLoader(),
                new Class<?>[]{TaskRepositoryPort.class}, (proxy, method, args) ->
                        method.getName().equals("save") ? args[0] : Optional.of(selectedTask));
        TransactionPort tx = new TransactionPort() {
            @Override public <T> T inTransaction(Supplier<T> action) { return action.get(); }
        };
        var messages = (MessageRepositoryPort) Proxy.newProxyInstance(getClass().getClassLoader(),
                new Class<?>[]{MessageRepositoryPort.class}, (proxy, method, args) -> args[0]);
        return new CollaborationService(campaigns, invitations, workspaces, tasks, messages, tx,
                null, null, Clock.fixed(now, ZoneOffset.UTC), lookup, revisions);
    }

    private static <T> T stub(Class<T> type, Object result) {
        return type.cast(Proxy.newProxyInstance(type.getClassLoader(), new Class<?>[]{type},
                (proxy, method, args) -> result));
    }
}
