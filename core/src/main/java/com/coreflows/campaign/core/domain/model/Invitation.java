package com.coreflows.campaign.core.domain.model;

import com.coreflows.campaign.core.domain.exception.DomainRuleViolationException;

import java.time.Instant;
import java.util.Objects;
import java.util.UUID;

/**
 * Lời mời KOC tham gia campaign (CF2). State Machine 1: pending → accepted / declined / expired.
 * Accept chưa phải là tham gia chính thức — còn phải xác nhận điều khoản (Agreement, BR-10.1).
 */
public class Invitation {

    private final UUID id;
    private final UUID campaignId;
    private final UUID kocId;
    private long offeredFee;
    private InvitationStatus status;
    private final Instant sentAt;
    private final Instant responseDeadline;
    private Instant respondedAt;
    private final AuditInfo audit;

    private Invitation(UUID id, UUID campaignId, UUID kocId, long offeredFee, InvitationStatus status, Instant sentAt,
                       Instant responseDeadline, Instant respondedAt, AuditInfo audit) {
        this.id = Objects.requireNonNull(id, "id");
        this.campaignId = Objects.requireNonNull(campaignId, "campaignId");
        this.kocId = Objects.requireNonNull(kocId, "kocId");
        this.offeredFee = offeredFee;
        this.status = Objects.requireNonNull(status, "status");
        this.sentAt = Objects.requireNonNull(sentAt, "sentAt");
        this.responseDeadline = Objects.requireNonNull(responseDeadline, "responseDeadline");
        this.respondedAt = respondedAt;
        this.audit = audit;
    }

    /** Hạn trả lời phải ở tương lai (BR-2.2). */
    public static Invitation send(UUID campaignId, UUID kocId, long offeredFee, Instant responseDeadline, Instant now) {
        if (offeredFee <= 0) {
            throw new DomainRuleViolationException("offeredFee must be positive");
        }
        if (responseDeadline == null || !responseDeadline.isAfter(now)) {
            throw new DomainRuleViolationException("responseDeadline must be in the future");
        }
        return new Invitation(UUID.randomUUID(), campaignId, kocId, offeredFee, InvitationStatus.PENDING, now,
                responseDeadline, null, null);
    }

    public static Invitation restore(UUID id, UUID campaignId, UUID kocId, long offeredFee,
                                     InvitationStatus status, Instant sentAt,
                                     Instant responseDeadline, Instant respondedAt, AuditInfo audit) {
        return new Invitation(id, campaignId, kocId, offeredFee, status, sentAt, responseDeadline, respondedAt, audit);
    }

    public void accept(Instant now) {
        requireAnswerable(now);
        this.status = InvitationStatus.ACCEPTED;
        this.respondedAt = now;
    }

    public void decline(Instant now) {
        requireAnswerable(now);
        this.status = InvitationStatus.DECLINED;
        this.respondedAt = now;
    }

    /** Job hệ thống: quá hạn mà KOC chưa trả lời (BR-2.2). */
    public boolean expireIfOverdue(Instant now) {
        if (status != InvitationStatus.PENDING || now.isBefore(responseDeadline)) {
            return false;
        }
        this.status = InvitationStatus.EXPIRED;
        return true;
    }

    /** Campaign bị huỷ: chuyển PENDING/ACCEPTED → CANCELLED. */
    public void cancel() {
        if (status == InvitationStatus.PENDING || status == InvitationStatus.ACCEPTED) {
            this.status = InvitationStatus.CANCELLED;
            this.respondedAt = Instant.now();
        }
    }

    /**
     * Huỷ lời mời KOC chưa trả lời: Business tự huỷ, hoặc hệ thống huỷ khi campaign bắt đầu (READY_TO_RECRUIT → ACTIVE).
     * Chỉ PENDING; lời mời đã nhận / từ chối / hết hạn giữ nguyên.
     */
    public void revoke(Instant now) {
        if (status != InvitationStatus.PENDING) {
            throw new DomainRuleViolationException("Chỉ huỷ được lời mời đang chờ KOC trả lời (hiện "
                    + status.code() + ")");
        }
        this.status = InvitationStatus.CANCELLED;
        this.respondedAt = now;
    }

    private void requireAnswerable(Instant now) {
        if (status != InvitationStatus.PENDING) {
            throw new DomainRuleViolationException("Invitation is already " + status.code());
        }
        if (!now.isBefore(responseDeadline)) {
            throw new DomainRuleViolationException("Invitation response deadline has passed");
        }
    }

    public UUID getId() {
        return id;
    }

    public UUID getCampaignId() {
        return campaignId;
    }

    public UUID getKocId() {
        return kocId;
    }

    public long getOfferedFee() {
        return offeredFee;
    }

    public InvitationStatus getStatus() {
        return status;
    }

    public Instant getSentAt() {
        return sentAt;
    }

    public Instant getResponseDeadline() {
        return responseDeadline;
    }

    public Instant getRespondedAt() {
        return respondedAt;
    }

    public AuditInfo getAudit() {
        return audit;
    }
}
