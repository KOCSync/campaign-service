package com.coreflows.campaign.core.domain.model;

import java.time.Instant;
import java.util.UUID;

/**
 * Một phiên bản điều khoản hợp tác trong workspace (collaboration_agreements). Thuộc aggregate {@link Workspace}.
 * State Machine 1: pending → confirmed → superseded (khi Business đổi điều khoản — BR-10.2).
 */
public record Agreement(UUID id, String termsVersion, AgreementStatus status, Instant confirmedAt,
                        AuditInfo audit) {

    static Agreement pending(String termsVersion) {
        return new Agreement(UUID.randomUUID(), termsVersion, AgreementStatus.PENDING, null, null);
    }

    Agreement confirmed(Instant now) {
        return new Agreement(id, termsVersion, AgreementStatus.CONFIRMED, now, audit);
    }

    Agreement superseded() {
        return new Agreement(id, termsVersion, AgreementStatus.SUPERSEDED, confirmedAt, audit);
    }

    public boolean isCurrent() {
        return status != AgreementStatus.SUPERSEDED;
    }
}
