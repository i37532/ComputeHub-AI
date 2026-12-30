package com.computehub.quota;

import com.computehub.config.ComputeHubProperties;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.stereotype.Component;

@Slf4j
@Component
@RequiredArgsConstructor
@ConditionalOnProperty(name = "computehub.infra.mode", havingValue = "real")
public class KafkaQuotaEventPublisher implements QuotaEventPublisher {

    private final KafkaTemplate<String, String> kafkaTemplate;
    private final ObjectMapper objectMapper;
    private final ComputeHubProperties properties;

    @Override
    public void publishClaimEvent(QuotaClaimEvent event) {
        try {
            String json = objectMapper.writeValueAsString(event);
            kafkaTemplate.send(properties.getQuota().getClaimTopic(),
                    event.getPackageId() + ":" + event.getTenantId(), json).get();
        } catch (Exception e) {
            log.error("Kafka publish claim event failed orderNo={}", event.getOrderNo(), e);
            throw new RuntimeException("KAFKA_PUBLISH_FAILED: " + e.getMessage(), e);
        }
    }
}
