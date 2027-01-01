package com.coreflows.campaign.core.application.port.out;

import com.coreflows.campaign.core.application.port.in.PageQuery;
import com.coreflows.campaign.core.application.port.in.PageResult;
import com.coreflows.campaign.core.domain.model.Campaign;
import com.coreflows.campaign.core.domain.model.CampaignChildren.BudgetChange;
import com.coreflows.campaign.core.domain.model.CampaignStatus;
import com.coreflows.campaign.core.domain.model.Invitation;
import com.coreflows.campaign.core.domain.model.InvitationStatus;
import com.coreflows.campaign.core.domain.model.Message;
import com.coreflows.campaign.core.domain.model.Task;
import com.coreflows.campaign.core.domain.model.Workspace;

import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

/** Outbound port cho persistence — infra implement bằng JPA/PostgreSQL. */
public final class Repositories {

    private Repositories() {
    }

    public interface CampaignRepositoryPort {

        Optional<Campaign> findById(UUID id);

        /** Khoá row campaign tới hết transaction — dùng khi đếm slot KOC (BR-2.5). */
        Optional<Campaign> findByIdForUpdate(UUID id);

        PageResult<Campaign> search(UUID businessId, CampaignStatus status, PageQuery page);

        /** Tất cả campaign của một business, không phân trang — dùng cho summary và overdue. */
        List<Campaign> findByBusinessId(UUID businessId);

        Campaign save(Campaign campaign);

        BudgetChange saveBudgetChange(BudgetChange change);

        boolean existsByCode(String code);

        List<BudgetChange> findBudgetChanges(UUID campaignId);
    }

    public interface InvitationRepositoryPort {

        Optional<Invitation> findById(UUID id);

        List<Invitation> findByCampaignId(UUID campaignId);

        PageResult<Invitation> findByKocId(UUID kocId, InvitationStatus status, PageQuery page);

        long countByCampaignIdAndStatus(UUID campaignId, InvitationStatus status);

        /** Bulk count của nhiều campaign — dùng cho list CampaignResponse (tránh N+1). */
        Map<UUID, Long> countAcceptedByCampaignIds(Collection<UUID> campaignIds);

        /** Có lời mời pending/accepted cho cặp campaign + KOC chưa. */
        boolean existsOpen(UUID campaignId, UUID kocId);

        List<Invitation> findPendingWithDeadlineBefore(Instant now);

        Invitation save(Invitation invitation);
    }

    public interface WorkspaceRepositoryPort {

        Optional<Workspace> findById(UUID id);

        /** Khoá dòng workspace trong transaction hiện tại — kiểm tổng tỷ lệ task không bị ghi đè song song. */
        default Optional<Workspace> findByIdForUpdate(UUID id) { return findById(id); }

        List<Workspace> findByCampaignId(UUID campaignId);

        /** Tất cả workspace — dùng cho staff khi list overdue tasks (FC7). */
        List<Workspace> findAll();

        /** Campaign đã có ít nhất 1 KOC xác nhận điều khoản chưa (BR-10.1). */
        boolean existsConfirmedAgreementForCampaign(UUID campaignId);

        /** FE cần workspaceId + agreementStatus trong danh sách lời mời (K-04 workspace). */
        List<Workspace> findByInvitationIds(Collection<UUID> invitationIds);

        Workspace save(Workspace workspace);
    }

    public interface TaskRepositoryPort {
        default Optional<Task> findByIdForUpdate(UUID id) { return findById(id); }

        Optional<Task> findById(UUID id);

        List<Task> findByWorkspaceId(UUID workspaceId);

        /** Khoá mọi task của workspace (thứ tự cố định) — khoá task trước workspace như scoreTask / recordKpiResult. */
        default List<Task> findByWorkspaceIdForUpdate(UUID workspaceId) { return findByWorkspaceId(workspaceId); }

        List<Task> findOverdueCandidates(Instant now);

        PageResult<Task> findByKocId(UUID kocId, PageQuery page);

        List<Task> findByWorkspaceIds(List<UUID> workspaceIds);

        Task save(Task task);

        void delete(UUID id);
    }

    public interface MessageRepositoryPort {

        PageResult<Message> findByWorkspaceId(UUID workspaceId, PageQuery page);

        List<Message> findUnnotifiedByWorkspaceIds(List<UUID> workspaceIds);

        Message save(Message message);
    }
}
