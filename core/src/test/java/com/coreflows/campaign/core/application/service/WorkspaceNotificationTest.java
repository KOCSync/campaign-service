package com.coreflows.campaign.core.application.service;

import com.coreflows.campaign.core.application.port.in.Actor;
import com.coreflows.campaign.core.application.port.out.IdentityInternalPort;
import com.coreflows.campaign.core.application.port.out.NotificationPort;
import com.coreflows.campaign.core.application.port.out.Repositories.CampaignRepositoryPort;
import com.coreflows.campaign.core.application.port.out.Repositories.InvitationRepositoryPort;
import com.coreflows.campaign.core.application.port.out.Repositories.MessageRepositoryPort;
import com.coreflows.campaign.core.application.port.out.Repositories.WorkspaceRepositoryPort;
import com.coreflows.campaign.core.domain.model.Campaign;
import com.coreflows.campaign.core.domain.model.CampaignDetails;
import com.coreflows.campaign.core.domain.model.Invitation;
import com.coreflows.campaign.core.domain.model.UserRole;
import com.coreflows.campaign.core.domain.model.Workspace;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Proxy;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;

class WorkspaceNotificationTest {
    @Test
    void businessMessageTargetsKocIdentityAndQueuesEmailWithWorkspaceContext() {
        Instant now = Instant.parse("2026-01-01T00:00:00Z");
        UUID businessId = UUID.randomUUID();
        UUID kocId = UUID.randomUUID();
        UUID recipientId = UUID.randomUUID();
        Campaign campaign = Campaign.draft(businessId, "CPNTEST",
                new CampaignDetails("Fixture", null, null, null, null, null, null, List.of()));
        Invitation invitation = Invitation.send(campaign.getId(), kocId, 1, now.plusSeconds(3600), now);
        Workspace workspace = Workspace.openFor(invitation.getId());
        var campaigns = stub(CampaignRepositoryPort.class, Optional.of(campaign));
        var invitations = stub(InvitationRepositoryPort.class, Optional.of(invitation));
        var workspaces = stub(WorkspaceRepositoryPort.class, Optional.of(workspace));
        var messages = (MessageRepositoryPort) Proxy.newProxyInstance(getClass().getClassLoader(),
                new Class<?>[]{MessageRepositoryPort.class}, (proxy, method, args) -> args[0]);
        IdentityInternalPort identity = new IdentityInternalPort() {
            public UUID userIdByBusinessProfile(UUID id) { return null; }
            public UUID userIdByKocProfile(UUID id) { return null; }
            public UserIdAndEmail userIdAndEmailByKocProfile(UUID id) {
                assertThat(id).isEqualTo(kocId);
                return new UserIdAndEmail(recipientId, "fixture@example.invalid");
            }
        };
        AtomicReference<UUID> recipient = new AtomicReference<>();
        AtomicReference<String> email = new AtomicReference<>();
        AtomicReference<Map<String, String>> data = new AtomicReference<>();
        NotificationPort notification = new NotificationPort() {
            public void notify(UUID id, String title, String body, String type) {
                throw new AssertionError("Expected KOC email and workspace context");
            }
            public void notify(UUID id, String title, String body, String type, String address,
                               Map<String, String> metadata) {
                recipient.set(id);
                email.set(address);
                data.set(metadata);
            }
        };
        var tx = new com.coreflows.campaign.core.application.port.out.TransactionPort() {
            @Override public <T> T inTransaction(java.util.function.Supplier<T> action) { return action.get(); }
        };
        var service = new CollaborationService(campaigns, invitations, workspaces, null, messages,
                tx, identity, notification, Clock.fixed(now, ZoneOffset.UTC));

        service.sendMessage(new Actor(UUID.randomUUID(), UserRole.BUSINESS, businessId, null),
                workspace.getId(), "Nhắc nhiệm vụ quá hạn");

        assertThat(recipient.get()).isEqualTo(recipientId);
        assertThat(email.get()).isEqualTo("fixture@example.invalid");
        assertThat(data.get()).containsEntry("workspaceId", workspace.getId().toString())
                .containsEntry("campaignId", campaign.getId().toString());
    }

    private static <T> T stub(Class<T> type, Object result) {
        return type.cast(Proxy.newProxyInstance(type.getClassLoader(), new Class<?>[]{type},
                (proxy, method, args) -> result));
    }
}
