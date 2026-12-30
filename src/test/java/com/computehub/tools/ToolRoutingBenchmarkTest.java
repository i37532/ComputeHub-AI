package com.computehub.tools;

import com.computehub.config.ComputeHubProperties;
import com.computehub.memory.TieredMemoryService;
import com.computehub.rag.*;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ToolRoutingBenchmarkTest {

    record RouteCase(String query, String expectedTool) {}

    static List<RouteCase> cases() {
        return List.of(
                new RouteCase("查一下北京区 H20 还有多少空闲卡数余量", "check_gpu_cluster_inventory"),
                new RouteCase("上海 A100 抢占式实例最近7天中断回收风险高吗", "estimate_spot_eviction_risk"),
                new RouteCase("对比一下北京上海美西哪个区买 H20 更便宜", "compare_gpu_price_across_regions"),
                new RouteCase("H20 显存多少 NVLink 带宽多大硬件参数规格", "query_gpu_hardware_specs"),
                new RouteCase("检查多机集群 RDMA InfiniBand 延迟和丢包率健康状态", "check_rdma_topology_health"),
                new RouteCase("算一下预留实例 RI 和按量付费多久回本", "calculate_ri_break_even"),
                new RouteCase("列出我名下正在跑的 GPU 实例列表", "list_tenant_gpu_instances"),
                new RouteCase("我要部署70B大模型推荐什么卡型选型", "recommend_gpu_for_workload"),

                new RouteCase("对比 DeepSeek Qwen GLM 模型 Token 单价", "compare_llm_token_pricing"),
                new RouteCase("按每天十万请求估算大模型 API 月度 Token 成本", "estimate_monthly_token_cost"),
                new RouteCase("看看我最近24小时429限流了多少次 TPM RPM 占用", "query_api_ratelimit_usage"),
                new RouteCase("离线任务切到 Batch 批量推理能省多少钱", "calculate_batch_api_savings"),
                new RouteCase("诊断一下我们应用上下文缓存 Prompt-Cache 命中率为什么低", "inspect_prompt_cache_hitrate"),
                new RouteCase("查一下 DeepSeek-V3 首字延迟 TTFT P99 和可用性", "query_model_latency_sla"),
                new RouteCase("我的 Token 资源包余额还剩多少几天耗尽", "check_token_pack_balance"),

                new RouteCase("查特惠算力包1001现在秒杀库存还有没有货", "check_flash_package_stock"),
                new RouteCase("校验一下我们租户有没有抢领资格实名和信用分够不够", "verify_tenant_claim_eligibility"),
                new RouteCase("查订单号 CH-1001-XXXX 的秒杀中签状态", "query_claim_order_status"),
                new RouteCase("包年包月想退订能退多少钱违约金怎么算", "estimate_refund_penalty"),
                new RouteCase("试算满减代金券叠券折后价", "simulate_coupon_discount"),

                new RouteCase("检测近14天有没有账单异常费用暴涨谁在烧钱", "detect_billing_anomaly"),
                new RouteCase("帮我排查连续7天闲置空跑利用率低的 GPU", "find_idle_gpu_resources"),
                new RouteCase("按部门项目标签做成本分账拆解", "breakdown_cost_by_tag"),
                new RouteCase("预测一下本月底账单会不会超预算支", "forecast_month_end_spend"),
                new RouteCase("给我一个节省计划和 Spot 混合部署的 FinOps 成本优化方案", "optimize_saving_plan_mix"),
                new RouteCase("导出上个月小时粒度财务对账单 CSV 下载链接", "export_cost_reconciliation_csv"),
                new RouteCase("看看消费硬停机预算封顶上限和告警规则", "check_budget_cap_alert"),

                new RouteCase("帮我提工单申请扩容 GPU 卡数配额", "submit_quota_increase_ticket"),
                new RouteCase("附上 RequestId 申请 SLA 故障代金券赔付", "file_sla_compensation_claim"),
                new RouteCase("查询能开多少 6% 增值税电子专用发票", "query_invoice_eligibility"),
                new RouteCase("核验美西和北京可用区是否满足数据不出境等保三级和 GDPR 合规", "verify_data_residency_policy"),
                new RouteCase("检索近180天谁改了配额的审计操作日志", "query_audit_operation_logs"),

                // 泛化表达补充样本，共 40 条评测用例
                new RouteCase("北京 H20 现在缺货吗有几张空卡", "check_gpu_cluster_inventory"),
                new RouteCase("Spot 竞价卡容不容易被收回", "estimate_spot_eviction_risk"),
                new RouteCase("API 接口老是报 429 限流配额是不是打满了", "query_api_ratelimit_usage"),
                new RouteCase("哪张卡适合微调 70B 模型显存够不够", "recommend_gpu_for_workload"),
                new RouteCase("这个月有两台机器一直在空跑浪费多少钱", "find_idle_gpu_resources"),
                new RouteCase("怎么申请提高 TPM 限流上限提个审批单", "submit_quota_increase_ticket"),
                new RouteCase("我们要开电子发票抬头和额度怎么查", "query_invoice_eligibility"),
                new RouteCase("为什么昨天费用突然飙升了200%", "detect_billing_anomaly")
        );
    }

    @Test
    void evaluateDynamicToolRoutingAccuracyAndTokenReduction() {
        ComputeHubProperties props = new ComputeHubProperties();
        EmbeddingClient embedding = new DeterministicHybridEmbeddingClient();
        InMemoryHybridPolicyStore store = new InMemoryHybridPolicyStore();
        HybridPolicyRetriever retriever = new HybridPolicyRetriever(embedding, store, new QueryRewriter(), props);
        TieredMemoryService memory = new TieredMemoryService(props);
        FinOpsToolRegistry registry = new FinOpsToolRegistry(retriever, memory, new ObjectMapper());
        registry.init();

        assertEquals(36, registry.getAllTools().size());
        assertEquals(4, registry.getCoreTools().size());
        assertEquals(32, registry.getExtensionTools().size());

        DynamicToolRouter router = new DynamicToolRouter(registry, embedding, props);
        router.buildIndex();

        List<RouteCase> cases = cases();

        int top1 = 0, top4 = 0;
        int fullTokens = router.estimateSchemaTokens(registry.getAllTools());
        int totalRoutedTokens = 0;

        for (RouteCase rc : cases) {
            List<FinOpsTool> recalled = router.searchTools(rc.query(), 4);
            if (!recalled.isEmpty() && recalled.get(0).getName().equals(rc.expectedTool())) {
                top1++;
            }
            if (recalled.stream().anyMatch(t -> t.getName().equals(rc.expectedTool()))) {
                top4++;
            }
            List<FinOpsTool> active = new ArrayList<>(registry.getCoreTools());
            active.addAll(recalled);
            totalRoutedTokens += router.estimateSchemaTokens(active);
        }

        double avgRoutedTokens = (double) totalRoutedTokens / cases.size();
        double tokenReduction = (1.0 - avgRoutedTokens / fullTokens) * 100.0;
        double top1Acc = top1 * 100.0 / cases.size();
        double top4Acc = top4 * 100.0 / cases.size();

        System.out.printf("TOOL_ROUTER_BENCHMARK totalTools=%d queries=%d top1=%.1f%% (%d/%d) top4=%.1f%% (%d/%d) fullTokens=%d avgRoutedTokens=%.1f tokenReduction=%.1f%%%n",
                registry.getAllTools().size(), cases.size(), top1Acc, top1, cases.size(), top4Acc, top4, cases.size(),
                fullTokens, avgRoutedTokens, tokenReduction);

        assertTrue(top4Acc >= 90.0, "Expected tool router Top-4 accuracy >= 90%, got " + top4Acc);
        assertTrue(tokenReduction >= 50.0, "Expected token reduction >= 50%, got " + tokenReduction);
    }
}
