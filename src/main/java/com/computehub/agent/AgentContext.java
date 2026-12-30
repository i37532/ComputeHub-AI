package com.computehub.agent;

import com.computehub.tools.FinOpsTool;
import lombok.Builder;
import lombok.Data;

import java.util.*;
import java.util.function.Consumer;

@Data
@Builder
public class AgentContext {
    private String sessionId;
    private String tenantId;
    private String userQuery;
    private String memoryPrompt;
    @Builder.Default
    private AgentState state = AgentState.IDLE;
    @Builder.Default
    private int currentStep = 0;
    @Builder.Default
    private int maxSteps = 8;
    @Builder.Default
    private List<AgentStep> steps = new ArrayList<>();
    @Builder.Default
    private Map<String, FinOpsTool> activeTools = new LinkedHashMap<>();
    @Builder.Default
    private List<String> degradedTools = new ArrayList<>();
    @Builder.Default
    private Set<String> callSignatures = new HashSet<>();
    private String finalAnswer;
    private int toolSchemaTokensUsed;
    private Consumer<AgentSseEvent> eventSink;

    public void emit(String type, String message, Map<String, Object> data) {
        if (eventSink != null) {
            eventSink.accept(AgentSseEvent.of(type, currentStep, message, data));
        }
    }
}
