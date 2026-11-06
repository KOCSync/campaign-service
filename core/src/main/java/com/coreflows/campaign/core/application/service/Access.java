package com.coreflows.campaign.core.application.service;

import com.coreflows.campaign.core.application.port.in.Actor;
import com.coreflows.campaign.core.domain.exception.OperationNotPermittedException;
import com.coreflows.campaign.core.domain.model.Campaign;
import com.coreflows.campaign.core.domain.model.Invitation;
import com.coreflows.campaign.core.domain.model.UserRole;

/** Rule phân quyền dùng chung: cô lập tenant (BR-8.3) + KOC chỉ đụng lời mời của chính mình. */
final class Access {

    private Access() {
    }

    static void requireBusiness(Actor actor) {
        if (actor.role() != UserRole.BUSINESS || actor.businessProfileId() == null) {
            throw new OperationNotPermittedException("Only a business account linked to a business profile can do this");
        }
    }

    static void requireOwner(Actor actor, Campaign campaign) {
        if (!actor.isBusinessOf(campaign.getBusinessId())) {
            throw new OperationNotPermittedException("Only the business owning this campaign can do this");
        }
    }

    static void requireKoc(Actor actor, Invitation invitation) {
        if (!actor.isKoc(invitation.getKocId())) {
            throw new OperationNotPermittedException("This invitation belongs to another KOC");
        }
    }

    /** Chủ campaign, KOC của lời mời, hoặc Admin/Moderator (xem để xử lý tranh chấp). */
    static void requireParticipantOrStaff(Actor actor, Campaign campaign, Invitation invitation) {
        if (!actor.isStaff() && !isParticipant(actor, campaign, invitation)) {
            throw new OperationNotPermittedException("Not a participant of this workspace");
        }
    }

    static void requireParticipant(Actor actor, Campaign campaign, Invitation invitation) {
        if (!isParticipant(actor, campaign, invitation)) {
            throw new OperationNotPermittedException("Not a participant of this workspace");
        }
    }

    private static boolean isParticipant(Actor actor, Campaign campaign, Invitation invitation) {
        return actor.isBusinessOf(campaign.getBusinessId()) || actor.isKoc(invitation.getKocId());
    }
}
