package com.coreflows.campaign.core.application.service;

import com.coreflows.campaign.core.application.port.in.Actor;
import com.coreflows.campaign.core.application.port.out.Repositories.*;
import com.coreflows.campaign.core.application.port.out.TransactionPort;
import com.coreflows.campaign.core.domain.exception.ConflictException;
import com.coreflows.campaign.core.domain.model.*;
import org.junit.jupiter.api.Test;
import java.lang.reflect.Proxy;
import java.math.BigDecimal;
import java.time.*;
import java.util.*;
import java.util.function.Supplier;
import static org.assertj.core.api.Assertions.*;

class RecruitmentCapacityTest {
    @Test
    void secondKocCannotAcceptWhenOneSlotIsTaken() {
        Instant now = Instant.parse("2026-12-08T00:00:00Z");
        Campaign campaign = Campaign.draft(UUID.randomUUID(), "CPNTEST", new CampaignDetails("Test", "PR",
                new BigDecimal("50000000"), 1, PaymentModel.FIXED, LocalDate.of(2026, 12, 9),
                LocalDate.of(2026, 12, 31), List.of("tiktok")));
        campaign.replaceContentFormats(List.of("video"));
        campaign.submitForRecruitment();
        UUID koc1 = UUID.randomUUID(), koc2 = UUID.randomUUID();
        Invitation first = Invitation.send(campaign.getId(), koc1, 1000, now.plusSeconds(100), now);
        Invitation second = Invitation.send(campaign.getId(), koc2, 1000, now.plusSeconds(100), now);
        var list = List.of(first, second);
        CampaignRepositoryPort campaigns = proxy(CampaignRepositoryPort.class, (name, args) -> Optional.of(campaign));
        InvitationRepositoryPort invitations = proxy(InvitationRepositoryPort.class, (name, args) -> switch (name) {
            case "findById" -> list.stream().filter(i -> i.getId().equals(args[0])).findFirst();
            case "countByCampaignIdAndStatus" -> list.stream().filter(i -> i.getStatus() == InvitationStatus.ACCEPTED).count();
            case "findByCampaignId" -> list;
            case "save" -> args[0];
            default -> throw new UnsupportedOperationException(name);
        });
        WorkspaceRepositoryPort workspaces = proxy(WorkspaceRepositoryPort.class, (name, args) -> args[0]);
        TransactionPort tx = new TransactionPort() { public <T> T inTransaction(Supplier<T> a) { return a.get(); } };
        var service = new RecruitmentService(campaigns, invitations, workspaces, tx, Clock.fixed(now, ZoneOffset.UTC), id -> true);
        assertThat(service.campaignHasAvailableSlots(campaign.getId())).isTrue();
        service.accept(new Actor(UUID.randomUUID(), UserRole.KOC, null, koc1), first.getId());
        assertThat(service.campaignHasAvailableSlots(campaign.getId())).isFalse();
        assertThatThrownBy(() -> service.accept(new Actor(UUID.randomUUID(), UserRole.KOC, null, koc2), second.getId()))
                .isInstanceOf(ConflictException.class);
        assertThat(second.getStatus()).isEqualTo(InvitationStatus.PENDING);
    }
    private interface Call { Object invoke(String name, Object[] args); }
    private static <T> T proxy(Class<T> type, Call call) {
        return type.cast(Proxy.newProxyInstance(type.getClassLoader(), new Class<?>[]{type},
                (proxy, method, args) -> call.invoke(method.getName(), args)));
    }
}
