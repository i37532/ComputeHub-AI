package com.computehub.quota;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.RequiredArgsConstructor;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.kafka.support.Acknowledgment;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

@Component
@RequiredArgsConstructor
@ConditionalOnProperty(name = "computehub.infra.mode", havingValue = "real")
public class QuotaClaimKafkaConsumer {
    private static final int CHUNK_SIZE = 100;
    private final QuotaOrderBatchWriter writer;
    private final QuotaRepository repository;
    private final ObjectMapper objectMapper;

    @KafkaListener(topics = "${computehub.quota.claim-topic:computehub.quota.claim}", batch = "true")
    public void onMessage(List<String> payloads, Acknowledgment ack) throws JsonProcessingException {
        Map<Long, List<QuotaClaimEvent>> groups = new LinkedHashMap<>();
        for (String payload : payloads) {
            QuotaClaimEvent event = objectMapper.readValue(payload, QuotaClaimEvent.class);
            groups.computeIfAbsent(event.getPackageId(), k -> new ArrayList<>()).add(event);
        }
        for (List<QuotaClaimEvent> events : groups.values()) {
            for (int i = 0; i < events.size(); i += CHUNK_SIZE) {
                persistChunk(events.subList(i, Math.min(i + CHUNK_SIZE, events.size())));
            }
        }
        ack.acknowledge();
    }

    private void persistChunk(List<QuotaClaimEvent> events) {
        try {
            writer.persist(events);
        } catch (DuplicateKeyException collision) {
            // The failed transaction is already rolled back. Replay outside that transaction.
            for (QuotaClaimEvent e : events) {
                try {
                    writer.persist(List.of(e));
                } catch (DuplicateKeyException duplicate) {
                    boolean replay = repository.findOrderByNo(e.getOrderNo())
                            .filter(o -> e.getPackageId().equals(o.getPackageId())
                                    && e.getTenantId().equals(o.getTenantId())
                                    && e.getQuantity() == o.getQuantity())
                            .isPresent();
                    if (!replay) throw duplicate;
                }
            }
        }
    }
}
