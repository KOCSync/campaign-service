package com.coreflows.campaign.core.domain.model;

import java.time.Instant;
import java.util.UUID;

/**
 * 4 cột base của mọi bảng: created_at/created_by/updated_at/updated_by.
 * Persistence (JPA auditing) điền giá trị thật lúc lưu; *_by = user id trong JWT, null = hệ thống (job).
 * Object con mới tạo trong domain (chưa lưu) có audit = null.
 */
public record AuditInfo(Instant createdAt, UUID createdBy, Instant updatedAt, UUID updatedBy) {
}
