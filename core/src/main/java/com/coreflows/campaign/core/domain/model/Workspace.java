package com.coreflows.campaign.core.domain.model;

import com.coreflows.campaign.core.domain.exception.DomainRuleViolationException;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;

/**
 * Workspace hợp tác Business ↔ KOC, tự sinh khi KOC accept lời mời (BR-2.4, FR-08).
 * Giữ lịch sử điều khoản: tại 1 thời điểm chỉ có 1 bản còn hiệu lực (pending/confirmed).
 */
public class Workspace {

    /** Phiên bản điều khoản mặc định khi workspace vừa được tạo. */
    public static final String INITIAL_TERMS_VERSION = "v1";

    private final UUID id;
    private final UUID invitationId;
    private WorkspaceStatus status;
    private final List<Agreement> agreements;
    private Instant scoresFinalizedAt;
    private final AuditInfo audit;

    private Workspace(UUID id, UUID invitationId, WorkspaceStatus status, List<Agreement> agreements,
                      Instant scoresFinalizedAt, AuditInfo audit) {
        this.id = Objects.requireNonNull(id, "id");
        this.invitationId = Objects.requireNonNull(invitationId, "invitationId");
        this.status = Objects.requireNonNull(status, "status");
        this.agreements = new ArrayList<>(agreements);
        this.scoresFinalizedAt = scoresFinalizedAt;
        this.audit = audit;
    }

    public static Workspace openFor(UUID invitationId) {
        return new Workspace(UUID.randomUUID(), invitationId, WorkspaceStatus.ACTIVE,
                List.of(Agreement.pending(INITIAL_TERMS_VERSION)), null, null);
    }

    public static Workspace restore(UUID id, UUID invitationId, WorkspaceStatus status, List<Agreement> agreements,
                                    AuditInfo audit) {
        return restore(id, invitationId, status, agreements, null, audit);
    }

    public static Workspace restore(UUID id, UUID invitationId, WorkspaceStatus status, List<Agreement> agreements,
                                    Instant scoresFinalizedAt, AuditInfo audit) {
        return new Workspace(id, invitationId, status, agreements, scoresFinalizedAt, audit);
    }

    /**
     * Mô hình task_weighted: chốt tỷ lệ % và điểm các task (Business bấm "Chốt điểm" hoặc khi tạo lệnh chi).
     * Chạy lại không đổi thời điểm chốt. Workspace đã huỷ (campaign huỷ) vẫn chốt được để trả phần task KOC đã làm.
     */
    public void finalizeScores(Instant now) {
        if (scoresFinalizedAt == null) {
            scoresFinalizedAt = Objects.requireNonNull(now, "now");
        }
    }

    public boolean isScoresFinalized() {
        return scoresFinalizedAt != null;
    }

    /** Còn sửa được tỷ lệ % / điểm task: chưa chốt và workspace chưa huỷ (campaign đã kết thúc vẫn chấm được). */
    public void requireScoresOpen() {
        if (status == WorkspaceStatus.CANCELLED) {
            throw new DomainRuleViolationException("Workspace đã huỷ");
        }
        if (scoresFinalizedAt != null) {
            throw new DomainRuleViolationException("Điểm và tỷ lệ task đã được chốt, không sửa được nữa");
        }
    }

    /**
     * Còn chấm điểm / chỉnh % KPI được: chỉ cần chưa chốt. Workspace đã huỷ vẫn chấm được task DONE (cần để chốt
     * và trả phần KOC đã làm); các thao tác khác trên workspace huỷ dùng {@link #requireScoresOpen()} / requireActive.
     */
    public void requireScoringOpen() {
        if (scoresFinalizedAt != null) {
            throw new DomainRuleViolationException("Điểm và tỷ lệ task đã được chốt, không sửa được nữa");
        }
    }

    public Optional<Agreement> currentAgreement() {
        return agreements.stream().filter(Agreement::isCurrent).findFirst();
    }

    /** KOC chính thức tham gia campaign khi bản điều khoản hiện tại đã confirmed (BR-10.1). */
    public boolean isKocOnboarded() {
        return currentAgreement().map(a -> a.status() == AgreementStatus.CONFIRMED).orElse(false);
    }

    /** KOC đồng ý điều khoản hiện tại. */
    public void confirmAgreement(Instant now) {
        requireActive();
        Agreement current = currentAgreement()
                .orElseThrow(() -> new DomainRuleViolationException("Workspace has no pending agreement"));
        if (current.status() == AgreementStatus.CONFIRMED) {
            return;
        }
        if (current.status() != AgreementStatus.PENDING) {
            throw new DomainRuleViolationException("Agreement is already " + current.status().code());
        }
        replace(current, current.confirmed(now));
    }

    /** Business đổi điều khoản: bản cũ superseded, bản mới pending — KOC phải xác nhận lại (BR-10.2). */
    public void reviseTerms(String newTermsVersion) {
        requireActive();
        if (newTermsVersion == null || newTermsVersion.isBlank()) {
            throw new DomainRuleViolationException("termsVersion is required");
        }
        String version = newTermsVersion.trim();
        if (agreements.stream().anyMatch(a -> a.termsVersion().equals(version))) {
            throw new DomainRuleViolationException("termsVersion " + version + " already used in this workspace");
        }
        currentAgreement().ifPresent(current -> replace(current, current.superseded()));
        agreements.add(Agreement.pending(version));
    }

    /** Campaign kết thúc → đóng workspace (chỉ đọc). */
    public void close(boolean cancelled) {
        if (status == WorkspaceStatus.ACTIVE) {
            this.status = cancelled ? WorkspaceStatus.CANCELLED : WorkspaceStatus.CLOSED;
        }
    }

    public void requireActive() {
        if (status != WorkspaceStatus.ACTIVE) {
            throw new DomainRuleViolationException("Workspace is " + status.code());
        }
    }

    private void replace(Agreement oldOne, Agreement newOne) {
        agreements.set(agreements.indexOf(oldOne), newOne);
    }

    public UUID getId() {
        return id;
    }

    public UUID getInvitationId() {
        return invitationId;
    }

    public WorkspaceStatus getStatus() {
        return status;
    }

    public List<Agreement> getAgreements() {
        return List.copyOf(agreements);
    }

    public Instant getScoresFinalizedAt() {
        return scoresFinalizedAt;
    }

    public AuditInfo getAudit() {
        return audit;
    }
}
