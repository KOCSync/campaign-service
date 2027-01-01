package com.coreflows.campaign.infra.persistence;

import com.coreflows.campaign.core.application.port.in.PageQuery;
import com.coreflows.campaign.core.application.port.in.PageResult;
import com.coreflows.campaign.core.application.port.out.Repositories.InvitationRepositoryPort;
import com.coreflows.campaign.core.application.port.out.Repositories.MessageRepositoryPort;
import com.coreflows.campaign.core.application.port.out.Repositories.TaskRepositoryPort;
import com.coreflows.campaign.core.application.port.out.Repositories.WorkspaceRepositoryPort;
import com.coreflows.campaign.core.domain.exception.ConflictException;
import com.coreflows.campaign.core.domain.model.Agreement;
import com.coreflows.campaign.core.domain.model.AgreementStatus;
import com.coreflows.campaign.core.domain.model.Invitation;
import com.coreflows.campaign.core.domain.model.InvitationStatus;
import com.coreflows.campaign.core.domain.model.Message;
import com.coreflows.campaign.core.domain.model.Task;
import com.coreflows.campaign.core.domain.model.TaskStatus;
import com.coreflows.campaign.core.domain.model.Workspace;
import com.coreflows.campaign.core.domain.model.WorkspaceStatus;
import com.coreflows.campaign.infra.persistence.JpaRepositories.AgreementJpaRepository;
import com.coreflows.campaign.infra.persistence.JpaRepositories.InvitationJpaRepository;
import com.coreflows.campaign.infra.persistence.JpaRepositories.MessageJpaRepository;
import com.coreflows.campaign.infra.persistence.JpaRepositories.TaskJpaRepository;
import com.coreflows.campaign.infra.persistence.JpaRepositories.WorkspaceJpaRepository;
import com.coreflows.campaign.infra.persistence.entity.CollaborationEntities.AgreementJpaEntity;
import com.coreflows.campaign.infra.persistence.entity.CollaborationEntities.InvitationJpaEntity;
import com.coreflows.campaign.infra.persistence.entity.CollaborationEntities.MessageJpaEntity;
import com.coreflows.campaign.infra.persistence.entity.CollaborationEntities.TaskJpaEntity;
import com.coreflows.campaign.infra.persistence.entity.CollaborationEntities.WorkspaceJpaEntity;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Sort;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;

/** Adapter cho invitations, workspaces (+ agreements), tasks, message_logs. */
final class CollaborationPersistenceAdapters {

    private CollaborationPersistenceAdapters() {
    }

    @Component
    @Transactional(readOnly = true)
    static class InvitationAdapter implements InvitationRepositoryPort {

        private static final List<String> OPEN = List.of(InvitationStatus.PENDING.code(),
                InvitationStatus.ACCEPTED.code());

        private final InvitationJpaRepository repository;

        InvitationAdapter(InvitationJpaRepository repository) {
            this.repository = repository;
        }

        @Override
        public Optional<Invitation> findById(UUID id) {
            return repository.findById(id).map(InvitationAdapter::toDomain);
        }

        @Override
        public List<Invitation> findByCampaignId(UUID campaignId) {
            return repository.findByCampaignIdOrderBySentAtDesc(campaignId).stream()
                    .map(InvitationAdapter::toDomain).toList();
        }

        @Override
        public PageResult<Invitation> findByKocId(UUID kocId, InvitationStatus status, PageQuery page) {
            Pageable pageable = PageRequest.of(page.page(), page.size(), Sort.by(Sort.Direction.DESC, "sentAt"));
            Page<InvitationJpaEntity> result = status == null
                    ? repository.findByKocId(kocId, pageable)
                    : repository.findByKocIdAndStatus(kocId, status.code(), pageable);
            return new PageResult<>(result.map(InvitationAdapter::toDomain).getContent(), page.page(), page.size(),
                    result.getTotalElements());
        }

        @Override
        public long countByCampaignIdAndStatus(UUID campaignId, InvitationStatus status) {
            return repository.countByCampaignIdAndStatus(campaignId, status.code());
        }

        @Override
        public Map<UUID, Long> countAcceptedByCampaignIds(Collection<UUID> campaignIds) {
            String status = InvitationStatus.ACCEPTED.code();
            return repository.countByCampaignIdsAndStatus(campaignIds, status).stream()
                    .collect(Collectors.toMap(
                            row -> (UUID) row[0],
                            row -> (Long) row[1]));
        }

        @Override
        public boolean existsOpen(UUID campaignId, UUID kocId) {
            return repository.existsByCampaignIdAndKocIdAndStatusIn(campaignId, kocId, OPEN);
        }

        @Override
        public List<Invitation> findPendingWithDeadlineBefore(Instant now) {
            return repository.findByStatusAndResponseDeadlineLessThanEqual(InvitationStatus.PENDING.code(), now)
                    .stream().map(InvitationAdapter::toDomain).toList();
        }

        @Override
        @Transactional
        public Invitation save(Invitation invitation) {
            InvitationJpaEntity e = repository.findById(invitation.getId()).orElseGet(() -> {
                InvitationJpaEntity created = new InvitationJpaEntity(invitation.getId(),
                        invitation.getCampaignId(), invitation.getKocId(), invitation.getOfferedFee());
                created.setSentAt(invitation.getSentAt());
                return created;
            });
            e.setOfferedFee(invitation.getOfferedFee());
            e.setStatus(invitation.getStatus().code());
            e.setResponseDeadline(invitation.getResponseDeadline());
            e.setRespondedAt(invitation.getRespondedAt());
            try {
                return toDomain(repository.saveAndFlush(e));
            } catch (DataIntegrityViolationException ex) {
                // race giữa existsOpen và insert — unique index uk_invitations_open_campaign_koc chặn lại
                if (ex.getMessage() != null && ex.getMessage().contains("uk_invitations_open_campaign_koc")) {
                    throw new ConflictException("KOC already has an open invitation for this campaign");
                }
                throw ex;
            }
        }

        private static Invitation toDomain(InvitationJpaEntity e) {
            return Invitation.restore(e.getId(), e.getCampaignId(), e.getKocId(), e.getOfferedFee(),
                    InvitationStatus.fromCode(e.getStatus()), e.getSentAt(), e.getResponseDeadline(),
                    e.getRespondedAt(), e.toAuditInfo());
        }
    }

    @Component
    @Transactional(readOnly = true)
    static class WorkspaceAdapter implements WorkspaceRepositoryPort {

        private final WorkspaceJpaRepository workspaces;
        private final AgreementJpaRepository agreements;

        WorkspaceAdapter(WorkspaceJpaRepository workspaces, AgreementJpaRepository agreements) {
            this.workspaces = workspaces;
            this.agreements = agreements;
        }

        @Override
        public Optional<Workspace> findById(UUID id) {
            return workspaces.findById(id).map(this::toDomain);
        }

        @Override
        public Optional<Workspace> findByIdForUpdate(UUID id) {
            return workspaces.findByIdForUpdate(id).map(this::toDomain);
        }

        @Override
        public List<Workspace> findByCampaignId(UUID campaignId) {
            return workspaces.findByCampaignId(campaignId).stream().map(this::toDomain).toList();
        }

        @Override
        public List<Workspace> findByInvitationIds(Collection<UUID> invitationIds) {
            if (invitationIds.isEmpty()) return List.of();
            return workspaces.findByInvitationIdIn(invitationIds).stream().map(this::toDomain).toList();
        }

        @Override
        public List<Workspace> findAll() {
            return workspaces.findAll().stream().map(this::toDomain).toList();
        }

        @Override
        public boolean existsConfirmedAgreementForCampaign(UUID campaignId) {
            return agreements.existsConfirmedForCampaign(campaignId);
        }

        @Override
        @Transactional
        public Workspace save(Workspace workspace) {
            WorkspaceJpaEntity e = workspaces.findById(workspace.getId())
                    .orElseGet(() -> new WorkspaceJpaEntity(workspace.getId(), workspace.getInvitationId()));
            e.setStatus(workspace.getStatus().code());
            e.setScoresFinalizedAt(workspace.getScoresFinalizedAt());
            workspaces.save(e);

            Map<UUID, AgreementJpaEntity> existing = agreements.findByWorkspaceIdOrderByCreatedAt(workspace.getId())
                    .stream().collect(Collectors.toMap(AgreementJpaEntity::getId, Function.identity()));
            // Cập nhật bản cũ (vd → superseded) và flush TRƯỚC khi insert bản mới, vì unique index
            // uk_collaboration_agreements_current chỉ cho 1 bản pending/confirmed mỗi workspace
            // (Hibernate mặc định flush insert trước update).
            List<Agreement> fresh = workspace.getAgreements().stream()
                    .filter(a -> !existing.containsKey(a.id())).toList();
            for (Agreement a : workspace.getAgreements()) {
                AgreementJpaEntity row = existing.get(a.id());
                if (row != null) {
                    row.setStatus(a.status().code());
                    row.setConfirmedAt(a.confirmedAt());
                }
            }
            agreements.flush();
            for (Agreement a : fresh) {
                AgreementJpaEntity row = new AgreementJpaEntity(a.id(), workspace.getId(), a.termsVersion());
                row.setStatus(a.status().code());
                row.setConfirmedAt(a.confirmedAt());
                agreements.save(row);
            }
            agreements.flush();
            return findById(workspace.getId()).orElseThrow();
        }

        private Workspace toDomain(WorkspaceJpaEntity e) {
            List<Agreement> list = agreements.findByWorkspaceIdOrderByCreatedAt(e.getId()).stream()
                    .map(a -> new Agreement(a.getId(), a.getTermsVersion(), AgreementStatus.fromCode(a.getStatus()),
                            a.getConfirmedAt(), a.toAuditInfo()))
                    .toList();
            return Workspace.restore(e.getId(), e.getInvitationId(), WorkspaceStatus.fromCode(e.getStatus()), list,
                    e.getScoresFinalizedAt(), e.toAuditInfo());
        }
    }

    @Component
    @Transactional(readOnly = true)
    static class TaskAdapter implements TaskRepositoryPort {

        /** Ứng viên quá hạn: task chưa nộp (SUBMITTED đang chờ duyệt thì không quá hạn). */
        private static final List<String> NOT_SUBMITTED = List.of(TaskStatus.PENDING.code(),
                TaskStatus.IN_PROGRESS.code());

        private final TaskJpaRepository repository;

        TaskAdapter(TaskJpaRepository repository) {
            this.repository = repository;
        }

        @Override
        public Optional<Task> findById(UUID id) {
            return repository.findById(id).map(TaskAdapter::toDomain);
        }

        @Override
        public Optional<Task> findByIdForUpdate(UUID id) {
            return repository.findByIdForUpdate(id).map(TaskAdapter::toDomain);
        }

        @Override
        public List<Task> findByWorkspaceId(UUID workspaceId) {
            return repository.findByWorkspaceIdOrderByCreatedAt(workspaceId).stream().map(TaskAdapter::toDomain)
                    .toList();
        }

        @Override
        public List<Task> findByWorkspaceIdForUpdate(UUID workspaceId) {
            return repository.findByWorkspaceIdForUpdate(workspaceId).stream().map(TaskAdapter::toDomain).toList();
        }

        @Override
        public List<Task> findOverdueCandidates(Instant now) {
            return repository.findByStatusInAndDeadlineBefore(NOT_SUBMITTED, now).stream().map(TaskAdapter::toDomain)
                    .toList();
        }

        @Override
        public PageResult<Task> findByKocId(UUID kocId, PageQuery page) {
            Page<TaskJpaEntity> result = repository.findByKocId(kocId,
                    PageRequest.of(page.page(), page.size(), Sort.by(Sort.Direction.DESC, "createdAt")));
            return new PageResult<>(result.map(TaskAdapter::toDomain).getContent(), page.page(), page.size(),
                    result.getTotalElements());
        }

        @Override
        public List<Task> findByWorkspaceIds(List<UUID> workspaceIds) {
            return repository.findByWorkspaceIdIn(workspaceIds).stream().map(TaskAdapter::toDomain).toList();
        }

        @Override
        @Transactional
        public Task save(Task task) {
            TaskJpaEntity e = repository.findById(task.getId())
                    .orElseGet(() -> new TaskJpaEntity(task.getId(), task.getWorkspaceId()));
            e.setTitle(task.getTitle());
            e.setDescription(task.getDescription());
            e.setDeadline(task.getDeadline());
            e.setStatus(task.getStatus().code());
            e.setWeightPercent(task.getWeightPercent());
            e.setScore(task.getScore());
            e.setKpiTargetViews(task.getKpiTargetViews());
            e.setKpiTargetLikes(task.getKpiTargetLikes());
            e.setKpiActualViews(task.getKpiActualViews());
            e.setKpiActualLikes(task.getKpiActualLikes());
            e.setKpiMeasuredAt(task.getKpiMeasuredAt());
            e.setAchievedPercent(task.getAchievedPercent());
            e.setAchievedPercentOverridden(task.isAchievedPercentOverridden());
            e.setAchievedPercentReason(task.getAchievedPercentReason());
            e.setStatusBeforeOverdue(task.getStatusBeforeOverdue() == null ? null : task.getStatusBeforeOverdue().code());
            return toDomain(repository.saveAndFlush(e));
        }

        @Override
        @Transactional
        public void delete(UUID id) {
            repository.deleteById(id);
            repository.flush();
        }

        private static Task toDomain(TaskJpaEntity e) {
            return Task.restore(e.getId(), e.getWorkspaceId(), e.getTitle(), e.getDescription(), e.getDeadline(),
                    TaskStatus.fromCode(e.getStatus()),
                    e.getStatusBeforeOverdue() == null ? null : TaskStatus.fromCode(e.getStatusBeforeOverdue()),
                    e.getWeightPercent(), e.getScore(),
                    new Task.Kpi(e.getKpiTargetViews(), e.getKpiTargetLikes(), e.getKpiActualViews(),
                            e.getKpiActualLikes(), e.getKpiMeasuredAt(), e.getAchievedPercent(),
                            Boolean.TRUE.equals(e.getAchievedPercentOverridden()), e.getAchievedPercentReason()),
                    e.toAuditInfo());
        }
    }

    @Component
    @Transactional(readOnly = true)
    static class MessageAdapter implements MessageRepositoryPort {

        private final MessageJpaRepository repository;

        MessageAdapter(MessageJpaRepository repository) {
            this.repository = repository;
        }

        @Override
        public PageResult<Message> findByWorkspaceId(UUID workspaceId, PageQuery page) {
            Page<MessageJpaEntity> result = repository.findByWorkspaceId(workspaceId,
                    PageRequest.of(page.page(), page.size(), Sort.by(Sort.Direction.ASC, "sentAt")));
            return new PageResult<>(result.map(MessageAdapter::toDomain).getContent(), page.page(), page.size(),
                    result.getTotalElements());
        }

        @Override
        public List<Message> findUnnotifiedByWorkspaceIds(List<UUID> workspaceIds) {
            if (workspaceIds.isEmpty()) return List.of();
            return repository.findByNotifiedAtIsNullAndWorkspaceIdIn(workspaceIds).stream()
                    .map(MessageAdapter::toDomain).toList();
        }

        @Override
        @Transactional
        public Message save(Message message) {
            MessageJpaEntity e = repository.findById(message.id()).orElseGet(() ->
                    new MessageJpaEntity(message.id(), message.workspaceId(),
                            message.senderId(), message.message(), message.sentAt()));
            e.setNotifiedAt(message.notifiedAt());
            return toDomain(repository.saveAndFlush(e));
        }

        private static Message toDomain(MessageJpaEntity e) {
            return new Message(e.getId(), e.getWorkspaceId(), e.getSenderId(), e.getMessage(), e.getSentAt(),
                    e.toAuditInfo(), e.getNotifiedAt());
        }
    }
}
