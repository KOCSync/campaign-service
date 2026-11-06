package com.coreflows.campaign.core.domain.exception;

/** Gốc của mọi lỗi nghiệp vụ — api map sang HTTP status (GlobalExceptionHandler). */
public abstract class DomainException extends RuntimeException {

    public DomainException(String message) {
        super(message);
    }
}
