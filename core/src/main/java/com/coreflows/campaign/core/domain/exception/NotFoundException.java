package com.coreflows.campaign.core.domain.exception;

import java.util.UUID;

public class NotFoundException extends DomainException {

    public NotFoundException(String entity, UUID id) {
        super(entity + " not found: " + id);
    }
}
