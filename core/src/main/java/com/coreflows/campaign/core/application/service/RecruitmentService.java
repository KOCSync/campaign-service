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
import java.util.UUID;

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
    /** Hạn mức một lệnh chi PayOS: KOC thực nhận (sau phí nền tảng) tối đa — = PAYOUT_MAX_AMOUNT của payment-service. */
    private long maxPayoutAmount = DEFAULT_MAX_PAYOUT_AMOUNT;

    public static final long DEFAULT_MAX_PAYOUT_AMOUNT = 50_000_000L;
    /** Phí nền tảng (%) payment-service giữ lại khi chi cho KOC. */
    public static final long PLATFORM_FEE_PERCENT = 10;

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

    /** Cấu hình {@code campaign.invitation.max-payout-amount}; > 0. */
    public void setMaxPayoutAmount(long maxPayoutAmount) {
        if (maxPayoutAmount < 1) {
            throw new IllegalArgumentException("campaign.invitation.max-payout-amount phải > 0");
        }
        this.maxPayoutAmount = maxPayoutAmount;
    }

    /** KOC thực nhận sau phí nền tảng, làm tròn xuống đồng — cùng công thức payment-service. */
    static long netAmount(long fee) {
        return Math.multiplyExact(fee, 100L - PLATFORM_FEE_PERCENT) / 100;
    }

    /** Thù lao lớn nhất mà KOC thực nhận (sau phí) vẫn không vượt hạn mức một lệnh chi. */
    public static long maxOfferedFee(long maxPayoutAmount) {
        return ((maxPayoutAmount + 1) * 100 - 1) / (100 - PLATFORM_FEE_PERCENT);
    }

    /**
     * Chặn từ gốc lời mời mà sau này không chi được: PayOS giới hạn số tiền mỗi lệnh chi theo tài khoản merchant
     * (lỗi "Vượt hạn mức tối đa/lần"), payment-service chi một lần cho mỗi lời mời.
     */
    private void requireWithinPayoutLimit(long offeredFee) {
        // So với thù lao tối đa (tương đương netAmount(fee) > max) — không tràn số với offeredFee rất lớn.
        if (offeredFee > maxOfferedFee(maxPayoutAmount)) {
            throw new DomainRuleViolationException("Thù lao tối đa một lời mời là " + maxOfferedFee(maxPayoutAmount)
                    + "đ (KOC thực nhận sau phí " + PLATFORM_FEE_PERCENT + "% không vượt hạn mức một lệnh chi "
                    + maxPayoutAmount + "đ)");
        }
    }

    @Override
    public Invitation invite(Actor actor, UUID campaignId, UUID kocId, long offeredFee, Instant responseDeadline) {
        // BR-0.1: chỉ mời KOC có hồ sơ đầy đủ + ít nhất 1 tài khoản MXH đã xác minh.
        // Gọi koc-service TRƯỚC transaction để không giữ khoá dòng campaign trong lúc chờ mạng.
        Access.requireBusiness(actor);
        requireWithinPayoutLimit(offeredFee);
        if (!kocEligibility.isEligible(kocId)) {
            throw new DomainRuleViolationException(
                    "KOC requires approved KYC, a complete profile and a verified social account");
        }
        return tx.inTransaction(() -> {
            Campaign campaign = campaigns.findByIdForUpdate(campaignId)
                    .orElseThrow(() -> new NotFoundException("Campaign", campaignId));
            Access.requireOwner(actor, campaign);
            if (!campaign.isRecruiting()) {
                throw new DomainRuleViolationException("Campaign is not recruiting (status " +
                        campaign.getStatus().code() + ")");
            }
            if (invitations.existsOpen(campaignId, kocId)) {
                throw new ConflictException("KOC already has an open invitation for this campaign");
            }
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
        return tx.inTransaction(() -> {
            Invitation invitation = load(invitationId);
            Access.requireKoc(actor, invitation);
            if (!kocEligibility.isEligible(invitation.getKocId())) {
                throw new DomainRuleViolationException(
                        "KOC requires approved KYC, a complete profile and a verified social account");
            }
            // Khoá campaign để 2 KOC accept cùng lúc không vượt required_koc_qty (BR-2.5)
            Campaign campaign = campaigns.findByIdForUpdate(invitation.getCampaignId())
                    .orElseThrow(() -> new NotFoundException("Campaign", invitation.getCampaignId()));
            if (!campaign.isRecruiting()) {
                throw new DomainRuleViolationException("Campaign is no longer recruiting");
            }
            long accepted = invitations.countByCampaignIdAndStatus(campaign.getId(), InvitationStatus.ACCEPTED);
            Integer slots = campaign.getDetails().requiredKocQty();
            if (slots != null && accepted >= slots) {
                throw new ConflictException("Campaign has no KOC slot left");
            }
            invitation.accept(clock.instant());
            invitations.save(invitation);
            return workspaces.save(Workspace.openFor(invitation.getId()));
        });
    }

    @Override
    public Invitation decline(Actor actor, UUID invitationId) {
        return tx.inTransaction(() -> {
            Invitation invitation = load(invitationId);
            Access.requireKoc(actor, invitation);
            invitation.decline(clock.instant());
            return invitations.save(invitation);
        });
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

    private Invitation load(UUID id) {
        return invitations.findById(id).orElseThrow(() -> new NotFoundException("Invitation", id));
    }
}
