package com.coreflows.campaign.core.domain.exception;

/** Service phụ thuộc không trả lời / chưa cấu hình, không kiểm được điều kiện nghiệp vụ nên chặn thao tác (503). */
public class DependencyUnavailableException extends DomainException {
    public DependencyUnavailableException(String message) {
        super(message);
    }
}
