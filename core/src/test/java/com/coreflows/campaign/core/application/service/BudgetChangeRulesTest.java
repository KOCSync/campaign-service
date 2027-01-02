package com.coreflows.campaign.core.application.service;

import com.coreflows.campaign.core.application.port.in.Actor;
import com.coreflows.campaign.core.application.port.out.CampaignFundingPort;
import com.coreflows.campaign.core.application.port.out.CampaignFundingPort.FundingUnavailableException;
import com.coreflows.campaign.core.application.port.out.IdentityInternalPort;
import com.coreflows.campaign.core.application.port.out.NotificationPort;
import com.coreflows.campaign.core.application.port.out.Repositories.CampaignRepositoryPort;
import com.coreflows.campaign.core.application.port.out.Repositories.InvitationRepositoryPort;
import com.coreflows.campaign.core.application.port.out.Repositories.WorkspaceRepositoryPort;
import com.coreflows.campaign.core.application.port.out.TransactionPort;
import com.coreflows.campaign.core.domain.exception.DomainRuleViolationException;
import com.coreflows.campaign.core.domain.exception.OperationNotPermittedException;
import com.coreflows.campaign.core.domain.model.Campaign;
import com.coreflows.campaign.core.domain.model.CampaignChildren.BudgetChange;
import com.coreflows.campaign.core.domain.model.CampaignDetails;
import com.coreflows.campaign.core.domain.model.CampaignStatus;
import com.coreflows.campaign.core.domain.model.Invitation;
import com.coreflows.campaign.core.domain.model.InvitationStatus;
import com.coreflows.campaign.core.domain.model.PaymentModel;
import com.coreflows.campaign.core.domain.model.UserRole;
import com.coreflows.campaign.core.domain.model.Workspace;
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
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Supplier;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Rule đổi ngân sách: ≥ tổng thù lao KOC đã nhận lời, đã nạp tiền thì chỉ được tăng (lỗi tra → chặn giảm), mỗi lần đổi
 * huỷ lời mời chưa xác nhận + báo KOC; mời KOC không vượt ngân sách; huỷ campaign báo KOC.
 */
class BudgetChangeRulesTest {

    private final Instant now = Instant.parse("2026-12-08T00:00:00Z");
    private final UUID businessId = UUID.randomUUID();
    private final Actor business = new Actor(UUID.randomUUID(), UserRole.BUSINESS, businessId, null);
    private final Actor otherBusiness = new Actor(UUID.randomUUID(), UserRole.BUSINESS, UUID.randomUUID(), null);

    private final UUID campaignId = UUID.randomUUID();
    private Campaign campaign;
    /** Bản campaign đọc được lúc khoá (khác bản đọc trước transaction) — mô phỏng đổi song song. */
    private Campaign lockedOverride;
    private final List<Invitation> invitations = new ArrayList<>();
    private final List<BudgetChange> budgetLog = new ArrayList<>();
    private final List<String> notified = new ArrayList<>();
    private final AtomicInteger fundingCalls = new AtomicInteger();
    /** null = payment-service lỗi */
    private Long paid = 0L;

    // ------------------------------------------------------------ ≥ tổng đã nhận lời

    @Test
    void newBudgetEqualToAcceptedTotalIsAllowedBelowIsRejected() {
        campaign = campaign(CampaignStatus.ACTIVE, "1000000", 3);
        invitation(InvitationStatus.ACCEPTED, 300_000);
        invitation(InvitationStatus.ACCEPTED, 200_000);
        invitation(InvitationStatus.DECLINED, 400_000); // không tính
        invitation(InvitationStatus.CANCELLED, 400_000); // không tính
        invitation(InvitationStatus.EXPIRED, 400_000); // không tính

        assertThatThrownBy(() -> service().changeBudget(business, campaign.getId(), new BigDecimal("499999"), "giảm"))
                .isInstanceOf(DomainRuleViolationException.class)
                .hasMessage("Ngân sách mới nhỏ hơn tổng thù lao KOC đã nhận lời (500000đ)");
        assertThat(budgetLog).isEmpty();

        campaign = campaign(CampaignStatus.ACTIVE, "1000000", 3); // như sau rollback
        BudgetChange change = service().changeBudget(business, campaign.getId(), new BigDecimal("500000"), "giảm");
        assertThat(change.oldBudget()).isEqualByComparingTo("1000000");
        assertThat(change.newBudget()).isEqualByComparingTo("500000");
        assertThat(campaign.getDetails().budget()).isEqualByComparingTo("500000");
    }

    @Test
    void acceptedTotalCountsKocWhoAlreadyFinished() {
        // KOC xong việc (DONE) vẫn giữ lời mời ACCEPTED → vẫn tính vào tổng.
        campaign = campaign(CampaignStatus.ACTIVE, "900000", 3);
        invitation(InvitationStatus.ACCEPTED, 450_000);
        invitation(InvitationStatus.ACCEPTED, 450_000);
        assertThatThrownBy(() -> service().changeBudget(business, campaign.getId(), new BigDecimal("899999"), "x"))
                .hasMessageContaining("(900000đ)");
    }

    @Test
    void increaseWithAcceptedBelowIsAllowedAndDoesNotCallPayment() {
        campaign = campaign(CampaignStatus.READY_TO_RECRUIT, "500000", 3);
        invitation(InvitationStatus.ACCEPTED, 500_000);
        paid = null; // payment-service lỗi: tăng vẫn được
        service().changeBudget(business, campaign.getId(), new BigDecimal("800000"), "tăng");
        assertThat(campaign.getDetails().budget()).isEqualByComparingTo("800000");
        assertThat(fundingCalls).hasValue(0);
    }

    @Test
    void minFeeAndMaxBudgetStillApply() {
        campaign = campaign(CampaignStatus.ACTIVE, "1000000", 3); // 3 KOC × 100.000
        assertThatThrownBy(() -> service().changeBudget(business, campaign.getId(), new BigDecimal("299999"), "x"))
                .hasMessageContaining("Ngân sách tối thiểu 300000đ cho 3 KOC");
        assertThat(service().changeBudget(business, campaign.getId(), new BigDecimal("300000"), "x").newBudget())
                .isEqualByComparingTo("300000");
        assertThatThrownBy(() -> service().changeBudget(business, campaign.getId(), new BigDecimal("1000000001"), "x"))
                .hasMessageContaining("Ngân sách tối đa");
    }

    @Test
    void legacyCampaignWithoutMinFeeSkipsMinCheck() {
        campaign = Campaign.restore(UUID.randomUUID(), "CPNOLD", businessId, details("1000000", 3),
                CampaignStatus.ACTIVE, null, List.of(), List.of(), List.of(), null, null, null);
        assertThat(service().changeBudget(business, campaign.getId(), new BigDecimal("1"), "x").newBudget())
                .isEqualByComparingTo("1");
    }

    // ------------------------------------------------------------ trạng thái / quyền

    @ParameterizedTest
    @EnumSource(value = CampaignStatus.class, names = {"READY_TO_RECRUIT", "ACTIVE"})
    void changeBudgetAllowedWhileRecruitingOrActive(CampaignStatus status) {
        campaign = campaign(status, "1000000", 2);
        assertThat(service().changeBudget(business, campaign.getId(), new BigDecimal("2000000"), "tăng").newBudget())
                .isEqualByComparingTo("2000000");
    }

    @ParameterizedTest
    @EnumSource(value = CampaignStatus.class, names = {"DRAFT", "COMPLETED", "CANCELLED"})
    void changeBudgetRejectedInOtherStatuses(CampaignStatus status) {
        campaign = campaign(status, "1000000", 2);
        assertThatThrownBy(() -> service().changeBudget(business, campaign.getId(), new BigDecimal("2000000"), "x"))
                .isInstanceOf(DomainRuleViolationException.class)
                .hasMessageContaining("Chỉ đổi ngân sách khi chiến dịch đang tuyển KOC hoặc đang chạy");
    }

    @Test
    void reasonRequired() {
        campaign = campaign(CampaignStatus.READY_TO_RECRUIT, "1000000", 2);
        assertThatThrownBy(() -> service().changeBudget(business, campaign.getId(), new BigDecimal("2000000"), " "))
                .hasMessageContaining("Reason is required");
    }

    @Test
    void otherBusinessCannotChangeAndPaymentIsNotCalled() {
        campaign = campaign(CampaignStatus.ACTIVE, "1000000", 2);
        assertThatThrownBy(() -> service().changeBudget(otherBusiness, campaign.getId(), new BigDecimal("500000"), "x"))
                .isInstanceOf(OperationNotPermittedException.class);
        assertThat(fundingCalls).hasValue(0);
    }

    // ------------------------------------------------------------ đã nạp tiền

    @Test
    void fundedCampaignCanOnlyIncrease() {
        campaign = campaign(CampaignStatus.ACTIVE, "1000000", 2);
        paid = 1_000_000L;
        assertThatThrownBy(() -> service().changeBudget(business, campaign.getId(), new BigDecimal("999999"), "giảm"))
                .isInstanceOf(DomainRuleViolationException.class)
                .hasMessage("Đã nạp tiền, chỉ được tăng ngân sách. Muốn rút tiền thì dừng/huỷ chiến dịch");
        assertThat(budgetLog).isEmpty();
        campaign = campaign(CampaignStatus.ACTIVE, "1000000", 2); // như sau rollback
        assertThat(service().changeBudget(business, campaign.getId(), new BigDecimal("1000001"), "tăng").newBudget())
                .isEqualByComparingTo("1000001");
    }

    @Test
    void partiallyFundedIsStillFunded() {
        campaign = campaign(CampaignStatus.READY_TO_RECRUIT, "1000000", 2);
        paid = 1L;
        assertThatThrownBy(() -> service().changeBudget(business, campaign.getId(), new BigDecimal("900000"), "x"))
                .hasMessageContaining("Đã nạp tiền");
    }

    @Test
    void notFundedCanDecrease() {
        campaign = campaign(CampaignStatus.READY_TO_RECRUIT, "1000000", 2);
        paid = 0L;
        assertThat(service().changeBudget(business, campaign.getId(), new BigDecimal("900000"), "x").newBudget())
                .isEqualByComparingTo("900000");
        assertThat(fundingCalls).hasValue(1);
    }

    @Test
    void paymentErrorBlocksDecreaseFailClosed() {
        campaign = campaign(CampaignStatus.ACTIVE, "1000000", 2);
        paid = null;
        assertThatThrownBy(() -> service().changeBudget(business, campaign.getId(), new BigDecimal("900000"), "x"))
                .isInstanceOf(DomainRuleViolationException.class)
                .hasMessageContaining("Chưa kiểm tra được số tiền đã nạp");
        assertThat(budgetLog).isEmpty();
    }

    @Test
    void missingFundingPortBlocksDecrease() {
        campaign = campaign(CampaignStatus.ACTIVE, "1000000", 2);
        CampaignService service = service();
        service.setFunding(null);
        assertThatThrownBy(() -> service.changeBudget(business, campaign.getId(), new BigDecimal("900000"), "x"))
                .hasMessageContaining("Chưa kiểm tra được số tiền đã nạp");
    }

    @Test
    void sameBudgetIsRejectedAndKeepsPendingInvitations() {
        campaign = campaign(CampaignStatus.READY_TO_RECRUIT, "1000000", 2);
        paid = 1_000_000L;
        Invitation pending = invitation(InvitationStatus.PENDING, 200_000);
        assertThatThrownBy(() -> service().changeBudget(business, campaign.getId(), new BigDecimal("1000000.00"),
                "giữ nguyên"))
                .isInstanceOf(DomainRuleViolationException.class)
                .hasMessage("Ngân sách mới phải khác ngân sách hiện tại");
        assertThat(pending.getStatus()).isEqualTo(InvitationStatus.PENDING);
        assertThat(budgetLog).isEmpty();
        assertThat(fundingCalls).hasValue(0);
        assertThat(notified).isEmpty();
    }

    @Test
    void requestsDomainWillRejectDoNotCallPayment() {
        campaign = campaign(CampaignStatus.ACTIVE, "1000000", 2);
        paid = null;
        assertThatThrownBy(() -> service().changeBudget(business, campaign.getId(), new BigDecimal("900000"), " "))
                .hasMessageContaining("Reason is required");
        assertThatThrownBy(() -> service().changeBudget(business, campaign.getId(), new BigDecimal("-1"), "x"))
                .hasMessageContaining("Budget must be >= 0");
        campaign = campaign(CampaignStatus.COMPLETED, "1000000", 2);
        assertThatThrownBy(() -> service().changeBudget(business, campaign.getId(), new BigDecimal("900000"), "x"))
                .hasMessageContaining("Chỉ đổi ngân sách");
        assertThat(fundingCalls).hasValue(0);
    }

    /**
     * Lần đọc trước transaction thấy TĂNG (ngân sách cũ thấp), nhưng tới lúc khoá ngân sách đã bị đổi song song lên
     * cao hơn → trong transaction thành GIẢM: phải tra payment ngay trong transaction và chặn nếu đã nạp / lỗi.
     */
    @Test
    void decreaseDiscoveredOnlyUnderLockStillChecksFunding() {
        campaign = campaign(CampaignStatus.ACTIVE, "500000", 2);
        Campaign raced = campaign(CampaignStatus.ACTIVE, "2000000", 2); // bản thật lúc khoá
        lockedOverride = raced;
        paid = 1_000L;
        assertThatThrownBy(() -> service().changeBudget(business, campaignId, new BigDecimal("1000000"), "x"))
                .hasMessageContaining("Đã nạp tiền");
        assertThat(fundingCalls).hasValue(1); // chỉ gọi trong transaction

        lockedOverride = campaign(CampaignStatus.ACTIVE, "2000000", 2);
        paid = null;
        assertThatThrownBy(() -> service().changeBudget(business, campaignId, new BigDecimal("1000000"), "x"))
                .hasMessageContaining("Chưa kiểm tra được");

        lockedOverride = campaign(CampaignStatus.ACTIVE, "2000000", 2);
        paid = 0L;
        assertThat(service().changeBudget(business, campaignId, new BigDecimal("1000000"), "x").oldBudget())
                .isEqualByComparingTo("2000000");
    }

    @Test
    void invitationRevokedByBudgetChangeCannotBeAcceptedAfterwards() {
        campaign = campaign(CampaignStatus.READY_TO_RECRUIT, "1000000", 3);
        Invitation pending = invitation(InvitationStatus.PENDING, 300_000);
        service().changeBudget(business, campaign.getId(), new BigDecimal("2000000"), "tăng");
        Actor koc = new Actor(UUID.randomUUID(), UserRole.KOC, null, pending.getKocId());
        assertThatThrownBy(() -> recruitment().accept(koc, pending.getId()))
                .isInstanceOf(DomainRuleViolationException.class)
                .hasMessageContaining("cancelled");
        assertThat(pending.getStatus()).isEqualTo(InvitationStatus.CANCELLED);
    }

    // ------------------------------------------------------------ huỷ lời mời chưa xác nhận

    @Test
    void changingBudgetRevokesEveryPendingInvitationAndNotifiesKoc() {
        campaign = campaign(CampaignStatus.READY_TO_RECRUIT, "1000000", 3);
        Invitation accepted = invitation(InvitationStatus.ACCEPTED, 300_000);
        Invitation p1 = invitation(InvitationStatus.PENDING, 300_000);
        Invitation p2 = invitation(InvitationStatus.PENDING, 300_000);
        Invitation declined = invitation(InvitationStatus.DECLINED, 300_000);

        service().changeBudget(business, campaign.getId(), new BigDecimal("1200000"), "tăng");

        assertThat(p1.getStatus()).isEqualTo(InvitationStatus.CANCELLED);
        assertThat(p2.getStatus()).isEqualTo(InvitationStatus.CANCELLED);
        assertThat(p1.getRespondedAt()).isEqualTo(now);
        assertThat(accepted.getStatus()).isEqualTo(InvitationStatus.ACCEPTED);
        assertThat(declined.getStatus()).isEqualTo(InvitationStatus.DECLINED);
        assertThat(notified).hasSize(2)
                .allMatch(n -> n.contains("Lý do: Ngân sách chiến dịch đã thay đổi."));
    }

    @Test
    void rejectedChangeKeepsPendingInvitations() {
        campaign = campaign(CampaignStatus.READY_TO_RECRUIT, "1000000", 3);
        invitation(InvitationStatus.ACCEPTED, 600_000);
        Invitation pending = invitation(InvitationStatus.PENDING, 300_000);
        // Transaction giả không rollback → kiểm thứ tự: rule chặn xảy ra trước khi huỷ lời mời.
        assertThatThrownBy(() -> service().changeBudget(business, campaign.getId(), new BigDecimal("500000"), "x"))
                .hasMessageContaining("(600000đ)");
        assertThat(pending.getStatus()).isEqualTo(InvitationStatus.PENDING);
        assertThat(notified).isEmpty();
    }

    @Test
    void notificationFailureDoesNotBreakBudgetChange() {
        campaign = campaign(CampaignStatus.READY_TO_RECRUIT, "1000000", 3);
        Invitation pending = invitation(InvitationStatus.PENDING, 300_000);
        CampaignService service = service();
        service.setNotifications(new NotificationPort() {
            @Override public void notify(UUID u, String t, String b, String type) { throw new IllegalStateException(); }
            @Override public void notify(UUID u, String t, String b, String type, String e, Map<String, String> d) {
                throw new IllegalStateException("down");
            }
        }, identity());
        service.changeBudget(business, campaign.getId(), new BigDecimal("1100000"), "x");
        assertThat(pending.getStatus()).isEqualTo(InvitationStatus.CANCELLED);
    }

    // ------------------------------------------------------------ nháp (PUT /campaigns/{id})

    @Test
    void draftDecreaseBlockedWhenFundedAllowedWhenNot() {
        campaign = campaign(CampaignStatus.DRAFT, "1000000", 2);
        paid = 500_000L;
        assertThatThrownBy(() -> service().updateDetails(business, campaign.getId(), details("800000", 2)))
                .hasMessageContaining("Đã nạp tiền");
        campaign = campaign(CampaignStatus.DRAFT, "1000000", 2); // như sau rollback
        assertThat(service().updateDetails(business, campaign.getId(), details("1500000", 2)).getDetails().budget())
                .isEqualByComparingTo("1500000");
        paid = 0L;
        assertThat(service().updateDetails(business, campaign.getId(), details("800000", 2)).getDetails().budget())
                .isEqualByComparingTo("800000");
    }

    @Test
    void draftClearingBudgetCountsAsDecrease() {
        campaign = campaign(CampaignStatus.DRAFT, "1000000", 2);
        paid = 1_000_000L;
        assertThatThrownBy(() -> service().updateDetails(business, campaign.getId(), details(null, 2)))
                .hasMessageContaining("Đã nạp tiền");
        paid = null;
        campaign = campaign(CampaignStatus.DRAFT, "1000000", 2); // như sau rollback
        assertThatThrownBy(() -> service().updateDetails(business, campaign.getId(), details(null, 2)))
                .hasMessageContaining("Chưa kiểm tra được");
    }

    @Test
    void draftSettingBudgetFirstTimeDoesNotCallPayment() {
        campaign = campaign(CampaignStatus.DRAFT, null, 2);
        paid = null;
        assertThat(service().updateDetails(business, campaign.getId(), details("500000", 2)).getDetails().budget())
                .isEqualByComparingTo("500000");
        assertThat(fundingCalls).hasValue(0);
    }

    @Test
    void draftUpdateOnStartedCampaignKeepsStatusError() {
        campaign = campaign(CampaignStatus.ACTIVE, "1000000", 2);
        assertThatThrownBy(() -> service().updateDetails(business, campaign.getId(), details("900000", 2)))
                .hasMessageContaining("Campaign must be draft");
    }

    // ------------------------------------------------------------ mời KOC không vượt ngân sách

    @Test
    void inviteWithinBudgetCountsAcceptedAndPending() {
        campaign = campaign(CampaignStatus.READY_TO_RECRUIT, "1000000", 5);
        invitation(InvitationStatus.ACCEPTED, 400_000);
        invitation(InvitationStatus.PENDING, 300_000);
        invitation(InvitationStatus.DECLINED, 900_000); // không tính
        invitation(InvitationStatus.CANCELLED, 900_000); // không tính
        // 400k + 300k + 300k = 1.000.000 = ngân sách → được
        assertThat(recruitment().invite(business, campaign.getId(), UUID.randomUUID(), 300_000,
                now.plusSeconds(3600)).getStatus()).isEqualTo(InvitationStatus.PENDING);
        // thêm 100.000 nữa → vượt
        assertThatThrownBy(() -> recruitment().invite(business, campaign.getId(), UUID.randomUUID(), 100_000,
                now.plusSeconds(3600)))
                .isInstanceOf(DomainRuleViolationException.class)
                .hasMessage("Vượt ngân sách chiến dịch: tổng thù lao lời mời đã nhận và đang chờ 1000000đ + lời mời"
                        + " này 100000đ > ngân sách 1000000đ");
    }

    @Test
    void acceptBlockedWhenBudgetNoLongerCoversLegacyPendingInvitation() {
        campaign = campaign(CampaignStatus.READY_TO_RECRUIT, "500000", 5);
        invitation(InvitationStatus.ACCEPTED, 300_000);
        Invitation legacy = invitation(InvitationStatus.PENDING, 300_000); // tạo trước rule tổng
        Actor koc = new Actor(UUID.randomUUID(), UserRole.KOC, null, legacy.getKocId());
        assertThatThrownBy(() -> recruitment().accept(koc, legacy.getId()))
                .isInstanceOf(DomainRuleViolationException.class)
                .hasMessageContaining("Ngân sách chiến dịch không còn đủ");
        assertThat(legacy.getStatus()).isEqualTo(InvitationStatus.PENDING);
    }

    @Test
    void acceptExactlyAtBudgetIsAllowed() {
        campaign = campaign(CampaignStatus.READY_TO_RECRUIT, "600000", 5);
        invitation(InvitationStatus.ACCEPTED, 300_000);
        Invitation pending = invitation(InvitationStatus.PENDING, 300_000);
        Actor koc = new Actor(UUID.randomUUID(), UserRole.KOC, null, pending.getKocId());
        recruitment().accept(koc, pending.getId());
        assertThat(pending.getStatus()).isEqualTo(InvitationStatus.ACCEPTED);
    }

    // ------------------------------------------------------------ huỷ campaign đang tuyển

    @Test
    void cancelRecruitingCampaignNotifiesPendingAndAcceptedKoc() {
        campaign = campaign(CampaignStatus.READY_TO_RECRUIT, "1000000", 3);
        Invitation pending = invitation(InvitationStatus.PENDING, 100_000);
        Invitation accepted = invitation(InvitationStatus.ACCEPTED, 100_000);
        invitation(InvitationStatus.DECLINED, 100_000);
        invitation(InvitationStatus.EXPIRED, 100_000);

        assertThat(service().cancel(business, campaign.getId()).getStatus()).isEqualTo(CampaignStatus.CANCELLED);

        assertThat(pending.getStatus()).isEqualTo(InvitationStatus.CANCELLED);
        assertThat(accepted.getStatus()).isEqualTo(InvitationStatus.CANCELLED);
        assertThat(notified).hasSize(2).allMatch(n -> n.contains("Lý do: Doanh nghiệp đã huỷ chiến dịch."));
    }

    @Test
    void cancelDraftWithoutInvitationsNotifiesNobody() {
        campaign = campaign(CampaignStatus.DRAFT, "1000000", 3);
        service().cancel(business, campaign.getId());
        assertThat(notified).isEmpty();
    }

    @Test
    void rejectedCancelNotifiesNobody() {
        campaign = campaign(CampaignStatus.READY_TO_RECRUIT, "1000000", 1);
        invitation(InvitationStatus.ACCEPTED, 100_000); // đủ số KOC → không huỷ được
        invitation(InvitationStatus.PENDING, 100_000);
        assertThatThrownBy(() -> service().cancel(business, campaign.getId()))
                .hasMessageContaining("already reached required KOC quota");
        assertThat(notified).isEmpty();
    }

    // ------------------------------------------------------------ limits

    @Test
    void limitsExposeConfiguredValues() {
        CampaignService service = service();
        assertThat(service.getMaxBudget()).isEqualByComparingTo("1000000000");
        assertThat(service.getMinFeePerKoc()).isEqualTo(100_000L);
        service.setMaxBudget(50_000_000L);
        service.setMinFeePerKoc(200_000L);
        assertThat(service.getMaxBudget()).isEqualByComparingTo("50000000");
        assertThat(service.getMinFeePerKoc()).isEqualTo(200_000L);
    }

    // ------------------------------------------------------------ fixtures

    private CampaignDetails details(String budget, Integer kocQty) {
        return new CampaignDetails("C", "PR", budget == null ? null : new BigDecimal(budget), kocQty,
                PaymentModel.FIXED, LocalDate.of(2026, 12, 9), LocalDate.of(2026, 12, 31), List.of("tiktok"));
    }

    private Campaign campaign(CampaignStatus status, String budget, Integer kocQty) {
        // Cùng id mỗi lần: dựng lại aggregate "sau rollback" (transaction giả không hoàn tác thay đổi trong bộ nhớ).
        return Campaign.restore(campaignId, "CPNTEST", businessId, details(budget, kocQty), status, null,
                List.of(), List.of(), List.of(), null, 100_000L, null);
    }

    private Invitation invitation(InvitationStatus status, long fee) {
        Invitation inv = Invitation.restore(UUID.randomUUID(), campaign.getId(), UUID.randomUUID(), fee, status, now,
                now.plusSeconds(3600), status == InvitationStatus.PENDING ? null : now, null);
        invitations.add(inv);
        return inv;
    }

    private CampaignService service() {
        CampaignService service = new CampaignService(campaigns(), invitationRepo(), workspaceRepo(), tx(),
                Clock.fixed(now, ZoneOffset.UTC));
        service.setFunding(funding());
        service.setNotifications(notification(), identity());
        return service;
    }

    private RecruitmentService recruitment() {
        RecruitmentService service = new RecruitmentService(campaigns(), invitationRepo(), workspaceRepo(), tx(),
                Clock.fixed(now, ZoneOffset.UTC), id -> true);
        service.setNotifications(notification(), identity());
        return service;
    }

    private CampaignFundingPort funding() {
        return id -> {
            fundingCalls.incrementAndGet();
            if (paid == null) {
                throw new FundingUnavailableException("down");
            }
            return paid;
        };
    }

    private NotificationPort notification() {
        return new NotificationPort() {
            @Override public void notify(UUID u, String t, String b, String type) { notified.add(t + "|" + b); }
            @Override public void notify(UUID u, String t, String b, String type, String e, Map<String, String> d) {
                notified.add(t + "|" + b);
            }
        };
    }

    private IdentityInternalPort identity() {
        return new IdentityInternalPort() {
            @Override public UUID userIdByBusinessProfile(UUID id) { return UUID.randomUUID(); }
            @Override public UUID userIdByKocProfile(UUID id) { return UUID.randomUUID(); }
            @Override public UserIdAndEmail userIdAndEmailByKocProfile(UUID id) {
                return new UserIdAndEmail(UUID.randomUUID(), "koc@example.test");
            }
        };
    }

    private CampaignRepositoryPort campaigns() {
        return proxy(CampaignRepositoryPort.class, (name, args) -> switch (name) {
            case "findById" -> Optional.of(campaign);
            case "findByIdForUpdate" -> Optional.of(lockedOverride != null ? lockedOverride : campaign);
            case "save" -> args[0];
            case "saveBudgetChange" -> {
                budgetLog.add((BudgetChange) args[0]);
                yield args[0];
            }
            default -> throw new UnsupportedOperationException(name);
        });
    }

    private InvitationRepositoryPort invitationRepo() {
        return proxy(InvitationRepositoryPort.class, (name, args) -> switch (name) {
            case "findById" -> invitations.stream().filter(i -> i.getId().equals(args[0])).findFirst();
            case "findByCampaignId" -> List.copyOf(invitations);
            case "countByCampaignIdAndStatus" -> invitations.stream().filter(i -> i.getStatus() == args[1]).count();
            case "existsOpen" -> false;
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
            case "findByCampaignId" -> List.<Workspace>of();
            case "save" -> args[0];
            default -> throw new UnsupportedOperationException(name);
        });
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
