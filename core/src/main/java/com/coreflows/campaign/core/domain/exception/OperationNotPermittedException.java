package com.coreflows.campaign.core.domain.exception;

/** Không có quyền trên đối tượng này — sai tenant, sai KOC, sai role (403). */
public class OperationNotPermittedException extends DomainException {

    public OperationNotPermittedException(String message) {
        super(message);
    }
}
