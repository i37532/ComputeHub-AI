package com.computehub.agent;

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

import java.util.Map;

/**
 * memory/离线演示模式下的确定性 ReAct 规划器：
 * 真实走完 searchTools 动态拉取 -> 业务工具执行 / RAG 混合检索 -> 综合回答 / 降级回复链路。
 */
@Component
@ConditionalOnProperty(name = "computehub.infra.mode", havingValue = "memory", matchIfMissing = true)
public class RuleBasedMockLlmGateway implements LlmGateway {

    @Override
    public AgentDecision decide(AgentContext context) {
        String q = context.getUserQuery() == null ? "" : context.getUserQuery();
        int stepCount = context.getSteps().size();

        // 第 1 步：涉及规则/计费/退订/限流 -> 调混合检索核心工具
        if (stepCount == 0 && (q.contains("规则") || q.contains("退订") || q.contains("折扣") || q.contains("限流")
                || q.contains("SLA") || q.contains("计费") || q.contains("政策"))) {
            return AgentDecision.builder()
                    .thought("用户询问算力计费或政策规则，先调用 search_finops_policies 执行混合检索并按 ACTIVE 状态过滤。")
                    .toolName("search_finops_policies")
                    .toolArgs(Map.of("query", q, "tenantId", context.getTenantId() == null ? "default" : context.getTenantId()))
                    .build();
        }

        // 第 1 步：涉及扩展工具场景 -> 先调用 searchTools 动态拉取工具 Schema
        if (stepCount == 0 && (q.contains("GPU") || q.contains("H20") || q.contains("A100") || q.contains("余量")
                || q.contains("库存") || q.contains("试算") || q.contains("成本") || q.contains("定价")
                || q.contains("工单") || q.contains("闲置") || q.contains("配额"))) {
            return AgentDecision.builder()
                    .thought("当前仅挂载常驻核心工具，先调用 searchTools 动态检索匹配的相关业务工具 Schema。")
                    .toolName("searchTools")
                    .toolArgs(Map.of("query", q, "topK", 4))
                    .build();
        }

        // 第 2 步：若刚刚执行了 searchTools，则从已动态挂载的扩展工具里挑一个最匹配的调用
        if (stepCount == 1 && "searchTools".equals(context.getSteps().get(0).getActionName())) {
            String target = context.getActiveTools().keySet().stream()
                    .filter(name -> !context.getActiveTools().get(name).isCore())
                    .findFirst()
                    .orElse("list_active_quota_packages");
            return AgentDecision.builder()
                    .thought("searchTools 已按需挂载目标工具 [" + target + "]，立即调用获取实时业务结果。")
                    .toolName(target)
                    .toolArgs(Map.of("query", q, "tenantId", context.getTenantId() == null ? "default" : context.getTenantId()))
                    .build();
        }

        // 默认兜底或最后一步：总结已有 Observation 输出最终答复
        if (stepCount == 0) {
            return AgentDecision.builder()
                    .thought("先查询当前租户账单概览以支撑回答。")
                    .toolName("query_tenant_bill_summary")
                    .toolArgs(Map.of("tenantId", context.getTenantId() == null ? "default" : context.getTenantId()))
                    .build();
        }

        AgentStep last = context.getSteps().get(stepCount - 1);
        String prefix = last.isDegraded()
                ? "【已平滑降级】部分外部工具暂时不可用，基于当前可用上下文为你说明："
                : "基于 ComputeHub 实时工具与现行政策检索，答复如下：";
        return AgentDecision.builder()
                .thought("已收集到足够的工具观察结果，汇总生成最终回答。")
                .finalAnswer(prefix + "\n- 调用工具：" + last.getActionName() + "\n- 结果摘要：" + last.getObservation())
                .build();
    }
}
