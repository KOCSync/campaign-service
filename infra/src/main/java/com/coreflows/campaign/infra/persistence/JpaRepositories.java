package com.coreflows.campaign.infra.persistence;

import com.coreflows.campaign.infra.persistence.entity.CampaignEntities.BudgetChangeJpaEntity;
import com.coreflows.campaign.infra.persistence.entity.CampaignEntities.CampaignJpaEntity;
import com.coreflows.campaign.infra.persistence.entity.CampaignEntities.ContentFormatJpaEntity;
import com.coreflows.campaign.infra.persistence.entity.CampaignEntities.KpiJpaEntity;
import com.coreflows.campaign.infra.persistence.entity.CampaignEntities.MilestoneJpaEntity;
import com.coreflows.campaign.infra.persistence.entity.CampaignEntities.RequirementJpaEntity;
import com.coreflows.campaign.infra.persistence.entity.CollaborationEntities.AgreementJpaEntity;
import com.coreflows.campaign.infra.persistence.entity.CollaborationEntities.InvitationJpaEntity;
import com.coreflows.campaign.infra.persistence.entity.CollaborationEntities.MessageJpaEntity;
import com.coreflows.campaign.infra.persistence.entity.CollaborationEntities.TaskJpaEntity;
import com.coreflows.campaign.infra.persistence.entity.CollaborationEntities.WorkspaceJpaEntity;
import jakarta.persistence.LockModeType;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.JpaSpecificationExecutor;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

/** Spring Data repository — chỉ dùng trong package persistence (adapter map sang domain). */
final class JpaRepositories {

    private JpaRepositories() {
    }

    interface CampaignJpaRepository extends JpaRepository<CampaignJpaEntity, UUID>,
            JpaSpecificationExecutor<CampaignJpaEntity> {

        @Lock(LockModeType.PESSIMISTIC_WRITE)
        @Query("select c from CampaignJpaEntity c where c.id = :id")
        Optional<CampaignJpaEntity> findByIdForUpdate(@Param("id") UUID id);

        List<CampaignJpaEntity> findByBusinessId(UUID businessId);

        boolean existsByCode(String code);
    }
    interface RequirementJpaRepository extends JpaRepository<RequirementJpaEntity, UUID> {

        Optional<RequirementJpaEntity> findByCampaignId(UUID campaignId);
    }

    interface ContentFormatJpaRepository extends JpaRepository<ContentFormatJpaEntity, UUID> {

        List<ContentFormatJpaEntity> findByCampaignIdOrderByCreatedAt(UUID campaignId);
    }

    interface KpiJpaRepository extends JpaRepository<KpiJpaEntity, UUID> {

        List<KpiJpaEntity> findByCampaignIdOrderByCreatedAt(UUID campaignId);
    }

    interface MilestoneJpaRepository extends JpaRepository<MilestoneJpaEntity, UUID> {

        List<MilestoneJpaEntity> findByCampaignIdOrderByDueDateAscCreatedAtAsc(UUID campaignId);
    }

    interface BudgetChangeJpaRepository extends JpaRepository<BudgetChangeJpaEntity, UUID> {

        List<BudgetChangeJpaEntity> findByCampaignIdOrderByCreatedAt(UUID campaignId);
    }

    interface InvitationJpaRepository extends JpaRepository<InvitationJpaEntity, UUID> {

        List<InvitationJpaEntity> findByCampaignIdOrderBySentAtDesc(UUID campaignId);

        Page<InvitationJpaEntity> findByKocId(UUID kocId, Pageable pageable);

        Page<InvitationJpaEntity> findByKocIdAndStatus(UUID kocId, String status, Pageable pageable);

        long countByCampaignIdAndStatus(UUID campaignId, String status);

        @Query("""
                select i.campaignId, count(i) from InvitationJpaEntity i
                where i.campaignId in :ids and i.status = :status
                group by i.campaignId
                """)
        List<Object[]> countByCampaignIdsAndStatus(@Param("ids") Collection<UUID> ids,
                                                     @Param("status") String status);

        boolean existsByCampaignIdAndKocIdAndStatusIn(UUID campaignId, UUID kocId, Collection<String> statuses);

        List<InvitationJpaEntity> findByStatusAndResponseDeadlineLessThanEqual(String status, Instant deadline);
    }

    interface WorkspaceJpaRepository extends JpaRepository<WorkspaceJpaEntity, UUID> {

        @Lock(LockModeType.PESSIMISTIC_WRITE)
        @Query("select w from WorkspaceJpaEntity w where w.id = :id")
        Optional<WorkspaceJpaEntity> findByIdForUpdate(@Param("id") UUID id);

        @Query("""
                select w from WorkspaceJpaEntity w
                where w.invitationId in (select i.id from InvitationJpaEntity i where i.campaignId = :campaignId)
                """)
        List<WorkspaceJpaEntity> findByCampaignId(@Param("campaignId") UUID campaignId);

        List<WorkspaceJpaEntity> findByInvitationIdIn(Collection<UUID> invitationIds);
    }

    interface AgreementJpaRepository extends JpaRepository<AgreementJpaEntity, UUID> {

        List<AgreementJpaEntity> findByWorkspaceIdOrderByCreatedAt(UUID workspaceId);

        @Query("""
                select count(a) > 0 from AgreementJpaEntity a
                where a.status = 'confirmed' and a.workspaceId in (
                    select w.id from WorkspaceJpaEntity w where w.invitationId in (
                        select i.id from InvitationJpaEntity i where i.campaignId = :campaignId))
                """)
        boolean existsConfirmedForCampaign(@Param("campaignId") UUID campaignId);
    }

    interface TaskJpaRepository extends JpaRepository<TaskJpaEntity, UUID> {

        @Lock(LockModeType.PESSIMISTIC_WRITE)
        @Query("select t from TaskJpaEntity t where t.id = :id")
        Optional<TaskJpaEntity> findByIdForUpdate(@Param("id") UUID id);

        List<TaskJpaEntity> findByWorkspaceIdOrderByCreatedAt(UUID workspaceId);

        @Lock(LockModeType.PESSIMISTIC_WRITE)
        @Query("select t from TaskJpaEntity t where t.workspaceId = :workspaceId order by t.id")
        List<TaskJpaEntity> findByWorkspaceIdForUpdate(@Param("workspaceId") UUID workspaceId);

        @Lock(LockModeType.PESSIMISTIC_WRITE)
        List<TaskJpaEntity> findByStatusInAndDeadlineBefore(Collection<String> statuses, Instant now);

        @Query("""
                select t from TaskJpaEntity t
                where t.workspaceId in (
                    select w.id from WorkspaceJpaEntity w where w.invitationId in (
                        select i.id from InvitationJpaEntity i
                        where i.kocId = :kocId and i.status = 'accepted'))
                """)
        Page<TaskJpaEntity> findByKocId(@Param("kocId") UUID kocId, Pageable pageable);

        List<TaskJpaEntity> findByWorkspaceIdIn(List<UUID> workspaceIds);
    }

    interface MessageJpaRepository extends JpaRepository<MessageJpaEntity, UUID> {

        Page<MessageJpaEntity> findByWorkspaceId(UUID workspaceId, Pageable pageable);

        List<MessageJpaEntity> findByNotifiedAtIsNullAndWorkspaceIdIn(List<UUID> workspaceIds);
    }
}
