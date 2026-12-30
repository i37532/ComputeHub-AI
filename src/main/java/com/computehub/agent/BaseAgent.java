package com.computehub.agent;

import lombok.extern.slf4j.Slf4j;

import java.util.Map;

/**
 * 智能体分层执行基类：统一管理状态机、最大步数、死循环检测与 SSE 事件流。
 */
@Slf4j
public abstract class BaseAgent {

    public AgentResponse run(AgentContext context) {
        long startMs = System.currentTimeMillis();
        context.setState(AgentState.RUNNING);
        context.emit("thought", "智能体开始执行任务", Map.of("sessionId", context.getSessionId()));

        try {
            while (context.getCurrentStep() < context.getMaxSteps()
                    && (context.getState() == AgentState.RUNNING || context.getState() == AgentState.DEGRADED)) {
                context.setCurrentStep(context.getCurrentStep() + 1);
                boolean finished = step(context);
                if (finished) {
                    if (context.getDegradedTools().isEmpty()) {
                        context.setState(AgentState.FINISHED);
                    } else {
                        context.setState(AgentState.DEGRADED);
                    }
                    break;
                }
            }

            if (context.getFinalAnswer() == null || context.getFinalAnswer().isBlank()) {
                context.setFinalAnswer("已达到最大推理步数（" + context.getMaxSteps() + "），基于已有结果返回阶段性结论。");
                if (context.getState() == AgentState.RUNNING) {
                    context.setState(AgentState.DEGRADED);
                }
            }
            context.emit("answer", context.getFinalAnswer(), Map.of("state", context.getState().name()));
            context.emit("done", "执行完成", Map.of(
                    "state", context.getState().name(),
                    "steps", context.getSteps().size(),
                    "degradedTools", context.getDegradedTools()
            ));
        } catch (Exception e) {
            log.error("Agent execution failed sessionId={}", context.getSessionId(), e);
            context.setState(AgentState.FAILED);
            context.setFinalAnswer("智能体执行异常，请稍后重试：" + e.getMessage());
            context.emit("error", context.getFinalAnswer(), Map.of());
        }

        return AgentResponse.builder()
                .sessionId(context.getSessionId())
                .tenantId(context.getTenantId())
                .state(context.getState())
                .answer(context.getFinalAnswer())
                .steps(context.getSteps())
                .mountedTools(context.getActiveTools().keySet().stream().toList())
                .degradedTools(context.getDegradedTools())
                .toolSchemaTokensUsed(context.getToolSchemaTokensUsed())
                .totalLatencyMs(System.currentTimeMillis() - startMs)
                .build();
    }

    /**
     * 执行单步推理，返回 true 表示已得到最终回答可终止循环。
     */
    protected abstract boolean step(AgentContext context);
}
