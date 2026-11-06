package com.coreflows.campaign.core.application.port.out;

import java.util.function.Supplier;

/**
 * Ranh giới transaction cho 1 use case đụng nhiều aggregate (vd accept lời mời: khoá campaign, đổi invitation,
 * tạo workspace). Application layer không phụ thuộc Spring nên không dùng @Transactional trực tiếp.
 */
public interface TransactionPort {

    <T> T inTransaction(Supplier<T> work);
}
