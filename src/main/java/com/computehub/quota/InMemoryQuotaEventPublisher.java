package com.computehub.quota;

import lombok.RequiredArgsConstructor;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

/**
 * memory / 单测模式：模拟 Kafka 异步投递至落库消费逻辑。
 */
@Component
@RequiredArgsConstructor
@ConditionalOnProperty(name = "computehub.infra.mode", havingValue = "memory", matchIfMissing = true)
public class InMemoryQuotaEventPublisher implements QuotaEventPublisher {

    private final QuotaRepository quotaRepository;

    @Override
    public void publishClaimEvent(QuotaClaimEvent event) {
        quotaRepository.decrementStockAndInsertOrder(event);
    }
}
