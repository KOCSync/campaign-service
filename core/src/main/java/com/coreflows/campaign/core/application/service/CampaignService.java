package com.coreflows.campaign.core.application.service;

import com.coreflows.campaign.core.application.port.in.Actor;
import com.coreflows.campaign.core.application.port.in.CampaignUseCase;
import com.coreflows.campaign.core.application.port.in.PageQuery;
import com.coreflows.campaign.core.application.port.in.PageResult;
import com.coreflows.campaign.core.application.port.out.Repositories.CampaignRepositoryPort;
import com.coreflows.campaign.core.application.port.out.Repositories.InvitationRepositoryPort;
import com.coreflows.campaign.core.application.port.out.Repositories.TaskRepositoryPort;
import com.coreflows.campaign.core.application.port.out.Repositories.WorkspaceRepositoryPort;
import com.coreflows.campaign.core.application.port.out.OnboardingPorts.BusinessReviewPort;
import com.coreflows.campaign.core.application.port.out.TransactionPort;
import com.coreflows.campaign.core.application.port.out.IdentityInternalPort;
import com.coreflows.campaign.core.application.port.out.NotificationPort;
import com.coreflows.campaign.core.application.port.out.CampaignFundingPort;
import com.coreflows.campaign.core.domain.exception.DomainRuleViolationException;
import com.coreflows.campaign.core.domain.exception.NotFoundException;
import com.coreflows.campaign.core.domain.exception.OperationNotPermittedException;
import com.coreflows.campaign.core.domain.model.Campaign;
import com.coreflows.campaign.core.domain.model.CampaignChildren.BudgetChange;
import com.coreflows.campaign.core.domain.model.CampaignChildren.Kpi;
import com.coreflows.campaign.core.domain.model.CampaignChildren.Milestone;
import com.coreflows.campaign.core.domain.model.CampaignDetails;
import com.coreflows.campaign.core.domain.model.CampaignStatus;
import com.coreflows.campaign.core.domain.model.Invitation;
import com.coreflows.campaign.core.domain.model.InvitationStatus;
import com.coreflows.campaign.core.domain.model.PaymentModel;
import com.coreflows.campaign.core.domain.model.Task;
import com.coreflows.campaign.core.domain.model.TaskStatus;
import com.coreflows.campaign.core.domain.model.WorkspaceStatus;
import com.coreflows.campaign.core.domain.model.UserRole;
import com.coreflows.campaign.core.domain.model.Workspace;
import com.coreflows.campaign.core.domain.model.CampaignCodeGenerator;

import java.time.Clock;
import java.math.BigDecimal;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.function.Consumer;
import java.util.logging.Logger;
import java.util.stream.Collectors;

public class CampaignService implements CampaignUseCase {

    private final BusinessReviewPort businessReview;

    private final CampaignRepositoryPort campaigns;
    private final InvitationRepositoryPort invitations;
    private final WorkspaceRepositoryPort workspaces;
    private final TransactionPort tx;
    private final Clock clock;
    /** Đếm task chờ duyệt khi kết thúc campaign; null (constructor cũ, test) thì bỏ qua kiểm tra. */
    private TaskRepositoryPort tasks;
    /** Báo KOC khi Business dừng campaign; null (test) thì bỏ qua. */
    private NotificationPort notification;
    private IdentityInternalPort identity;
    private static final Logger log = Logger.getLogger(CampaignService.class.getName());
    /** Thù lao tối thiểu mỗi KOC (campaign.invitation.min-fee-per-koc) — chốt vào campaign lúc tạo. */
    private long minFeePerKoc = DEFAULT_MIN_FEE_PER_KOC;
    /** Trần ngân sách một campaign (campaign.budget.max). */
    private BigDecimal maxBudget = BigDecimal.valueOf(DEFAULT_MAX_BUDGET);
    public static final long DEFAULT_MIN_FEE_PER_KOC = 100_000L;
    public static final long DEFAULT_MAX_BUDGET = 1_000_000_000L;
    /** Lý do hệ thống khi huỷ lời mời chưa trả lời lúc campaign bắt đầu. */
    public static final String STARTED_CANCEL_REASON = "Chiến dịch đã bắt đầu";
    /** Lý do hệ thống khi huỷ lời mời chưa xác nhận vì Business đổi ngân sách. */
    public static final String BUDGET_CHANGED_CANCEL_REASON = "Ngân sách chiến dịch đã thay đổi";
    /** Lý do báo KOC khi Business huỷ campaign đang tuyển. */
    public static final String CAMPAIGN_CANCELLED_REASON = "Doanh nghiệp đã huỷ chiến dịch";
    public static final String FUNDED_DECREASE_MESSAGE =
            "Đã nạp tiền, chỉ được tăng ngân sách. Muốn rút tiền thì dừng/huỷ chiến dịch";
    public static final String FUNDING_UNKNOWN_MESSAGE = "Chưa kiểm tra được số tiền đã nạp cho chiến dịch — tạm thời"
            + " chỉ được tăng ngân sách, vui lòng thử lại sau";
    /** Số đã nạp (payment-service); null (test cũ) = không kiểm được → chặn giảm ngân sách như lỗi gọi. */
    private CampaignFundingPort funding;

    public CampaignService(CampaignRepositoryPort campaigns, InvitationRepositoryPort invitations,
                           WorkspaceRepositoryPort workspaces, TransactionPort tx, Clock clock) {
        this(campaigns, invitations, workspaces, tx, clock, BusinessReviewPort.ALLOW_ALL);
    }

    public CampaignService(CampaignRepositoryPort campaigns, InvitationRepositoryPort invitations,
                           WorkspaceRepositoryPort workspaces, TransactionPort tx, Clock clock,
                           BusinessReviewPort businessReview) {
        this.businessReview = businessReview;
        this.campaigns = campaigns;
        this.invitations = invitations;
        this.workspaces = workspaces;
        this.tx = tx;
        this.clock = clock;
    }

    public CampaignService(CampaignRepositoryPort campaigns, InvitationRepositoryPort invitations,
                           WorkspaceRepositoryPort workspaces, TransactionPort tx, Clock clock,
                           BusinessReviewPort businessReview, TaskRepositoryPort tasks) {
        this(campaigns, invitations, workspaces, tx, clock, businessReview);
        this.tasks = tasks;
    }

    /** Cấu hình {@code campaign.invitation.min-fee-per-koc}; > 0. Chỉ áp cho campaign tạo sau khi đổi. */
    public void setMinFeePerKoc(long minFeePerKoc) {
        if (minFeePerKoc < 1) {
            throw new IllegalArgumentException("campaign.invitation.min-fee-per-koc phải > 0");
        }
        this.minFeePerKoc = minFeePerKoc;
    }

    /** Cấu hình {@code campaign.budget.max}; > 0. */
    public void setMaxBudget(long maxBudget) {
        if (maxBudget < 1) {
            throw new IllegalArgumentException("campaign.budget.max phải > 0");
        }
        this.maxBudget = BigDecimal.valueOf(maxBudget);
    }

    /** Gắn nguồn "đã nạp tiền" (wiring Spring). */
    public void setFunding(CampaignFundingPort funding) {
        this.funding = funding;
    }

    /** Thù lao tối thiểu mỗi KOC áp cho campaign tạo mới (GET /campaigns/limits). */
    public long getMinFeePerKoc() {
        return minFeePerKoc;
    }

    /** Trần ngân sách một campaign (GET /campaigns/limits). */
    public BigDecimal getMaxBudget() {
        return maxBudget;
    }

    /** Ngân sách campaign không vượt trần cấu hình. */
    private void requireMaxBudget(BigDecimal budget) {
        if (budget != null && budget.compareTo(maxBudget) > 0) {
            throw new DomainRuleViolationException("Ngân sách tối đa một chiến dịch là " + maxBudget.toPlainString()
                    + "đ");
        }
    }

    @Override
    public Campaign create(Actor actor, CampaignDetails details) {
        Access.requireBusiness(actor);
        requireMaxBudget(details == null ? null : details.budget());
        // FC5 Business Review: ho so cong ty chua duoc Admin duyet thi chua tao duoc campaign
        if (!businessReview.isApproved(actor.businessProfileId())) {
            throw new DomainRuleViolationException(
                    "Business profile is not approved yet - campaigns can be created after admin approval");
        }
        String code = CampaignCodeGenerator.generate(c -> campaigns.existsByCode(c));
        return campaigns.save(Campaign.draft(actor.businessProfileId(), code, details, minFeePerKoc));
    }
    @Override
    public Campaign get(Actor actor, UUID campaignId) {
        Campaign campaign = load(campaignId);
        boolean invitedKoc = actor.role() == UserRole.KOC && actor.kocProfileId() != null
                && invitations.findByCampaignId(campaignId).stream().anyMatch(i -> actor.isKoc(i.getKocId()));
        if (!actor.isStaff() && !actor.isBusinessOf(campaign.getBusinessId()) && !invitedKoc) {
            throw new OperationNotPermittedException("Not allowed to view this campaign");
        }
        return campaign;
    }

    /** Helper cho controller: đếm accepted KOC của một campaign. */
    public int acceptedKocQty(UUID campaignId) {
        return (int) invitations.countByCampaignIdAndStatus(campaignId, InvitationStatus.ACCEPTED);
    }

    /** Helper cho controller: đếm accepted KOC của nhiều campaign cùng lúc. */
    public Map<UUID, Integer> acceptedKocQtyMap(Collection<UUID> campaignIds) {
        Map<UUID, Long> raw = invitations.countAcceptedByCampaignIds(campaignIds);
        Map<UUID, Integer> result = new java.util.HashMap<>(raw.size());
        for (java.util.Map.Entry<UUID, Long> e : raw.entrySet()) {
            result.put(e.getKey(), e.getValue().intValue());
        }
        return result;
    }

    @Override
    public PageResult<Campaign> search(Actor actor, UUID businessId, CampaignStatus status, PageQuery page) {
        if (actor.isStaff()) {
            return campaigns.search(businessId, status, page);
        }
        Access.requireBusiness(actor);
        // Business chỉ thấy campaign của chính mình, bỏ qua businessId truyền vào (BR-8.3)
        return campaigns.search(actor.businessProfileId(), status, page);
    }

    @Override
    public Campaign updateDetails(Actor actor, UUID campaignId, CampaignDetails details) {
        BigDecimal newBudget = details == null ? null : details.budget();
        requireMaxBudget(newBudget);
        Funding pre = fundingIfDecrease(actor, campaignId, newBudget, false);
        List<Invitation> revoked = new java.util.ArrayList<>();
        Campaign saved = tx.inTransaction(() -> {
            Campaign campaign = loadForUpdate(campaignId);
            Access.requireOwner(actor, campaign);
            BigDecimal old = campaign.getDetails().budget();
            campaign.updateDetails(details);
            revoked.addAll(applyBudgetRules(campaign, old, newBudget, pre));
            return campaigns.save(campaign);
        });
        notifyBudgetRevoked(saved, revoked);
        return saved;
    }

    @Override
    public Campaign changeRequirement(Actor actor, UUID campaignId, RequirementCommand command) {
        return mutate(actor, campaignId, c -> c.changeRequirement(
                command.mandatoryHashtags(), command.publicationSchedule(), command.brandGuidelines()));
    }

    @Override
    public Campaign replaceContentFormats(Actor actor, UUID campaignId, List<String> formats) {
        return mutate(actor, campaignId, c -> c.replaceContentFormats(formats));
    }

    @Override
    public Campaign replaceKpis(Actor actor, UUID campaignId, List<KpiCommand> kpis) {
        List<Kpi> items = kpis.stream()
                .map(k -> new Kpi(UUID.randomUUID(), k.kpiName(), k.targetValue(), null))
                .toList();
        return mutate(actor, campaignId, c -> c.replaceKpis(items));
    }

    @Override
    public Campaign replaceMilestones(Actor actor, UUID campaignId, List<MilestoneCommand> milestones) {
        List<Milestone> items = milestones.stream()
                .map(m -> new Milestone(UUID.randomUUID(), m.name(), m.dueDate(), m.weightPercent(), null))
                .toList();
        return mutate(actor, campaignId, c -> c.replaceMilestones(items));
    }

    @Override
    public Campaign submitForRecruitment(Actor actor, UUID campaignId) {
        return mutate(actor, campaignId, Campaign::submitForRecruitment);
    }

    /**
     * Start campaign (READY_TO_RECRUIT → ACTIVE): cùng transaction huỷ mọi lời mời KOC chưa trả lời (PENDING) — sau khi
     * chạy không thêm KOC nữa. Lời mời đã nhận (ACCEPTED) giữ nguyên. Báo KOC bị huỷ sau commit.
     */
    @Override
    public Campaign activate(Actor actor, UUID campaignId) {
        List<Invitation> revoked = new java.util.ArrayList<>();
        Campaign activated = tx.inTransaction(() -> {
            Campaign campaign = loadForUpdate(campaignId);
            Access.requireOwner(actor, campaign);
            campaign.activate(workspaces.existsConfirmedAgreementForCampaign(campaign.getId()));
            java.time.Instant now = clock.instant();
            for (Invitation inv : invitations.findByCampaignId(campaignId)) {
                if (inv.getStatus() == InvitationStatus.PENDING) {
                    inv.revoke(now);
                    invitations.save(inv);
                    revoked.add(inv);
                }
            }
            return campaigns.save(campaign);
        });
        revoked.forEach(inv -> RecruitmentService.notifyInvitationCancelled(notification, identity, activated, inv,
                STARTED_CANCEL_REASON));
        return activated;
    }

    @Override
    public Campaign complete(Actor actor, UUID campaignId) {
        return finish(actor, campaignId, false);
    }

    @Override
    public Campaign cancel(Actor actor, UUID campaignId) {
        List<Invitation> cancelledInvitations = new java.util.ArrayList<>();
        Campaign cancelled = tx.inTransaction(() -> {
            Campaign campaign = loadForUpdate(campaignId);
            Access.requireOwner(actor, campaign);
            long accepted = invitations.countByCampaignIdAndStatus(campaignId, InvitationStatus.ACCEPTED);
            Integer quota = campaign.getDetails().requiredKocQty(); // nháp có thể chưa nhập số KOC
            if (quota != null && accepted >= quota) {
                throw new DomainRuleViolationException(
                        "Cannot cancel campaign: already reached required KOC quota");
            }
            campaign.cancel();
            for (Invitation inv : invitations.findByCampaignId(campaignId)) {
                // Lời mời đang chờ / đã nhận bị huỷ theo campaign → báo KOC (như lúc start huỷ lời mời chưa trả lời).
                boolean open = inv.getStatus() == InvitationStatus.PENDING
                        || inv.getStatus() == InvitationStatus.ACCEPTED;
                inv.cancel();
                invitations.save(inv);
                if (open) {
                    cancelledInvitations.add(inv);
                }
            }
            for (Workspace workspace : workspaces.findByCampaignId(campaignId)) {
                workspace.close(true);
                workspaces.save(workspace);
            }
            return campaigns.save(campaign);
        });
        cancelledInvitations.forEach(inv -> RecruitmentService.notifyInvitationCancelled(notification, identity,
                cancelled, inv, CAMPAIGN_CANCELLED_REASON));
        return cancelled;
    }

    @Override
    public Campaign stop(Actor actor, UUID campaignId, String reason) {
        List<Invitation> stoppedKocs = new java.util.ArrayList<>();
        Campaign stopped = tx.inTransaction(() -> {
            Campaign campaign = loadForUpdate(campaignId);
            Access.requireOwner(actor, campaign);
            // Khoá từng workspace (KOC nộp bài cũng khoá workspace) rồi mới đếm task chờ duyệt — như complete.
            List<Workspace> list = workspaces.findByCampaignId(campaignId).stream()
                    .map(w -> workspaces.findByIdForUpdate(w.getId()).orElse(w))
                    .toList();
            if (campaign.getStatus() == CampaignStatus.ACTIVE) { // sai trạng thái thì để stop() báo lỗi gốc
                requireNoSubmitted(list);
            }
            campaign.stop(reason);
            for (Invitation inv : invitations.findByCampaignId(campaignId)) {
                boolean hadWorkspace = inv.getStatus() == InvitationStatus.ACCEPTED;
                inv.cancel();
                invitations.save(inv);
                if (hadWorkspace) {
                    stoppedKocs.add(inv);
                }
            }
            for (Workspace workspace : list) {
                workspace.close(true);
                workspaces.save(workspace);
            }
            return campaigns.save(campaign);
        });
        stoppedKocs.forEach(inv -> notifyStopped(stopped, inv));
        return stopped;
    }

    /** Sau commit: báo KOC đã nhận lời mời rằng campaign dừng (lỗi gửi chỉ ghi log). */
    private void notifyStopped(Campaign campaign, Invitation inv) {
        if (notification == null || identity == null) {
            return;
        }
        try {
            var koc = identity.userIdAndEmailByKocProfile(inv.getKocId());
            if (koc == null || koc.userId() == null) {
                return;
            }
            notification.notify(koc.userId(), "Chiến dịch đã dừng",
                    "Doanh nghiệp đã dừng chiến dịch \"" + campaign.getDetails().name() + "\" trước lịch. Lý do: "
                            + campaign.getStopReason() + ". Bạn được thanh toán theo phần nhiệm vụ đã hoàn thành.",
                    "SYSTEM", koc.email(), Map.of("campaignId", campaign.getId().toString(),
                            "invitationId", inv.getId().toString()));
        } catch (Exception e) {
            log.warning("Unable to notify KOC about stopped campaign " + campaign.getId() + ": "
                    + e.getClass().getSimpleName());
        }
    }

    /** Dừng campaign: còn task đã nộp chờ duyệt thì Business phải duyệt / yêu cầu sửa trước. */
    private void requireNoSubmitted(List<Workspace> list) {
        if (tasks == null || list.isEmpty()) {
            return;
        }
        long submitted = tasks.findByWorkspaceIds(list.stream().map(Workspace::getId).toList()).stream()
                .filter(t -> t.getStatus() == TaskStatus.SUBMITTED).count();
        if (submitted > 0) {
            throw new DomainRuleViolationException("Còn " + submitted
                    + " nhiệm vụ đã nộp chờ duyệt — duyệt hoặc yêu cầu sửa trước khi dừng chiến dịch");
        }
    }

    /** Gắn kênh thông báo cho KOC khi dừng campaign (wiring Spring). */
    public void setNotifications(NotificationPort notification, IdentityInternalPort identity) {
        this.notification = notification;
        this.identity = identity;
    }

    @Override
    public BudgetChange changeBudget(Actor actor, UUID campaignId, BigDecimal newBudget, String reason) {
        requireMaxBudget(newBudget);
        // Gọi payment-service TRƯỚC transaction (chỉ khi là giảm) để không giữ khoá campaign trong lúc chờ mạng.
        // Yêu cầu chắc chắn bị domain từ chối (thiếu lý do / ngân sách âm) → khỏi gọi mạng, để transaction báo lỗi gốc.
        boolean valid = newBudget != null && newBudget.signum() >= 0 && reason != null && !reason.isBlank();
        Funding pre = valid ? fundingIfDecrease(actor, campaignId, newBudget, true) : null;
        Campaign[] owner = new Campaign[1];
        List<Invitation> revoked = new java.util.ArrayList<>();
        BudgetChange saved = tx.inTransaction(() -> {
            // Khoá campaign: KOC accept / Business mời cũng khoá campaign → tổng đã nhận lời đọc dưới đây không đổi
            // cho tới khi commit, và không KOC nào nhận được lời mời vừa bị huỷ.
            Campaign campaign = loadForUpdate(campaignId);
            Access.requireOwner(actor, campaign);
            BigDecimal old = campaign.getDetails().budget();
            BudgetChange change = campaign.changeBudget(newBudget, reason);
            revoked.addAll(applyBudgetRules(campaign, old, newBudget, pre));
            owner[0] = campaigns.save(campaign);
            return campaigns.saveBudgetChange(change);
        });
        notifyBudgetRevoked(owner[0], revoked);
        return saved;
    }

    /** Kết quả tra "đã nạp tiền" ở payment-service. */
    enum Funding { NOT_FUNDED, FUNDED, UNKNOWN }

    /** Ngân sách mới nhỏ hơn ngân sách cũ (xoá ngân sách đang có cũng tính là giảm). */
    static boolean isDecrease(BigDecimal oldBudget, BigDecimal newBudget) {
        return oldBudget != null && (newBudget == null || newBudget.compareTo(oldBudget) < 0);
    }

    private static boolean budgetChanged(BigDecimal oldBudget, BigDecimal newBudget) {
        if (oldBudget == null || newBudget == null) {
            return oldBudget != newBudget;
        }
        return oldBudget.compareTo(newBudget) != 0;
    }

    /**
     * Đọc campaign (không khoá): nếu là giảm ngân sách thì tra số đã nạp; không phải giảm → null (không cần tra).
     * Campaign không tồn tại / không phải chủ / sai trạng thái → để transaction báo lỗi gốc, không gọi mạng.
     */
    private Funding fundingIfDecrease(Actor actor, UUID campaignId, BigDecimal newBudget, boolean started) {
        Campaign current = campaigns.findById(campaignId).orElse(null);
        if (current == null || !actor.isBusinessOf(current.getBusinessId())
                || !isDecrease(current.getDetails().budget(), newBudget)) {
            return null;
        }
        CampaignStatus status = current.getStatus();
        boolean statusOk = started
                ? status == CampaignStatus.READY_TO_RECRUIT || status == CampaignStatus.ACTIVE
                : status == CampaignStatus.DRAFT;
        if (!statusOk) {
            return null;
        }
        return lookupFunding(campaignId);
    }

    private Funding lookupFunding(UUID campaignId) {
        if (funding == null) {
            return Funding.UNKNOWN;
        }
        try {
            return funding.fundedAmount(campaignId) > 0 ? Funding.FUNDED : Funding.NOT_FUNDED;
        } catch (RuntimeException e) {
            log.warning("Unable to read funding of campaign " + campaignId + ": " + e.getClass().getSimpleName());
            return Funding.UNKNOWN;
        }
    }

    /**
     * Rule đổi ngân sách (trong transaction đã khoá campaign, sau khi aggregate đã nhận ngân sách mới):
     * <ol>
     *   <li>ngân sách mới ≥ tổng thù lao mọi lời mời ACCEPTED (kể cả KOC đã xong việc);</li>
     *   <li>giảm ngân sách khi Business đã nạp tiền → chặn (chỉ được tăng); không tra được → cũng chặn (fail closed);</li>
     *   <li>ngân sách thật sự đổi → huỷ mọi lời mời PENDING (tránh KOC nhận lời khi không đủ tiền). Trả về các lời
     *   mời vừa huỷ để báo KOC sau commit.</li>
     * </ol>
     */
    private List<Invitation> applyBudgetRules(Campaign campaign, BigDecimal oldBudget, BigDecimal newBudget,
                                              Funding pre) {
        List<Invitation> all = invitations.findByCampaignId(campaign.getId());
        if (newBudget != null) {
            long accepted = all.stream().filter(i -> i.getStatus() == InvitationStatus.ACCEPTED)
                    .mapToLong(Invitation::getOfferedFee).sum();
            if (newBudget.compareTo(BigDecimal.valueOf(accepted)) < 0) {
                throw new DomainRuleViolationException("Ngân sách mới nhỏ hơn tổng thù lao KOC đã nhận lời ("
                        + accepted + "đ)");
            }
        }
        if (isDecrease(oldBudget, newBudget)) {
            // Lần đọc trước transaction thấy không phải giảm (ngân sách vừa bị đổi song song) → tra lại ngay.
            Funding f = pre == null ? lookupFunding(campaign.getId()) : pre;
            if (f == Funding.FUNDED) {
                throw new DomainRuleViolationException(FUNDED_DECREASE_MESSAGE);
            }
            if (f != Funding.NOT_FUNDED) {
                throw new DomainRuleViolationException(FUNDING_UNKNOWN_MESSAGE);
            }
        }
        List<Invitation> revoked = new java.util.ArrayList<>();
        if (budgetChanged(oldBudget, newBudget)) {
            java.time.Instant now = clock.instant();
            for (Invitation inv : all) {
                if (inv.getStatus() == InvitationStatus.PENDING) {
                    inv.revoke(now);
                    invitations.save(inv);
                    revoked.add(inv);
                }
            }
        }
        return revoked;
    }

    private void notifyBudgetRevoked(Campaign campaign, List<Invitation> revoked) {
        revoked.forEach(inv -> RecruitmentService.notifyInvitationCancelled(notification, identity, campaign, inv,
                BUDGET_CHANGED_CANCEL_REASON));
    }

    @Override
    public List<BudgetChange> budgetHistory(Actor actor, UUID campaignId) {
        Campaign campaign = load(campaignId);
        if (!actor.isStaff()) {
            Access.requireOwner(actor, campaign);
        }
        return campaigns.findBudgetChanges(campaignId);
    }

    @Override
    public CampaignSummary summary(Actor actor) {
        Access.requireBusiness(actor);
        List<Campaign> all = campaigns.findByBusinessId(actor.businessProfileId());
        Map<String, Long> countsByStatus = all.stream()
                .collect(Collectors.groupingBy(c -> c.getStatus().code(), Collectors.counting()));
        BigDecimal activeBudget = all.stream()
                .filter(c -> c.getStatus() == CampaignStatus.READY_TO_RECRUIT || c.getStatus() == CampaignStatus.ACTIVE)
                .map(c -> c.getDetails().budget())
                .filter(Objects::nonNull)
                .reduce(BigDecimal.ZERO, BigDecimal::add);
        BigDecimal committedFee = all.stream()
                .filter(c -> c.getStatus() == CampaignStatus.ACTIVE)
                .map(c -> c.getDetails().budget())
                .filter(Objects::nonNull)
                .reduce(BigDecimal.ZERO, BigDecimal::add);
        return new CampaignSummary(countsByStatus, activeBudget, committedFee);
    }

    /** Campaign kết thúc → mọi workspace chuyển chỉ đọc (closed / cancelled). */
    private Campaign finish(Actor actor, UUID campaignId, boolean cancelled) {
        return tx.inTransaction(() -> {
            Campaign campaign = loadForUpdate(campaignId);
            Access.requireOwner(actor, campaign);
            // Khoá từng workspace (KOC nộp bài cũng khoá workspace) rồi mới đếm task chờ duyệt.
            List<Workspace> list = workspaces.findByCampaignId(campaignId).stream()
                    .map(w -> workspaces.findByIdForUpdate(w.getId()).orElse(w))
                    .toList();
            if (cancelled) {
                campaign.cancel();
            } else {
                if (campaign.getStatus() == CampaignStatus.ACTIVE) { // sai trạng thái thì để complete() báo lỗi gốc
                    requireReadyToComplete(campaign, list);
                }
                campaign.complete(clock.instant());
            }
            for (Workspace workspace : list) {
                workspace.close(cancelled);
                workspaces.save(workspace);
            }
            return campaigns.save(campaign);
        });
    }

    /**
     * Không kết thúc campaign khi còn task KOC đã nộp chờ duyệt (ở bất kỳ workspace nào): Business phải duyệt hoặc yêu
     * cầu sửa trước, nếu không task kẹt SUBMITTED mãi trên workspace đã đóng và KOC mất phần đã làm.
     */
    /**
     * Thêm: workspace chưa huỷ có nhiệm vụ mà tổng tỷ lệ ≠ 100% thì không kết thúc — sau COMPLETED không đổi tỷ lệ
     * được nữa nên workspace đó không bao giờ chốt điểm được (payment-service giữ tiền). Dữ liệu cũ giá cố định chưa
     * nhiệm vụ nào có tỷ lệ thì bỏ qua (chốt như trước). Kiểm cùng lúc, báo gộp các lý do.
     */
    private void requireReadyToComplete(Campaign campaign, List<Workspace> list) {
        if (tasks == null || list.isEmpty()) {
            return;
        }
        List<Task> all = tasks.findByWorkspaceIds(list.stream().map(Workspace::getId).toList());
        long submitted = all.stream().filter(t -> t.getStatus() == TaskStatus.SUBMITTED).count();
        boolean weighted = campaign.getDetails().paymentModel() == PaymentModel.TASK_WEIGHTED;
        Map<UUID, List<Task>> byWorkspace = all.stream().collect(Collectors.groupingBy(Task::getWorkspaceId));
        long badWeight = list.stream()
                .filter(w -> w.getStatus() != WorkspaceStatus.CANCELLED && !w.isScoresFinalized())
                .map(w -> byWorkspace.getOrDefault(w.getId(), List.of()))
                .filter(ts -> !ts.isEmpty())
                .filter(ts -> weighted || ts.stream().anyMatch(t -> t.getWeightPercent() != null))
                .filter(ts -> ts.stream().anyMatch(t -> t.getWeightPercent() == null)
                        || ts.stream().map(Task::getWeightPercent).reduce(BigDecimal.ZERO, BigDecimal::add)
                        .compareTo(Task.FULL_WEIGHT) != 0)
                .count();
        List<String> reasons = new java.util.ArrayList<>();
        if (submitted > 0) {
            reasons.add("Còn " + submitted + " nhiệm vụ đã nộp chờ duyệt — duyệt hoặc yêu cầu sửa trước khi kết thúc");
        }
        if (badWeight > 0) {
            reasons.add("Còn " + badWeight + " workspace có tổng tỷ lệ nhiệm vụ chưa đúng 100%");
        }
        if (!reasons.isEmpty()) {
            throw new DomainRuleViolationException(String.join("; ", reasons));
        }
    }

    private Campaign mutate(Actor actor, UUID campaignId, Consumer<Campaign> change) {
        return tx.inTransaction(() -> {
            Campaign campaign = loadForUpdate(campaignId);
            Access.requireOwner(actor, campaign);
            change.accept(campaign);
            return campaigns.save(campaign);
        });
    }

    private Campaign load(UUID id) {
        return campaigns.findById(id).orElseThrow(() -> new NotFoundException("Campaign", id));
    }

    private Campaign loadForUpdate(UUID id) {
        return campaigns.findByIdForUpdate(id).orElseThrow(() -> new NotFoundException("Campaign", id));
    }
}