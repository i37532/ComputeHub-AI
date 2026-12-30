package com.computehub.agent;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.util.List;

@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class AgentResponse {
    private String sessionId;
    private String tenantId;
    private AgentState state;
    private String answer;
    private List<AgentStep> steps;
    private List<String> mountedTools;
    private List<String> degradedTools;
    private int toolSchemaTokensUsed;
    private int fullSchemaTokensBaseline;
    private long totalLatencyMs;
}
