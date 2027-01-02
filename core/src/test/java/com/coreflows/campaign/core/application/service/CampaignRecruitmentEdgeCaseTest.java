package com.coreflows.campaign.core.application.service;

import com.coreflows.campaign.core.application.port.in.Actor;
import com.coreflows.campaign.core.application.port.out.Repositories.CampaignRepositoryPort;
import com.coreflows.campaign.core.application.port.out.Repositories.InvitationRepositoryPort;
import com.coreflows.campaign.core.application.port.out.Repositories.WorkspaceRepositoryPort;
import com.coreflows.campaign.core.application.port.out.TransactionPort;
import com.coreflows.campaign.core.domain.exception.ConflictException;
import com.coreflows.campaign.core.domain.exception.DomainRuleViolationException;
import com.coreflows.campaign.core.domain.exception.OperationNotPermittedException;
import com.coreflows.campaign.core.domain.model.*;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

import java.lang.reflect.Proxy;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Supplier;

import static org.assertj.core.api.Assertions.*;

/** Biên vòng đời campaign (CampaignService) và lời mời (RecruitmentService): quyền, trạng thái, hạn trả lời. */
class CampaignRecruitmentEdgeCaseTest {

    private final Instant now = Instant.parse("2026-12-08T00:00:00Z");
    private final UUID businessId = UUID.randomUUID();
    private final UUID kocId = UUID.randomUUID();
    private final Actor business = new Actor(UUID.randomUUID(), UserRole.BUSINESS, businessId, null);
    private final Actor otherBusiness = new Actor(UUID.randomUUID(), UserRole.BUSINESS, UUID.randomUUID(), null);
    private final Actor koc = new Actor(UUID.randomUUID(), UserRole.KOC, null, kocId);
    private final Actor otherKoc = new Actor(UUID.randomUUID(), UserRole.KOC, null, UUID.randomUUID());
    private final Actor admin = new Actor(UUID.randomUUID(), UserRole.ADMIN, null, null);

    private Campaign campaign;
    private final List<Invitation> invitations = new ArrayList<>();
    private final List<Workspace> workspaces = new ArrayList<>();
    private boolean confirmedAgreement;
    private boolean openInvitationExists;

    // ---------------------------------------------------------------- CampaignService

    @Test
    void completeClosesEveryWorkspaceReadOnly() {
        campaign = campaign(CampaignStatus.ACTIVE, 2);
        Workspace a = Workspace.openFor(UUID.randomUUID());
        Workspace b = Workspace.openFor(UUID.randomUUID());
        workspaces.addAll(List.of(a, b));
        assertThat(campaignService().complete(business, campaign.getId()).getStatus()).isEqualTo(CampaignStatus.COMPLETED);
        assertThat(workspaces).extracting(Workspace::getStatus).containsOnly(WorkspaceStatus.CLOSED);
    }

    @ParameterizedTest
    @EnumSource(value = CampaignStatus.class, names = "ACTIVE", mode = EnumSource.Mode.EXCLUDE)
    void completeFromNonActiveLeavesWorkspacesOpen(CampaignStatus from) {
        campaign = campaign(from, 2);
        Workspace ws = Workspace.openFor(UUID.randomUUID());
        workspaces.add(ws);
        assertThatThrownBy(() -> campaignService().complete(business, campaign.getId()))
                .isInstanceOf(DomainRuleViolationException.class);
        assertThat(ws.getStatus()).isEqualTo(WorkspaceStatus.ACTIVE);
    }

    @Test
    void onlyOwnerCanCompleteCancelOrActivate() {
        campaign = campaign(CampaignStatus.ACTIVE, 2);
        var service = campaignService();
        for (Actor actor : List.of(otherBusiness, koc, admin)) {
            assertThatThrownBy(() -> service.complete(actor, campaign.getId()))
                    .isInstanceOf(OperationNotPermittedException.class);
            assertThatThrownBy(() -> service.cancel(actor, campaign.getId()))
                    .isInstanceOf(OperationNotPermittedException.class);
            assertThatThrownBy(() -> service.activate(actor, campaign.getId()))
                    .isInstanceOf(OperationNotPermittedException.class);
        }
        assertThat(campaign.getStatus()).isEqualTo(CampaignStatus.ACTIVE);
    }

    @Test
    void cancelCancelsInvitationsAndWorkspaces() {
        campaign = campaign(CampaignStatus.READY_TO_RECRUIT, 2);
        Invitation accepted = invitation(InvitationStatus.ACCEPTED);
        Invitation pending = invitation(InvitationStatus.PENDING);
        Invitation declined = invitation(InvitationStatus.DECLINED);
        Workspace ws = Workspace.openFor(accepted.getId());
        workspaces.add(ws);
        assertThat(campaignService().cancel(business, campaign.getId()).getStatus()).isEqualTo(CampaignStatus.CANCELLED);
        assertThat(accepted.getStatus()).isEqualTo(InvitationStatus.CANCELLED);
        assertThat(pending.getStatus()).isEqualTo(InvitationStatus.CANCELLED);
        assertThat(declined.getStatus()).isEqualTo(InvitationStatus.DECLINED);
        assertThat(ws.getStatus()).isEqualTo(WorkspaceStatus.CANCELLED);
    }

    @Test
    void cancelRejectedOnceKocQuotaIsReached() {
        campaign = campaign(CampaignStatus.READY_TO_RECRUIT, 1);
        Invitation accepted = invitation(InvitationStatus.ACCEPTED);
        assertThatThrownBy(() -> campaignService().cancel(business, campaign.getId()))
                .hasMessageContaining("required KOC quota");
        assertThat(campaign.getStatus()).isEqualTo(CampaignStatus.READY_TO_RECRUIT);
        assertThat(accepted.getStatus()).isEqualTo(InvitationStatus.ACCEPTED);
    }

    @Test
    void cancelDraftWithoutRequiredKocQty() {
        campaign = campaign(CampaignStatus.DRAFT, null);
        assertThat(campaignService().cancel(business, campaign.getId()).getStatus()).isEqualTo(CampaignStatus.CANCELLED);
    }

    @Test
    void activateNeedsConfirmedAgreement() {
        campaign = campaign(CampaignStatus.READY_TO_RECRUIT, 2);
        var service = campaignService();
        assertThatThrownBy(() -> service.activate(business, campaign.getId()))
                .hasMessageContaining("confirmed agreement");
        assertThat(campaign.getStatus()).isEqualTo(CampaignStatus.READY_TO_RECRUIT);
        confirmedAgreement = true;
        assertThat(service.activate(business, campaign.getId()).getStatus()).isEqualTo(CampaignStatus.ACTIVE);
    }

    // ---------------------------------------------------------------- RecruitmentService.accept / decline

    @Test
    void onlyInvitedKocCanAcceptOrDecline() {
        campaign = campaign(CampaignStatus.READY_TO_RECRUIT, 2);
        Invitation inv = invitation(InvitationStatus.PENDING);
        var service = recruitmentService(now);
        for (Actor actor : List.of(otherKoc, business, admin)) {
            assertThatThrownBy(() -> service.accept(actor, inv.getId())).isInstanceOf(OperationNotPermittedException.class);
            assertThatThrownBy(() -> service.decline(actor, inv.getId())).isInstanceOf(OperationNotPermittedException.class);
        }
        assertThat(inv.getStatus()).isEqualTo(InvitationStatus.PENDING);
        assertThat(workspaces).isEmpty();
    }

    @Test
    void acceptOpensOneActiveWorkspaceAndSecondAcceptFails() {
        campaign = campaign(CampaignStatus.READY_TO_RECRUIT, 2);
        Invitation inv = invitation(InvitationStatus.PENDING);
        var service = recruitmentService(now);
        Workspace ws = service.accept(koc, inv.getId());
        assertThat(ws.getStatus()).isEqualTo(WorkspaceStatus.ACTIVE);
        assertThat(ws.getInvitationId()).isEqualTo(inv.getId());
        assertThat(ws.isKocOnboarded()).isFalse(); // còn phải xác nhận điều khoản
        assertThatThrownBy(() -> service.accept(koc, inv.getId())).hasMessageContaining("already accepted");
        assertThatThrownBy(() -> service.decline(koc, inv.getId())).hasMessageContaining("already accepted");
        assertThat(workspaces).hasSize(1);
    }

    @Test
    void declinedInvitationCannotBeAcceptedLater() {
        campaign = campaign(CampaignStatus.READY_TO_RECRUIT, 2);
        Invitation inv = invitation(InvitationStatus.PENDING);
        var service = recruitmentService(now);
        assertThat(service.decline(koc, inv.getId()).getStatus()).isEqualTo(InvitationStatus.DECLINED);
        assertThatThrownBy(() -> service.accept(koc, inv.getId())).hasMessageContaining("already declined");
        assertThat(workspaces).isEmpty();
    }

    @Test
    void acceptOrDeclineAtExactlyResponseDeadlineIsRejected() {
        campaign = campaign(CampaignStatus.READY_TO_RECRUIT, 2);
        Invitation inv = invitation(InvitationStatus.PENDING);
        var service = recruitmentService(inv.getResponseDeadline());
        assertThatThrownBy(() -> service.accept(koc, inv.getId())).hasMessageContaining("deadline");
        assertThatThrownBy(() -> service.decline(koc, inv.getId())).hasMessageContaining("deadline");
        assertThat(inv.getStatus()).isEqualTo(InvitationStatus.PENDING);
        assertThat(workspaces).isEmpty();
    }

    @ParameterizedTest
    @EnumSource(value = CampaignStatus.class, names = {"DRAFT", "COMPLETED", "CANCELLED"})
    void acceptRejectedWhenCampaignNotRecruiting(CampaignStatus status) {
        campaign = campaign(status, 2);
        Invitation inv = invitation(InvitationStatus.PENDING);
        assertThatThrownBy(() -> recruitmentService(now).accept(koc, inv.getId()))
                .hasMessageContaining("không còn tuyển KOC");
        assertThat(inv.getStatus()).isEqualTo(InvitationStatus.PENDING);
        assertThat(workspaces).isEmpty();
    }

    @Test
    void acceptRejectedOnceCampaignActiveEvenWithSlotLeft() {
        campaign = campaign(CampaignStatus.ACTIVE, 2);
        invitation(InvitationStatus.ACCEPTED);
        Invitation inv = invitation(InvitationStatus.PENDING);
        assertThatThrownBy(() -> recruitmentService(now).accept(koc, inv.getId()))
                .isInstanceOf(DomainRuleViolationException.class)
                .hasMessageContaining("không còn tuyển KOC (trạng thái active)");
        assertThat(inv.getStatus()).isEqualTo(InvitationStatus.PENDING);
        assertThat(workspaces).isEmpty();
    }

    @Test
    void inviteRejectedOnceCampaignActive() {
        campaign = campaign(CampaignStatus.ACTIVE, 2);
        assertThatThrownBy(() -> recruitmentService(now).invite(business, campaign.getId(), kocId, 100_000,
                now.plusSeconds(60)))
                .isInstanceOf(DomainRuleViolationException.class)
                .hasMessageContaining("đang tuyển KOC (trạng thái hiện tại active)");
        assertThat(invitations).isEmpty();
    }

    // ---------------------------------------------------------------- start campaign huỷ lời mời PENDING

    @Test
    void activateCancelsPendingInvitationsButKeepsAccepted() {
        campaign = campaign(CampaignStatus.READY_TO_RECRUIT, 3);
        confirmedAgreement = true;
        Invitation accepted = invitation(InvitationStatus.ACCEPTED);
        Invitation pending = invitation(InvitationStatus.PENDING);
        Invitation declined = invitation(InvitationStatus.DECLINED);
        Invitation expired = invitation(InvitationStatus.EXPIRED);
        Workspace ws = Workspace.openFor(accepted.getId());
        workspaces.add(ws);
        List<String> sent = new ArrayList<>();
        var service = campaignService();
        service.setNotifications(notificationSink(sent), identityStub());
        assertThat(service.activate(business, campaign.getId()).getStatus()).isEqualTo(CampaignStatus.ACTIVE);
        assertThat(pending.getStatus()).isEqualTo(InvitationStatus.CANCELLED);
        assertThat(pending.getRespondedAt()).isEqualTo(now);
        assertThat(accepted.getStatus()).isEqualTo(InvitationStatus.ACCEPTED);
        assertThat(declined.getStatus()).isEqualTo(InvitationStatus.DECLINED);
        assertThat(expired.getStatus()).isEqualTo(InvitationStatus.EXPIRED);
        assertThat(ws.getStatus()).isEqualTo(WorkspaceStatus.ACTIVE);
        assertThat(sent).singleElement().asString().contains("Lời mời đã bị huỷ")
                .contains("Chiến dịch đã bắt đầu").contains(pending.getId().toString());
    }

    @Test
    void activateFailingKeepsPendingInvitations() {
        campaign = campaign(CampaignStatus.READY_TO_RECRUIT, 2);
        Invitation pending = invitation(InvitationStatus.PENDING);
        assertThatThrownBy(() -> campaignService().activate(business, campaign.getId()))
                .hasMessageContaining("confirmed agreement");
        assertThat(pending.getStatus()).isEqualTo(InvitationStatus.PENDING);
    }

    // ---------------------------------------------------------------- Business huỷ lời mời

    @Test
    void ownerCancelsPendingInvitationAndKocIsNotified() {
        campaign = campaign(CampaignStatus.READY_TO_RECRUIT, 2);
        Invitation pending = invitation(InvitationStatus.PENDING);
        List<String> sent = new ArrayList<>();
        var service = recruitmentService(now);
        service.setNotifications(notificationSink(sent), identityStub());
        assertThat(service.cancel(business, pending.getId()).getStatus()).isEqualTo(InvitationStatus.CANCELLED);
        assertThat(pending.getRespondedAt()).isEqualTo(now);
        assertThat(sent).singleElement().asString().contains("Doanh nghiệp đã huỷ lời mời");
        // huỷ lại lần 2 → lỗi, KOC không accept được lời mời đã huỷ
        assertThatThrownBy(() -> service.cancel(business, pending.getId()))
                .isInstanceOf(DomainRuleViolationException.class);
        assertThatThrownBy(() -> service.accept(koc, pending.getId())).hasMessageContaining("already cancelled");
    }

    @ParameterizedTest
    @EnumSource(value = InvitationStatus.class, names = "PENDING", mode = EnumSource.Mode.EXCLUDE)
    void cancelOnlyPendingInvitation(InvitationStatus status) {
        campaign = campaign(CampaignStatus.READY_TO_RECRUIT, 2);
        Invitation inv = invitation(status);
        assertThatThrownBy(() -> recruitmentService(now).cancel(business, inv.getId()))
                .isInstanceOf(DomainRuleViolationException.class)
                .hasMessageContaining("đang chờ KOC trả lời");
        assertThat(inv.getStatus()).isEqualTo(status);
    }

    @Test
    void onlyOwnerBusinessCancelsInvitation() {
        campaign = campaign(CampaignStatus.READY_TO_RECRUIT, 2);
        Invitation pending = invitation(InvitationStatus.PENDING);
        var service = recruitmentService(now);
        for (Actor actor : List.of(otherBusiness, koc, admin)) {
            assertThatThrownBy(() -> service.cancel(actor, pending.getId()))
                    .isInstanceOf(OperationNotPermittedException.class);
        }
        assertThat(pending.getStatus()).isEqualTo(InvitationStatus.PENDING);
    }

    // ---------------------------------------------------------------- thù lao / ngân sách tối thiểu

    @Test
    void inviteMinFeeBoundary() {
        campaign = campaign(CampaignStatus.READY_TO_RECRUIT, 2); // minFeePerKoc = 100.000 chốt lúc tạo
        var service = recruitmentService(now);
        assertThatThrownBy(() -> service.invite(business, campaign.getId(), kocId, 99_999, now.plusSeconds(60)))
                .isInstanceOf(DomainRuleViolationException.class)
                .hasMessage("Thù lao tối thiểu một lời mời là 100000đ");
        assertThat(invitations).isEmpty();
        assertThat(service.invite(business, campaign.getId(), kocId, 100_000, now.plusSeconds(60)).getOfferedFee())
                .isEqualTo(100_000);
    }

    @Test
    void legacyCampaignWithoutMinFeeIsNotChecked() {
        minFee = null; // campaign tạo trước rule
        campaign = campaign(CampaignStatus.READY_TO_RECRUIT, 2);
        assertThat(recruitmentService(now).invite(business, campaign.getId(), kocId, 1, now.plusSeconds(60)))
                .isNotNull();
        budget = new BigDecimal("1");
        campaign = campaign(CampaignStatus.DRAFT, 2);
        assertThat(campaignService().updateDetails(business, campaign.getId(), details(new BigDecimal("1"), 50))
                .getDetails().requiredKocQty()).isEqualTo(50);
    }

    @Test
    void createStoresConfiguredMinFeeAndChecksBudget() {
        var service = campaignService();
        assertThatThrownBy(() -> service.create(business, details(new BigDecimal("999999"), 10)))
                .isInstanceOf(DomainRuleViolationException.class)
                .hasMessage("Ngân sách tối thiểu 1000000đ cho 10 KOC (100000đ/KOC)");
        Campaign created = service.create(business, details(new BigDecimal("1000000"), 10));
        assertThat(created.getMinFeePerKoc()).isEqualTo(100_000L);
        // budget hoặc số KOC chưa nhập (nháp) → chưa kiểm
        assertThat(service.create(business, details(null, 10))).isNotNull();
        assertThat(service.create(business, details(new BigDecimal("1"), null))).isNotNull();

        service.setMinFeePerKoc(200_000);
        assertThat(service.create(business, details(new BigDecimal("2000000"), 10)).getMinFeePerKoc())
                .isEqualTo(200_000L);
        assertThatThrownBy(() -> service.create(business, details(new BigDecimal("1999999"), 10)))
                .hasMessageContaining("Ngân sách tối thiểu 2000000đ");
        assertThatThrownBy(() -> service.setMinFeePerKoc(0)).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void updateDetailsRejectsBudgetBelowMinimum() {
        campaign = campaign(CampaignStatus.DRAFT, 2);
        var service = campaignService();
        assertThatThrownBy(() -> service.updateDetails(business, campaign.getId(), details(new BigDecimal("199999"), 2)))
                .hasMessageContaining("Ngân sách tối thiểu 200000đ cho 2 KOC");
        assertThat(campaign.getDetails().budget()).isEqualByComparingTo("100000000");
        assertThat(service.updateDetails(business, campaign.getId(), details(new BigDecimal("200000"), 2))
                .getDetails().budget()).isEqualByComparingTo("200000");
    }

    @Test
    void budgetMaxBoundaryOnCreateUpdateAndChange() {
        var service = campaignService();
        assertThat(service.create(business, details(new BigDecimal("1000000000"), 2))).isNotNull();
        assertThatThrownBy(() -> service.create(business, details(new BigDecimal("1000000001"), 2)))
                .isInstanceOf(DomainRuleViolationException.class)
                .hasMessage("Ngân sách tối đa một chiến dịch là 1000000000đ");
        campaign = campaign(CampaignStatus.DRAFT, 2);
        assertThatThrownBy(() -> service.updateDetails(business, campaign.getId(),
                details(new BigDecimal("1000000001"), 2))).hasMessageContaining("Ngân sách tối đa");
        campaign = campaign(CampaignStatus.ACTIVE, 2);
        assertThatThrownBy(() -> service.changeBudget(business, campaign.getId(), new BigDecimal("1000000001"),
                "tăng")).hasMessageContaining("Ngân sách tối đa");
        service.setMaxBudget(5_000_000);
        assertThatThrownBy(() -> service.create(business, details(new BigDecimal("5000001"), 2)))
                .hasMessageContaining("5000000đ");
        assertThatThrownBy(() -> service.setMaxBudget(0)).isInstanceOf(IllegalArgumentException.class);
    }

    private CampaignDetails details(BigDecimal budget, Integer qty) {
        return new CampaignDetails("C", "PR", budget, qty, PaymentModel.FIXED,
                LocalDate.of(2026, 12, 1), LocalDate.of(2026, 12, 31), List.of("tiktok"));
    }

    private static com.coreflows.campaign.core.application.port.out.NotificationPort notificationSink(List<String> sent) {
        return new com.coreflows.campaign.core.application.port.out.NotificationPort() {
            @Override public void notify(UUID userId, String title, String body, String type) {
                sent.add(title + "|" + body);
            }
            @Override public void notify(UUID userId, String title, String body, String type, String email,
                                         java.util.Map<String, String> data) {
                sent.add(title + "|" + body + "|" + data);
            }
        };
    }

    private static com.coreflows.campaign.core.application.port.out.IdentityInternalPort identityStub() {
        return proxy(com.coreflows.campaign.core.application.port.out.IdentityInternalPort.class, (name, args) -> {
            if (name.equals("userIdAndEmailByKocProfile")) {
                return new com.coreflows.campaign.core.application.port.out.IdentityInternalPort.UserIdAndEmail(
                        UUID.randomUUID(), "koc@example.test");
            }
            throw new UnsupportedOperationException(name);
        });
    }

    // ---------------------------------------------------------------- RecruitmentService.invite

    @Test
    void inviteRequiresOwnerBusiness() {
        campaign = campaign(CampaignStatus.READY_TO_RECRUIT, 2);
        var service = recruitmentService(now);
        assertThatThrownBy(() -> service.invite(koc, campaign.getId(), kocId, 100_000, now.plusSeconds(60)))
                .isInstanceOf(OperationNotPermittedException.class);
        assertThatThrownBy(() -> service.invite(admin, campaign.getId(), kocId, 100_000, now.plusSeconds(60)))
                .isInstanceOf(OperationNotPermittedException.class);
        assertThatThrownBy(() -> service.invite(otherBusiness, campaign.getId(), kocId, 100_000, now.plusSeconds(60)))
                .isInstanceOf(OperationNotPermittedException.class);
        assertThat(invitations).isEmpty();
    }

    @ParameterizedTest
    @EnumSource(value = CampaignStatus.class, names = {"DRAFT", "COMPLETED", "CANCELLED"})
    void inviteRejectedWhenCampaignNotRecruiting(CampaignStatus status) {
        campaign = campaign(status, 2);
        assertThatThrownBy(() -> recruitmentService(now).invite(business, campaign.getId(), kocId, 100_000, now.plusSeconds(60)))
                .hasMessageContaining("đang tuyển KOC");
        assertThat(invitations).isEmpty();
    }

    @Test
    void inviteRejectsDuplicateOpenInvitationAndDeadlineEqualNow() {
        campaign = campaign(CampaignStatus.READY_TO_RECRUIT, 2);
        var service = recruitmentService(now);
        assertThatThrownBy(() -> service.invite(business, campaign.getId(), kocId, 100_000, now))
                .isInstanceOf(DomainRuleViolationException.class);
        openInvitationExists = true;
        assertThatThrownBy(() -> service.invite(business, campaign.getId(), kocId, 100_000, now.plusSeconds(60)))
                .isInstanceOf(ConflictException.class);
        assertThat(invitations).isEmpty();
    }

    @Test
    void inviteHasNoPayoutCapAnymore() {
        budget = new BigDecimal("300000000");
        campaign = campaign(CampaignStatus.READY_TO_RECRUIT, 2);
        // Trần 55.555.556 (PAYOUT_MAX_AMOUNT) đã bỏ: thù lao lớn vẫn mời được, chỉ giới hạn bởi ngân sách campaign.
        assertThat(recruitmentService(now).invite(business, campaign.getId(), kocId, 300_000_000L,
                now.plusSeconds(60)).getOfferedFee()).isEqualTo(300_000_000L);
    }

    @Test
    void expireJobExpiresOnlyPendingAtOrPastDeadline() {
        campaign = campaign(CampaignStatus.READY_TO_RECRUIT, 2);
        Invitation due = invitation(InvitationStatus.PENDING);
        Invitation accepted = invitation(InvitationStatus.ACCEPTED);
        var service = recruitmentService(due.getResponseDeadline());
        assertThat(service.expireOverdueInvitations()).isEqualTo(1);
        assertThat(due.getStatus()).isEqualTo(InvitationStatus.EXPIRED);
        assertThat(accepted.getStatus()).isEqualTo(InvitationStatus.ACCEPTED);
    }

    // ------------------------------------------------------------------ fixtures

    private BigDecimal budget = new BigDecimal("100000000");
    private Long minFee = 100_000L;

    private Campaign campaign(CampaignStatus status, Integer kocQty) {
        return Campaign.restore(UUID.randomUUID(), "CPNTEST", businessId,
                new CampaignDetails("C", "PR", budget, kocQty, PaymentModel.FIXED,
                        LocalDate.of(2026, 12, 1), LocalDate.of(2026, 12, 31), List.of("tiktok")),
                status, null, List.of(), List.of(), List.of(), null, minFee, null);
    }

    private Invitation invitation(InvitationStatus status) {
        Invitation inv = Invitation.restore(UUID.randomUUID(), campaign.getId(),
                status == InvitationStatus.PENDING ? kocId : UUID.randomUUID(), 1000, status,
                now, now.plusSeconds(3600), status == InvitationStatus.PENDING ? null : now, null);
        invitations.add(inv);
        return inv;
    }

    private CampaignRepositoryPort campaigns() {
        return proxy(CampaignRepositoryPort.class, (name, args) -> switch (name) {
            case "findById", "findByIdForUpdate" -> Optional.of(campaign);
            case "existsByCode" -> false;
            case "save" -> args[0];
            case "saveBudgetChange" -> args[0];
            default -> throw new UnsupportedOperationException(name);
        });
    }

    private InvitationRepositoryPort invitationRepo() {
        return proxy(InvitationRepositoryPort.class, (name, args) -> switch (name) {
            case "findById" -> invitations.stream().filter(i -> i.getId().equals(args[0])).findFirst();
            case "findByCampaignId" -> List.copyOf(invitations);
            case "countByCampaignIdAndStatus" -> invitations.stream().filter(i -> i.getStatus() == args[1]).count();
            case "existsOpen" -> openInvitationExists;
            case "findPendingWithDeadlineBefore" -> invitations.stream()
                    .filter(i -> i.getStatus() == InvitationStatus.PENDING).toList();
            case "save" -> {
                Invitation inv = (Invitation) args[0];
                if (!invitations.contains(inv)) invitations.add(inv);
                yield inv;
            }
            default -> throw new UnsupportedOperationException(name);
        });
    }

    private WorkspaceRepositoryPort workspaceRepo() {
        return proxy(WorkspaceRepositoryPort.class, (name, args) -> switch (name) {
            case "findByCampaignId" -> List.copyOf(workspaces);
            case "findByIdForUpdate" -> workspaces.stream().filter(w -> w.getId().equals(args[0])).findFirst();
            case "existsConfirmedAgreementForCampaign" -> confirmedAgreement;
            case "save" -> {
                Workspace ws = (Workspace) args[0];
                if (!workspaces.contains(ws)) workspaces.add(ws);
                yield ws;
            }
            default -> throw new UnsupportedOperationException(name);
        });
    }

    private CampaignService campaignService() {
        var service = new CampaignService(campaigns(), invitationRepo(), workspaceRepo(), tx(),
                Clock.fixed(now, ZoneOffset.UTC));
        service.setFunding(id -> 0L); // chưa nạp tiền: được giảm ngân sách
        return service;
    }

    private RecruitmentService recruitmentService(Instant at) {
        return new RecruitmentService(campaigns(), invitationRepo(), workspaceRepo(), tx(),
                Clock.fixed(at, ZoneOffset.UTC), id -> true);
    }

    private static TransactionPort tx() {
        return new TransactionPort() {
            @Override public <T> T inTransaction(Supplier<T> action) { return action.get(); }
        };
    }

    private interface Call { Object invoke(String name, Object[] args); }

    private static <T> T proxy(Class<T> type, Call call) {
        return type.cast(Proxy.newProxyInstance(type.getClassLoader(), new Class<?>[]{type},
                (proxy, method, args) -> call.invoke(method.getName(), args)));
    }
}
