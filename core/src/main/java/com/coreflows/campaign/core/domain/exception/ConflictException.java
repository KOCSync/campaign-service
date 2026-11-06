package com.coreflows.campaign.core.domain.exception;

/** Xung đột với dữ liệu hiện có — hết slot KOC, lời mời trùng (409). */
public class ConflictException extends DomainException {

    public ConflictException(String message) {
        super(message);
    }
}
