package com.coreflows.campaign.core.domain.exception;

/** Vi phạm rule nghiệp vụ / chuyển trạng thái không hợp lệ (422). */
public class DomainRuleViolationException extends DomainException {

    public DomainRuleViolationException(String message) {
        super(message);
    }
}
