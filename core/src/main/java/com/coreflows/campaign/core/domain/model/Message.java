package com.coreflows.campaign.core.domain.model;

import com.coreflows.campaign.core.domain.exception.DomainRuleViolationException;

import java.time.Instant;
import java.util.UUID;

/** Tin nhắn trong workspace (message_logs) — lưu vĩnh viễn, không sửa/xoá (BR-3.4). */
public record Message(UUID id, UUID workspaceId, UUID senderId, String message, Instant sentAt,
                      AuditInfo audit, Instant notifiedAt) {

    public static Message send(UUID workspaceId, UUID senderId, String message, Instant now) {
        if (message == null || message.isBlank()) {
            throw new DomainRuleViolationException("Message must not be empty");
        }
        return new Message(UUID.randomUUID(), workspaceId, senderId, message, now, null, null);
    }

    public Message markNotified(Instant now) {
        return new Message(id, workspaceId, senderId, message, sentAt, audit, now);
    }
}
