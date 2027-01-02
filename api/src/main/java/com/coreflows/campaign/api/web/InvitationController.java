package com.coreflows.campaign.api.web;

import com.coreflows.campaign.api.security.JwtClaims;
import com.coreflows.campaign.api.web.dto.Dtos.InvitationResponse;
import com.coreflows.campaign.api.web.dto.Dtos.InviteRequest;
import com.coreflows.campaign.api.web.dto.Dtos.PageResponse;
import com.coreflows.campaign.api.web.dto.Dtos.WorkspaceResponse;
import com.coreflows.campaign.core.application.port.in.CollaborationUseCase;
import com.coreflows.campaign.core.application.port.in.PageQuery;
import com.coreflows.campaign.core.application.port.in.PageResult;
import com.coreflows.campaign.core.application.port.in.RecruitmentUseCase;
import com.coreflows.campaign.core.domain.model.Invitation;
import com.coreflows.campaign.core.domain.model.InvitationStatus;
import com.coreflows.campaign.core.domain.model.Workspace;
import jakarta.validation.Valid;

import java.util.List;
import org.springframework.http.HttpStatus;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.stream.Collectors;

/** CF2 — tuyển KOC. */
@RestController
@RequestMapping("/api/v1")
public class InvitationController {

    private final RecruitmentUseCase recruitment;
    private final CollaborationUseCase collaboration;

    public InvitationController(RecruitmentUseCase recruitment, CollaborationUseCase collaboration) {
        this.recruitment = recruitment;
        this.collaboration = collaboration;
    }

    @PostMapping("/campaigns/{campaignId}/invitations")
    @PreAuthorize("hasRole('BUSINESS')")
    @ResponseStatus(HttpStatus.CREATED)
    public InvitationResponse invite(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID campaignId,
                                     @Valid @RequestBody InviteRequest request) {
        Invitation invitation = recruitment.invite(JwtClaims.toActor(jwt), campaignId, request.kocId(),
                request.offeredFee(), request.responseDeadline());
        return InvitationResponse.from(invitation, null, recruitment.campaignHasAvailableSlots(campaignId));
    }

    /** Business/Admin/Moderator xem danh sách lời mời của 1 KOC. */
    @GetMapping("/invitations")
    @PreAuthorize("hasAnyRole('BUSINESS', 'ADMIN', 'MODERATOR')")
    public List<InvitationResponse> listByKocId(@AuthenticationPrincipal Jwt jwt,
                                                 @RequestParam UUID kocId) {
        var available = new java.util.HashMap<UUID, Boolean>();
        return recruitment.listByKocId(JwtClaims.toActor(jwt), kocId).stream()
                .map(i -> InvitationResponse.from(i, null,
                        available.computeIfAbsent(i.getCampaignId(), recruitment::campaignHasAvailableSlots))).toList();
    }

    @GetMapping("/campaigns/{campaignId}/invitations")
    @PreAuthorize("hasAnyRole('BUSINESS', 'ADMIN', 'MODERATOR')")
    public List<InvitationResponse> listByCampaign(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID campaignId) {
        var actor = JwtClaims.toActor(jwt);
        List<Invitation> invs = recruitment.listByCampaign(actor, campaignId);
        Map<UUID, Workspace> wsMap = collaboration.findWorkspacesByInvitationIds(
                invs.stream().map(Invitation::getId).toList());
        boolean available = recruitment.campaignHasAvailableSlots(campaignId);
        return invs.stream()
                .map(i -> InvitationResponse.from(i, wsMap.get(i.getId()), available))
                .toList();
    }

/** KOC xem lời mời của chính mình. */
    @GetMapping("/invitations/me")
    @PreAuthorize("hasRole('KOC')")
    public PageResponse<InvitationResponse> mine(@AuthenticationPrincipal Jwt jwt,
                                                  @RequestParam(required = false) InvitationStatus status,
                                                  @RequestParam(defaultValue = "0") int page,
                                                  @RequestParam(defaultValue = "20") int size) {
        var actor = JwtClaims.toActor(jwt);
        PageResult<Invitation> pageResult = recruitment.listMine(actor, status, new PageQuery(page, size));
        Map<UUID, Workspace> wsMap = collaboration.findWorkspacesByInvitationIds(
                pageResult.items().stream().map(Invitation::getId).toList());
        var available = new java.util.HashMap<UUID, Boolean>();
        return PageResponse.from(pageResult.map(i -> InvitationResponse.from(i, wsMap.get(i.getId()),
                available.computeIfAbsent(i.getCampaignId(), recruitment::campaignHasAvailableSlots))));
    }

    /** KOC đồng ý → trả về workspace vừa tạo (điều khoản đang chờ KOC xác nhận). */
    @PostMapping("/invitations/{id}/accept")
    @PreAuthorize("hasRole('KOC')")
    public WorkspaceResponse accept(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID id) {
        Workspace workspace = recruitment.accept(JwtClaims.toActor(jwt), id);
        return WorkspaceResponse.from(collaboration.get(JwtClaims.toActor(jwt), workspace.getId()));
    }

    /** Business chủ campaign huỷ lời mời KOC chưa trả lời (chỉ PENDING). */
    @PostMapping("/invitations/{id}/cancel")
    @PreAuthorize("hasRole('BUSINESS')")
    public InvitationResponse cancel(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID id) {
        Invitation invitation = recruitment.cancel(JwtClaims.toActor(jwt), id);
        return InvitationResponse.from(invitation, null,
                recruitment.campaignHasAvailableSlots(invitation.getCampaignId()));
    }

    @PostMapping("/invitations/{id}/decline")
    @PreAuthorize("hasRole('KOC')")
    public InvitationResponse decline(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID id) {
        return InvitationResponse.from(recruitment.decline(JwtClaims.toActor(jwt), id));
    }
}
