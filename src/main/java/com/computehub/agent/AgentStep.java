package com.computehub.agent;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.util.Map;

@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class AgentStep {
    private int index;
    private String thought;
    private String actionName;
    private Map<String, Object> actionArgs;
    private String observation;
    private boolean degraded;
    private long latencyMs;
}
