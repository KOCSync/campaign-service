package com.coreflows.campaign.core.application.port.out;

import java.util.UUID;

/**
 * content-service: task đã có bản nháp nào chưa (mọi trạng thái).
 *
 * <p>Chưa cấu hình / lỗi mạng / phản hồi sai → {@link com.coreflows.campaign.core.domain.exception.DependencyUnavailableException}
 * (503). Bên gọi không được coi lỗi là "chưa có nháp".</p>
 */
public interface TaskDraftLookupPort {
    boolean hasDrafts(UUID taskId);
}
