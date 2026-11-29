package com.coreflows.campaign.infra.persistence;

import com.coreflows.campaign.core.application.port.out.StatsQueryPort;
import com.coreflows.campaign.core.domain.model.CampaignStatus;
import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceContext;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

/** JPQL chỉ đọc cho StatsQueryPort (campaigns ← invitations ← workspaces ← tasks, campaign_koc_scores). */
@Component
@Transactional(readOnly = true)
public class StatsQueryAdapter implements StatsQueryPort {

    @PersistenceContext
    private EntityManager em;

    @Override
    public List<CampaignRow> campaignsOfBusiness(UUID businessId) {
        return em.createQuery("""
                        select c.id, c.name, c.status, c.budget, c.createdAt, c.startDate, c.endDate
                        from CampaignJpaEntity c where c.businessId = :b order by c.createdAt
                        """, Object[].class)
                .setParameter("b", businessId).getResultList().stream()
                .map(r -> new CampaignRow((UUID) r[0], (String) r[1], CampaignStatus.fromCode((String) r[2]),
                        (BigDecimal) r[3], (Instant) r[4], (LocalDate) r[5], (LocalDate) r[6]))
                .toList();
    }

    @Override
    public List<TaskRow> tasksOfBusiness(UUID businessId) {
        return em.createQuery("""
                        select t.id, i.campaignId, i.kocId
                        from TaskJpaEntity t, WorkspaceJpaEntity w, InvitationJpaEntity i, CampaignJpaEntity c
                        where w.id = t.workspaceId and i.id = w.invitationId and c.id = i.campaignId
                          and c.businessId = :b
                        """, Object[].class)
                .setParameter("b", businessId).getResultList().stream()
                .map(r -> new TaskRow((UUID) r[0], (UUID) r[1], (UUID) r[2]))
                .toList();
    }

    @Override
    public List<StatsQueryPort.InvitationRow> invitationsOfBusiness(UUID businessId) {
        return em.createQuery("""
                        select i.id, i.campaignId, i.kocId
                        from InvitationJpaEntity i, CampaignJpaEntity c
                        where c.id = i.campaignId and c.businessId = :b
                        """, Object[].class)
                .setParameter("b", businessId).getResultList().stream()
                .map(r -> new StatsQueryPort.InvitationRow((UUID) r[0], (UUID) r[1], (UUID) r[2]))
                .toList();
    }

    @Override
    public List<JoinedRow> campaignsJoinedByKoc(UUID kocId) {
        return em.createQuery("""
                        select c.id, c.name, c.status, c.endDate, w.createdAt
                        from WorkspaceJpaEntity w, InvitationJpaEntity i, CampaignJpaEntity c
                        where i.id = w.invitationId and c.id = i.campaignId and i.kocId = :k
                        order by w.createdAt
                        """, Object[].class)
                .setParameter("k", kocId).getResultList().stream()
                .map(r -> new JoinedRow((UUID) r[0], (String) r[1], CampaignStatus.fromCode((String) r[2]),
                        (LocalDate) r[3], (Instant) r[4]))
                .toList();
    }

    @Override
    public List<ScoreRow> scoresOfKoc(UUID kocId) {
        return em.createQuery("""
                        select s.campaignId, s.score, s.computedAt from CampaignKocScoreJpaEntity s where s.kocId = :k
                        """, Object[].class)
                .setParameter("k", kocId).getResultList().stream()
                .map(r -> new ScoreRow((UUID) r[0], (BigDecimal) r[1], (Instant) r[2]))
                .toList();
    }
}
