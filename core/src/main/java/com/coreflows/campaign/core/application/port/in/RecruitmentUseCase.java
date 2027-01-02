package com.coreflows.campaign.core.application.port.in;

import com.coreflows.campaign.core.domain.model.Invitation;
import com.coreflows.campaign.core.domain.model.InvitationStatus;
import com.coreflows.campaign.core.domain.model.Workspace;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

/** CF2 — tuyển KOC: mời, KOC trả lời, hệ thống tự hết hạn lời mời. */
public interface RecruitmentUseCase {

    boolean campaignHasAvailableSlots(UUID campaignId);

    /**
     * Business mời KOC. KOC phải đủ điều kiện (hồ sơ + MXH đã xác minh — BR-0.1); việc kiểm tra đó thuộc
     * koc-service, campaign-service chỉ nhận koc_id.
     */
    Invitation invite(Actor actor, UUID campaignId, UUID kocId, long offeredFee, Instant responseDeadline);

    List<Invitation> listByCampaign(Actor actor, UUID campaignId);

    /** KOC xem lời mời của mình. */
    PageResult<Invitation> listMine(Actor actor, InvitationStatus status, PageQuery page);

    /** Business/Admin xem lời mời của 1 KOC. */
    List<Invitation> listByKocId(Actor actor, UUID kocId);

    /** KOC đồng ý: kiểm tra còn slot (BR-2.5) rồi tự tạo workspace + điều khoản pending (BR-2.4). */
    Workspace accept(Actor actor, UUID invitationId);

    Invitation decline(Actor actor, UUID invitationId);

    /** Business chủ campaign huỷ lời mời KOC chưa trả lời (PENDING → CANCELLED). */
    Invitation cancel(Actor actor, UUID invitationId);

    /** Job hệ thống — số lời mời vừa chuyển expired. */
    int expireOverdueInvitations();
}
