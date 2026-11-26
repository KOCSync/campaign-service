package com.coreflows.campaign.core.application.port.out;

import java.util.UUID;

public interface NotificationPort {
    void notify(UUID userId, String title, String body, String type);
}