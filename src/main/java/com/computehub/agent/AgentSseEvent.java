package com.computehub.agent;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.time.Instant;
import java.util.Map;

@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class AgentSseEvent {
    /** thought | tool_call | tool_result | degraded | answer | done | error */
    private String type;
    private int step;
    private String message;
    private Map<String, Object> data;
    @Builder.Default
    private long timestampMs = Instant.now().toEpochMilli();

    public static AgentSseEvent of(String type, int step, String message, Map<String, Object> data) {
        return AgentSseEvent.builder()
                .type(type)
                .step(step)
                .message(message)
                .data(data)
                .build();
    }
}
