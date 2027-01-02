package com.coreflows.campaign.core.application.service;

import com.coreflows.campaign.core.application.port.in.Actor;
import com.coreflows.campaign.core.application.port.in.PageQuery;
import com.coreflows.campaign.core.application.port.in.PageResult;
import com.coreflows.campaign.core.application.port.in.RecruitmentUseCase;
import com.coreflows.campaign.core.application.port.out.Repositories.CampaignRepositoryPort;
import com.coreflows.campaign.core.application.port.out.Repositories.InvitationRepositoryPort;
import com.coreflows.campaign.core.application.port.out.Repositories.WorkspaceRepositoryPort;
import com.coreflows.campaign.core.application.port.out.OnboardingPorts.KocEligibilityPort;
import com.coreflows.campaign.core.application.port.out.TransactionPort;
import com.coreflows.campaign.core.application.port.out.IdentityInternalPort;
import com.coreflows.campaign.core.application.port.out.NotificationPort;
import com.coreflows.campaign.core.domain.exception.ConflictException;
import com.coreflows.campaign.core.domain.exception.DomainRuleViolationException;
import com.coreflows.campaign.core.domain.exception.NotFoundException;
import com.coreflows.campaign.core.domain.exception.OperationNotPermittedException;
import com.coreflows.campaign.core.domain.model.Campaign;
import com.coreflows.campaign.core.domain.model.Invitation;
import com.coreflows.campaign.core.domain.model.InvitationStatus;
import com.coreflows.campaign.core.domain.model.UserRole;
import com.coreflows.campaign.core.domain.model.Workspace;

import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.logging.Logger;

public class RecruitmentService implements RecruitmentUseCase {

    @Override
    public boolean campaignHasAvailableSlots(UUID campaignId) {
        Campaign campaign = campaigns.findById(campaignId)
                .orElseThrow(() -> new NotFoundException("Campaign", campaignId));
        Integer slots = campaign.getDetails().requiredKocQty();
        return campaign.isRecruiting() && (slots == null ||
                invitations.countByCampaignIdAndStatus(campaignId, InvitationStatus.ACCEPTED) < slots);
    }

    private final KocEligibilityPort kocEligibility;

    private final CampaignRepositoryPort campaigns;
    private final InvitationRepositoryPort invitations;
    private final WorkspaceRepositoryPort workspaces;
    private final TransactionPort tx;
    private final Clock clock;
    /** Báo KOC khi Business huỷ lời mời; null (test) thì bỏ qua. */
    private NotificationPort notification;
    private IdentityInternalPort identity;
    private static final Logger log = Logger.getLogger(RecruitmentService.class.getName());

    public RecruitmentService(CampaignRepositoryPort campaigns, InvitationRepositoryPort invitations,
                              WorkspaceRepositoryPort workspaces, TransactionPort tx, Clock clock,
                              KocEligibilityPort kocEligibility) {
        this.kocEligibility = kocEligibility;
        this.campaigns = campaigns;
        this.invitations = invitations;
        this.workspaces = workspaces;
        this.tx = tx;
        this.clock = clock;
    }

    /** Gắn kênh thông báo cho KOC khi Business huỷ lời mời (wiring Spring). */
    public void setNotifications(NotificationPort notification, IdentityInternalPort identity) {
        this.notification = notification;
        this.identity = identity;
    }

    @Override
    public Invitation invite(Actor actor, UUID campaignId, UUID kocId, long offeredFee, Instant responseDeadline) {
        // BR-0.1: chỉ mời KOC có hồ sơ đầy đủ + ít nhất 1 tài khoản MXH đã xác minh.
        // Gọi koc-service TRƯỚC transaction để không giữ khoá dòng campaign trong lúc chờ mạng.
        Access.requireBusiness(actor);
        if (!kocEligibility.isEligible(kocId)) {
            throw new DomainRuleViolationException(
                    "KOC requires approved KYC, a complete profile and a verified social account");
        }
        return tx.inTransaction(() -> {
            Campaign campaign = campaigns.findByIdForUpdate(campaignId)
                    .orElseThrow(() -> new NotFoundException("Campaign", campaignId));
            Access.requireOwner(actor, campaign);
            if (!campaign.isRecruiting()) {
                throw new DomainRuleViolationException("Chỉ mời KOC khi chiến dịch đang tuyển KOC (trạng thái hiện tại "
                        + campaign.getStatus().code() + ")");
            }
            // Thù lao tối thiểu chốt lúc tạo campaign; campaign cũ (null) không kiểm.
            campaign.requireOfferedFeeAtLeastMin(offeredFee);
            if (invitations.existsOpen(campaignId, kocId)) {
                throw new ConflictException("KOC already has an open invitation for this campaign");
            }
            requireBudgetCoversNewInvitation(campaign, offeredFee);
            return invitations.save(Invitation.send(campaignId, kocId, offeredFee, responseDeadline, clock.instant()));
        });
    }

    @Override
    public List<Invitation> listByCampaign(Actor actor, UUID campaignId) {
        Campaign campaign = campaigns.findById(campaignId)
                .orElseThrow(() -> new NotFoundException("Campaign", campaignId));
        if (!actor.isStaff()) {
            Access.requireOwner(actor, campaign);
        }
        return invitations.findByCampaignId(campaignId);
    }

    @Override
    public PageResult<Invitation> listMine(Actor actor, InvitationStatus status, PageQuery page) {
        if (actor.role() != UserRole.KOC || actor.kocProfileId() == null) {
            throw new OperationNotPermittedException("Only a KOC account linked to a KOC profile has invitations");
        }
        return invitations.findByKocId(actor.kocProfileId(), status, page);
    }

    @Override
    public List<Invitation> listByKocId(Actor actor, UUID kocId) {
        if (!actor.isStaff() && actor.role() != UserRole.BUSINESS) {
            throw new OperationNotPermittedException("Only staff or business can view invitations of a KOC");
        }
        return invitations.findByKocId(kocId, null, new PageQuery(0, 100)).items();
    }

    @Override
    public Workspace accept(Actor actor, UUID invitationId) {
        // campaign / KOC của lời mời không đổi: kiểm quyền + gọi koc-service trước khi khoá campaign.
        Invitation first = load(invitationId);
        Access.requireKoc(actor, first);
        if (!kocEligibility.isEligible(first.getKocId())) {
            throw new DomainRuleViolationException(
                    "KOC requires approved KYC, a complete profile and a verified social account");
        }
        UUID campaignId = first.getCampaignId();
        return tx.inTransaction(() -> {
            // Khoá campaign để 2 KOC accept cùng lúc không vượt required_koc_qty (BR-2.5). Đọc lời mời SAU khoá: Business
            // huỷ lời mời / start campaign cũng khoá campaign, nên không accept đè lời mời vừa bị huỷ.
            Campaign campaign = campaigns.findByIdForUpdate(campaignId)
                    .orElseThrow(() -> new NotFoundException("Campaign", campaignId));
            Invitation invitation = load(invitationId);
            if (!campaign.isRecruiting()) {
                throw new DomainRuleViolationException(
                        "Chiến dịch không còn tuyển KOC (trạng thái " + campaign.getStatus().code() + ")");
            }
            long accepted = invitations.countByCampaignIdAndStatus(campaign.getId(), InvitationStatus.ACCEPTED);
            Integer slots = campaign.getDetails().requiredKocQty();
            if (slots != null && accepted >= slots) {
                throw new ConflictException("Campaign has no KOC slot left");
            }
            requireBudgetCoversAccept(campaign, invitation);
            invitation.accept(clock.instant());
            invitations.save(invitation);
            return workspaces.save(Workspace.openFor(invitation.getId()));
        });
    }

    @Override
    public Invitation decline(Actor actor, UUID invitationId) {
        Invitation first = load(invitationId);
        Access.requireKoc(actor, first);
        UUID campaignId = first.getCampaignId();
        return tx.inTransaction(() -> {
            // Khoá campaign như accept / huỷ / start để không ghi đè trạng thái lời mời lẫn nhau.
            campaigns.findByIdForUpdate(campaignId).orElseThrow(() -> new NotFoundException("Campaign", campaignId));
            Invitation invitation = load(invitationId);
            invitation.decline(clock.instant());
            return invitations.save(invitation);
        });
    }

    /** Business chủ campaign huỷ lời mời KOC chưa trả lời (chỉ PENDING). */
    @Override
    public Invitation cancel(Actor actor, UUID invitationId) {
        Access.requireBusiness(actor);
        Campaign[] owner = new Campaign[1];
        UUID campaignId = load(invitationId).getCampaignId(); // campaign của lời mời không đổi
        Invitation cancelled = tx.inTransaction(() -> {
            // Khoá campaign TRƯỚC rồi mới đọc lời mời (KOC accept / start campaign cũng khoá campaign) để không huỷ đè
            // lời mời vừa được nhận.
            Campaign campaign = campaigns.findByIdForUpdate(campaignId)
                    .orElseThrow(() -> new NotFoundException("Campaign", campaignId));
            Access.requireOwner(actor, campaign);
            Invitation fresh = load(invitationId);
            fresh.revoke(clock.instant());
            owner[0] = campaign;
            return invitations.save(fresh);
        });
        notifyRevoked(owner[0], cancelled, "Doanh nghiệp đã huỷ lời mời");
        return cancelled;
    }

    /** Sau commit: báo KOC lời mời bị huỷ (lỗi gửi chỉ ghi log). */
    private void notifyRevoked(Campaign campaign, Invitation inv, String reason) {
        notifyInvitationCancelled(notification, identity, campaign, inv, reason);
    }

    /** Dùng chung cho huỷ bởi Business và huỷ tự động khi campaign bắt đầu. */
    static void notifyInvitationCancelled(NotificationPort notification, IdentityInternalPort identity,
                                          Campaign campaign, Invitation inv, String reason) {
        if (notification == null || identity == null) {
            return;
        }
        try {
            var koc = identity.userIdAndEmailByKocProfile(inv.getKocId());
            if (koc == null || koc.userId() == null) {
                return;
            }
            notification.notify(koc.userId(), "Lời mời đã bị huỷ",
                    "Lời mời tham gia chiến dịch \"" + campaign.getDetails().name() + "\" đã bị huỷ. Lý do: "
                            + reason + ".",
                    "SYSTEM", koc.email(), Map.of("campaignId", campaign.getId().toString(),
                            "invitationId", inv.getId().toString()));
        } catch (Exception e) {
            log.warning("Unable to notify KOC about cancelled invitation " + inv.getId() + ": "
                    + e.getClass().getSimpleName());
        }
    }

    @Override
    public int expireOverdueInvitations() {
        return tx.inTransaction(() -> {
            Instant now = clock.instant();
            int expired = 0;
            for (Invitation invitation : invitations.findPendingWithDeadlineBefore(now)) {
                if (invitation.expireIfOverdue(now)) {
                    invitations.save(invitation);
                    expired++;
                }
            }
            return expired;
        });
    }

    /**
     * Tổng thù lao lời mời đã nhận (ACCEPTED) + đang chờ (PENDING) + lời mời mới ≤ ngân sách: mọi lời mời còn mở đều có
     * đủ tiền nếu KOC nhận. Gọi trong transaction đã khoá campaign. Ngân sách chưa nhập (không xảy ra khi đang tuyển) →
     * không kiểm.
     */
    private void requireBudgetCoversNewInvitation(Campaign campaign, long offeredFee) {
        java.math.BigDecimal budget = campaign.getDetails().budget();
        if (budget == null) {
            return;
        }
        long open = invitations.findByCampaignId(campaign.getId()).stream()
                .filter(i -> i.getStatus() == InvitationStatus.ACCEPTED || i.getStatus() == InvitationStatus.PENDING)
                .mapToLong(Invitation::getOfferedFee).sum();
        if (java.math.BigDecimal.valueOf(open).add(java.math.BigDecimal.valueOf(offeredFee)).compareTo(budget) > 0) {
            throw new DomainRuleViolationException("Vượt ngân sách chiến dịch: tổng thù lao lời mời đã nhận và đang chờ "
                    + open + "đ + lời mời này " + offeredFee + "đ > ngân sách " + budget.toPlainString() + "đ");
        }
    }

    /**
     * Lưới an toàn khi KOC nhận lời: tổng thù lao đã nhận + lời mời này ≤ ngân sách (lời mời tạo trước rule tổng có
     * thể vượt). Gọi trong transaction đã khoá campaign.
     */
    private void requireBudgetCoversAccept(Campaign campaign, Invitation invitation) {
        java.math.BigDecimal budget = campaign.getDetails().budget();
        if (budget == null || invitation.getStatus() != InvitationStatus.PENDING) {
            return; // sai trạng thái thì để accept() báo lỗi gốc
        }
        long accepted = invitations.findByCampaignId(campaign.getId()).stream()
                .filter(i -> i.getStatus() == InvitationStatus.ACCEPTED)
                .mapToLong(Invitation::getOfferedFee).sum();
        if (java.math.BigDecimal.valueOf(accepted + invitation.getOfferedFee()).compareTo(budget) > 0) {
            throw new DomainRuleViolationException("Ngân sách chiến dịch không còn đủ cho lời mời này — vui lòng liên hệ"
                    + " doanh nghiệp");
        }
    }

    private Invitation load(UUID id) {
        return invitations.findById(id).orElseThrow(() -> new NotFoundException("Invitation", id));
    }
}
