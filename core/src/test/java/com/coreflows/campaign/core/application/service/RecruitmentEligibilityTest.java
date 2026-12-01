package com.coreflows.campaign.core.application.service;

import com.coreflows.campaign.core.application.port.in.Actor;
import com.coreflows.campaign.core.application.port.out.Repositories.InvitationRepositoryPort;
import com.coreflows.campaign.core.application.port.out.TransactionPort;
import com.coreflows.campaign.core.domain.exception.DomainRuleViolationException;
import com.coreflows.campaign.core.domain.model.Invitation;
import com.coreflows.campaign.core.domain.model.UserRole;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Proxy;
import java.time.Clock;
import java.time.Instant;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Supplier;

import static org.assertj.core.api.Assertions.assertThatThrownBy;

class RecruitmentEligibilityTest {
    @Test
    void businessCannotInviteAnIneligibleKoc() {
        var service = new RecruitmentService(null, null, null, null, Clock.systemUTC(), id -> false);
        var business = new Actor(UUID.randomUUID(), UserRole.BUSINESS, UUID.randomUUID(), null);
        assertThatThrownBy(() -> service.invite(business, UUID.randomUUID(), UUID.randomUUID(), 1, Instant.now()))
                .isInstanceOf(DomainRuleViolationException.class);
    }

    @Test
    void oldInvitationCannotBeAcceptedAfterKocBecomesIneligible() {
        UUID kocId = UUID.randomUUID();
        var invitation = Invitation.send(UUID.randomUUID(), kocId, 1, Instant.now().plusSeconds(3600), Instant.now());
        var invitations = (InvitationRepositoryPort) Proxy.newProxyInstance(
                InvitationRepositoryPort.class.getClassLoader(), new Class<?>[]{InvitationRepositoryPort.class},
                (proxy, method, args) -> {
                    if (method.getName().equals("findById")) return Optional.of(invitation);
                    throw new AssertionError("Invitation must not be changed");
                });
        TransactionPort tx = new TransactionPort() {
            @Override public <T> T inTransaction(Supplier<T> work) { return work.get(); }
        };
        var service = new RecruitmentService(null, invitations, null, tx, Clock.systemUTC(), id -> false);
        var koc = new Actor(UUID.randomUUID(), UserRole.KOC, null, kocId);
        assertThatThrownBy(() -> service.accept(koc, invitation.getId()))
                .isInstanceOf(DomainRuleViolationException.class);
    }
}
