package com.coreflows.campaign.infra.persistence.entity;

import com.coreflows.campaign.core.domain.model.AuditInfo;
import jakarta.persistence.Column;
import jakarta.persistence.EntityListeners;
import jakarta.persistence.MappedSuperclass;
import lombok.Getter;
import org.springframework.data.annotation.CreatedBy;
import org.springframework.data.annotation.CreatedDate;
import org.springframework.data.annotation.LastModifiedBy;
import org.springframework.data.annotation.LastModifiedDate;
import org.springframework.data.jpa.domain.support.AuditingEntityListener;

import java.time.Instant;
import java.util.UUID;

/**
 * 4 cột base của mọi bảng. JPA auditing tự điền: insert → cả 4, update → updated_at/updated_by.
 * Adapter luôn sửa trên entity đang managed (load rồi copy field) nên created_* không bao giờ bị ghi đè.
 */
@Getter
@MappedSuperclass
@EntityListeners(AuditingEntityListener.class)
public abstract class AuditableJpaEntity {

    @CreatedDate
    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    @CreatedBy
    @Column(name = "created_by", updatable = false)
    private UUID createdBy;

    @LastModifiedDate
    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    @LastModifiedBy
    @Column(name = "updated_by")
    private UUID updatedBy;

    public AuditInfo toAuditInfo() {
        return new AuditInfo(createdAt, createdBy, updatedAt, updatedBy);
    }
}
