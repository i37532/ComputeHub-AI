package com.computehub.agent;

public interface LlmGateway {
    AgentDecision decide(AgentContext context);
}
