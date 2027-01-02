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
        requireMaxBudget(details == null ? null : details.budget());
        return mutate(actor, campaignId, c -> c.updateDetails(details));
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
        return tx.inTransaction(() -> {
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
                inv.cancel();
                invitations.save(inv);
            }
            for (Workspace workspace : workspaces.findByCampaignId(campaignId)) {
                workspace.close(true);
                workspaces.save(workspace);
            }
            return campaigns.save(campaign);
        });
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
        return tx.inTransaction(() -> {
            Campaign campaign = loadForUpdate(campaignId);
            Access.requireOwner(actor, campaign);
            requireMaxBudget(newBudget);
            BudgetChange change = campaign.changeBudget(newBudget, reason);
            campaigns.save(campaign);
            return campaigns.saveBudgetChange(change);
        });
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
                campaign.complete();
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