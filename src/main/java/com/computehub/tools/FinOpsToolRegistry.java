package com.computehub.tools;

import com.computehub.memory.TieredMemoryService;
import com.computehub.rag.HybridPolicyRetriever;
import com.computehub.rag.RetrievedChunk;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.annotation.PostConstruct;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

import java.util.*;
import java.util.stream.Collectors;

/**
 * 统一工具注册表：共注册 36 个云算力调度与 FinOps 工具
 * - 4 个常驻核心工具（searchTools, search_finops_policies, list_active_quota_packages, query_tenant_bill_summary）
 * - 32 个扩展业务工具（由 DynamicToolRouter 按需双路检索动态注入 Tool Schema）
 */
@Component
@RequiredArgsConstructor
public class FinOpsToolRegistry {

    private final HybridPolicyRetriever policyRetriever;
    private final TieredMemoryService memoryService;
    private final ObjectMapper objectMapper;

    private final Map<String, FinOpsTool> registry = new LinkedHashMap<>();

    @PostConstruct
    public void init() {
        registerCoreTools();
        registerGpuTools();
        registerTokenApiTools();
        registerFlashQuotaTools();
        registerFinOpsBillingTools();
        registerComplianceAndOpsTools();
    }

    public List<FinOpsTool> getCoreTools() {
        return registry.values().stream().filter(FinOpsTool::isCore).toList();
    }

    public List<FinOpsTool> getExtensionTools() {
        return registry.values().stream().filter(t -> !t.isCore()).toList();
    }

    public Collection<FinOpsTool> getAllTools() {
        return Collections.unmodifiableCollection(registry.values());
    }

    public Optional<FinOpsTool> findByName(String name) {
        return Optional.ofNullable(registry.get(name));
    }

    private void registerCoreTools() {
        put(tool("searchTools", "META", true,
                "元工具：当当前挂载工具不足以完成用户需求时，按自然语言意图从 32 个扩展云算力/FinOps 工具中双路检索并动态拉取 Tool Schema。",
                "检索工具 搜索工具 动态路由 meta tool",
                "{\"type\":\"object\",\"properties\":{\"query\":{\"type\":\"string\",\"description\":\"意图描述\"},\"topK\":{\"type\":\"integer\",\"default\":4}},\"required\":[\"query\"]}",
                args -> "{\"status\":\"handled_by_agent\"}"));

        put(tool("search_finops_policies", "POLICY", true,
                "从 PGVector 混合检索现行（ACTIVE）云算力计费、退订、限流、SLA 与合规政策规则，自动过滤已下线旧规。",
                "政策 规则 计费 退订 违约金 限流 SLA 合规 发票",
                "{\"type\":\"object\",\"properties\":{\"query\":{\"type\":\"string\"},\"tenantId\":{\"type\":\"string\"}},\"required\":[\"query\"]}",
                args -> {
                    String q = String.valueOf(args.getOrDefault("query", ""));
                    String tid = String.valueOf(args.getOrDefault("tenantId", "tenant-demo"));
                    List<RetrievedChunk> hits = policyRetriever.retrieve(q, memoryService.getLongTermPreferences(tid), 3);
                    List<Map<String, Object>> list = hits.stream().map(h -> Map.<String, Object>of(
                            "docId", h.getChunk().getDocId(),
                            "title", h.getChunk().getTitle(),
                            "status", h.getChunk().getStatus(),
                            "region", h.getChunk().getRegion(),
                            "content", h.getChunk().getContent()
                    )).toList();
                    return toJson(Map.of("count", list.size(), "policies", list));
                }));

        put(tool("list_active_quota_packages", "QUOTA", true,
                "查询当前开放秒杀或可抢领的特惠 GPU 算力包与 Token 额度包清单及参考价。",
                "算力包 活动清单 特惠包 秒杀列表 额度包",
                "{\"type\":\"object\",\"properties\":{\"region\":{\"type\":\"string\",\"description\":\"可选可用区过滤\"}}}",
                args -> toJson(Map.of("packages", List.of(
                        Map.of("id", 1001, "code", "GPU-H20-BJ-FLASH", "region", "cn-beijing", "price", 199.0),
                        Map.of("id", 1002, "code", "GPU-A100-SH-SPOT", "region", "cn-shanghai", "price", 129.0),
                        Map.of("id", 1003, "code", "TOK-DSV3-100M", "region", "GLOBAL", "price", 99.0),
                        Map.of("id", 1004, "code", "GPU-L40S-US-DEV", "region", "us-west", "price", 159.0)
                )))));

        put(tool("query_tenant_bill_summary", "FINOPS", true,
                "查询指定租户当月总消费金额、GPU/Token 占比及预算消耗进度概览。",
                "账单概览 总消费 月度账单 预算消耗 花了多少钱",
                "{\"type\":\"object\",\"properties\":{\"tenantId\":{\"type\":\"string\"},\"month\":{\"type\":\"string\"}},\"required\":[\"tenantId\"]}",
                args -> toJson(Map.of(
                        "tenantId", args.getOrDefault("tenantId", "tenant-demo"),
                        "totalSpendCny", 42680.50,
                        "gpuSpendCny", 28900.00,
                        "tokenApiSpendCny", 13780.50,
                        "budgetUsedRatio", 0.71
                ))));
    }

    private void registerGpuTools() {
        put(ext("check_gpu_cluster_inventory", "GPU",
                "查询指定可用区和型号（H20/A100/H800/L40S/A10/910B）的实时 GPU 空闲卡数与排队状态。",
                "GPU 余量 库存 空闲卡数 H20 A100 H800 L40S 910B 缺货 北京 上海 美西",
                "{\"type\":\"object\",\"properties\":{\"region\":{\"type\":\"string\"},\"gpuModel\":{\"type\":\"string\"},\"count\":{\"type\":\"integer\"}},\"required\":[\"region\",\"gpuModel\"]}",
                args -> toJson(Map.of("region", args.getOrDefault("region", "cn-beijing"),
                        "gpuModel", args.getOrDefault("gpuModel", "H20"), "freeCards", 28, "queueDepth", 0))));

        put(ext("estimate_spot_eviction_risk", "GPU",
                "评估目标可用区 A100/H20 抢占式实例（Spot）近 7 天中断回收概率与历史出价波动区间。",
                "抢占式 Spot 中断率 回收风险 波动 出价",
                "{\"type\":\"object\",\"properties\":{\"region\":{\"type\":\"string\"},\"gpuModel\":{\"type\":\"string\"}},\"required\":[\"region\",\"gpuModel\"]}",
                args -> toJson(Map.of("evictionRate7d", "4.2%", "avgDiscount", "0.35", "riskLevel", "LOW"))));

        put(ext("compare_gpu_price_across_regions", "GPU",
                "横向对比同一 GPU 卡型在北京、上海、美西与新加坡可用区的按量与包年包月卡时单价。",
                "跨区比价 哪区便宜 北京 上海 美西 新加坡 单价对比",
                "{\"type\":\"object\",\"properties\":{\"gpuModel\":{\"type\":\"string\"},\"billingMode\":{\"type\":\"string\"}},\"required\":[\"gpuModel\"]}",
                args -> toJson(Map.of("cheapestRegion", "cn-beijing", "cnBeijingCnyPerHr", 14.8, "cnShanghaiCnyPerHr", 15.2))));

        put(ext("query_gpu_hardware_specs", "GPU",
                "查询指定 GPU 型号的显存容量、FP16/BF16 算力、NVLink 带宽及推荐适用模型参数规模。",
                "硬件参数 显存 带宽 NVLink FP16 BF16 规格",
                "{\"type\":\"object\",\"properties\":{\"gpuModel\":{\"type\":\"string\"}},\"required\":[\"gpuModel\"]}",
                args -> toJson(Map.of("gpuModel", "H20", "vramGb", 96, "nvlinkGbps", 900, "recommendedModelSize", "70B-671B"))));

        put(ext("check_rdma_topology_health", "GPU",
                "检查多机训练集群的 InfiniBand/RDMA 交换域拓扑、P99 网络延迟与丢包率健康状态。",
                "RDMA InfiniBand 网络延迟 丢包率 多机训练 拓扑",
                "{\"type\":\"object\",\"properties\":{\"clusterId\":{\"type\":\"string\"},\"region\":{\"type\":\"string\"}},\"required\":[\"clusterId\"]}",
                args -> toJson(Map.of("p99LatencyUs", 11.4, "packetLossRate", 0.0002, "status", "HEALTHY"))));

        put(ext("calculate_ri_break_even", "GPU",
                "根据预期每日运行时长测算预留实例（RI）与按量付费的回本周期及 1 年期/3 年期节省金额。",
                "预留实例 RI 回本周期 划算 包年包月 折扣测算 节省",
                "{\"type\":\"object\",\"properties\":{\"gpuModel\":{\"type\":\"string\"},\"hoursPerDay\":{\"type\":\"number\"},\"cardCount\":{\"type\":\"integer\"}},\"required\":[\"gpuModel\",\"hoursPerDay\",\"cardCount\"]}",
                args -> toJson(Map.of("breakEvenMonths", 7.8, "yearlySavingCny", 184320, "recommend", "1Y_FULL_UPFRONT"))));

        put(ext("list_tenant_gpu_instances", "GPU",
                "列出租户名下正在运行的 GPU 实例 ID、所属项目标签、计费模式、运行时长与实时利用率。",
                "运行实例 机器列表 正在跑的卡 实例清单",
                "{\"type\":\"object\",\"properties\":{\"tenantId\":{\"type\":\"string\"},\"status\":{\"type\":\"string\"}},\"required\":[\"tenantId\"]}",
                args -> toJson(Map.of("runningCount", 6, "instances", List.of("ins-h20-01", "ins-a100-03")))));

        put(ext("recommend_gpu_for_workload", "GPU",
                "根据模型参数量、精度（FP16/INT8）、上下文长度和目标并发 QPS 推荐最优性价比 GPU 选型。",
                "GPU选型 推荐什么卡 显存够不够 部署70B 微调 推理卡型",
                "{\"type\":\"object\",\"properties\":{\"modelParamsB\":{\"type\":\"number\"},\"mode\":{\"type\":\"string\"},\"targetQps\":{\"type\":\"integer\"}},\"required\":[\"modelParamsB\",\"mode\"]}",
                args -> toJson(Map.of("recommendedGpu", "H20-96G", "cardsNeeded", 4, "estimatedQps", 18))));
    }

    private void registerTokenApiTools() {
        put(ext("compare_llm_token_pricing", "TOKEN",
                "对比 DeepSeek-V3、DeepSeek-R1、Qwen-Max、GLM-5 等模型的输入/输出/缓存命中单价与错峰折扣。",
                "大模型定价 Token单价 DeepSeek Qwen GLM 便宜 模型价格对比",
                "{\"type\":\"object\",\"properties\":{\"models\":{\"type\":\"array\",\"items\":{\"type\":\"string\"}}}}",
                args -> toJson(Map.of("cheapestChat", "Qwen-Plus", "deepseekV3Input", 2.0, "deepseekV3Output", 8.0, "offPeakDiscount", 0.5))));

        put(ext("estimate_monthly_token_cost", "TOKEN",
                "按日均请求量、平均输入/输出 Token 数和 Prompt-Cache 命中率预估大模型 API 月度总账单。",
                "Token成本试算 月度费用预算 多少钱估算 输入输出token",
                "{\"type\":\"object\",\"properties\":{\"model\":{\"type\":\"string\"},\"dailyRequests\":{\"type\":\"integer\"},\"avgInputTokens\":{\"type\":\"integer\"},\"avgOutputTokens\":{\"type\":\"integer\"},\"cacheHitRatio\":{\"type\":\"number\"}},\"required\":[\"model\",\"dailyRequests\"]}",
                args -> toJson(Map.of("estimatedMonthlyCny", 8420.0, "cacheSavedCny", 2150.0, "batchOptionCny", 4210.0))));

        put(ext("query_api_ratelimit_usage", "TOKEN",
                "查看租户当前各模型 API 的 RPM/TPM 配额上限、峰值占用率以及近 24 小时 429 限流次数。",
                "限流 429 TPM RPM QPS 并发打满 配额使用率",
                "{\"type\":\"object\",\"properties\":{\"tenantId\":{\"type\":\"string\"},\"model\":{\"type\":\"string\"}},\"required\":[\"tenantId\"]}",
                args -> toJson(Map.of("rpmLimit", 1200, "rpmPeak", 980, "tpmLimit", 2000000, "throttle429Count24h", 14))));

        put(ext("calculate_batch_api_savings", "TOKEN",
                "测算将非实时离线任务从实时 API 迁移至 Batch 批量推理接口后的预期费用节省与耗时变化。",
                "Batch 批量推理 离线任务 省钱 5折 延迟换成本",
                "{\"type\":\"object\",\"properties\":{\"tenantId\":{\"type\":\"string\"},\"model\":{\"type\":\"string\"}},\"required\":[\"tenantId\"]}",
                args -> toJson(Map.of("eligibleRatio", "46%", "estimatedMonthlySavingCny", 6340.0))));

        put(ext("inspect_prompt_cache_hitrate", "TOKEN",
                "分析租户过去 7 天各应用的上下文缓存（Prompt-Cache）命中率及低命中率根因诊断。",
                "上下文缓存 Prompt-Cache KV命中率 缓存命中 低命中优化",
                "{\"type\":\"object\",\"properties\":{\"tenantId\":{\"type\":\"string\"},\"appId\":{\"type\":\"string\"}},\"required\":[\"tenantId\"]}",
                args -> toJson(Map.of("hitRate", "38.5%", "potentialHitRate", "74.0%", "tip", "将固定 System Prompt 前置"))));

        put(ext("query_model_latency_sla", "TOKEN",
                "查询指定大模型 API 近 24 小时 P50/P99 首字延迟（TTFT）、吞吐率及 5xx 可用性指标。",
                "首字延迟 TTFT P99 吞吐 5xx 可用性 抖动 慢",
                "{\"type\":\"object\",\"properties\":{\"model\":{\"type\":\"string\"},\"region\":{\"type\":\"string\"}},\"required\":[\"model\"]}",
                args -> toJson(Map.of("ttftP50Ms", 280, "ttftP99Ms", 610, "availability24h", "99.96%"))));

        put(ext("check_token_pack_balance", "TOKEN",
                "查询租户剩余 Token 资源包余额、到期日以及预计耗尽天数告警。",
                "Token余额 资源包还剩多少 过期时间 耗尽预警",
                "{\"type\":\"object\",\"properties\":{\"tenantId\":{\"type\":\"string\"}},\"required\":[\"tenantId\"]}",
                args -> toJson(Map.of("remainingMillionTokens", 34.2, "daysUntilExhausted", 9, "expireDate", "2027-06-30"))));
    }

    private void registerFlashQuotaTools() {
        put(ext("check_flash_package_stock", "QUOTA",
                "实时查询单个特惠算力包或 Token 资源包的 Redis 预扣库存、活动状态及单价。",
                "秒杀库存 特惠包余量 还有没有货 剩多少份",
                "{\"type\":\"object\",\"properties\":{\"packageId\":{\"type\":\"integer\"}},\"required\":[\"packageId\"]}",
                args -> toJson(Map.of("packageId", args.getOrDefault("packageId", 1001), "availableStock", 42, "status", "ACTIVE"))));

        put(ext("verify_tenant_claim_eligibility", "QUOTA",
                "校验租户是否满足特定算力包的抢领资格（企业实名、信用分、一人一单历史去重及未冻结状态）。",
                "抢领资格 能不能抢 一人一单 校验资质 实名认证 信用分",
                "{\"type\":\"object\",\"properties\":{\"tenantId\":{\"type\":\"string\"},\"packageId\":{\"type\":\"integer\"}},\"required\":[\"tenantId\",\"packageId\"]}",
                args -> toJson(Map.of("eligible", true, "alreadyClaimed", false, "creditScore", 92))));

        put(ext("query_claim_order_status", "QUOTA",
                "按订单号查询秒杀中签算力包订单的异步落库状态（QUEUED/CONFIRMED/CANCELLED）及支付倒计时。",
                "秒杀订单 抢到了吗 订单状态 中签查询 支付倒计时",
                "{\"type\":\"object\",\"properties\":{\"orderNo\":{\"type\":\"string\"}},\"required\":[\"orderNo\"]}",
                args -> toJson(Map.of("orderNo", args.getOrDefault("orderNo", "ORD-DEMO"), "status", "CONFIRMED"))));

        put(ext("estimate_refund_penalty", "QUOTA",
                "根据包年包月/RI 资源已使用天数与实付金额精确试算当前退订可退现金与 10% 违约金金额。",
                "退订试算 能退多少钱 违约金计算 退款测算",
                "{\"type\":\"object\",\"properties\":{\"orderId\":{\"type\":\"string\"},\"usedDays\":{\"type\":\"integer\"}},\"required\":[\"orderId\"]}",
                args -> toJson(Map.of("refundableCny", 8640.0, "penaltyCny", 960.0, "note", "超过5天无理由退订期"))));

        put(ext("simulate_coupon_discount", "QUOTA",
                "测算代金券与满减券在常规包年包月或 Token 包上的叠加折后价（自动排除不支持叠券的秒杀包）。",
                "代金券 叠券 优惠券试算 满减 折后价",
                "{\"type\":\"object\",\"properties\":{\"packageId\":{\"type\":\"integer\"},\"couponCode\":{\"type\":\"string\"}},\"required\":[\"packageId\",\"couponCode\"]}",
                args -> toJson(Map.of("stackable", false, "reason", "限时秒杀特惠包不支持叠加满减券"))));
    }

    private void registerFinOpsBillingTools() {
        put(ext("detect_billing_anomaly", "FINOPS",
                "基于同比/环比基线扫描租户近 14 天消费尖刺异常，定位费用飙升的具体模型、Region 或任务 ID。",
                "账单异常 费用暴涨 飙升原因 谁烧钱 异常消费检测",
                "{\"type\":\"object\",\"properties\":{\"tenantId\":{\"type\":\"string\"},\"days\":{\"type\":\"integer\",\"default\":14}},\"required\":[\"tenantId\"]}",
                args -> toJson(Map.of("anomalyDetected", true, "spikeDate", "2026-12-19", "cause", "us-west L40S 任务循环重试导致 +240%"))));

        put(ext("find_idle_gpu_resources", "FINOPS",
                "巡检租户连续 7 天 GPU 利用率 < 10% 或显存闲置的低效实例，输出预计月度可回收浪费金额。",
                "闲置GPU 空跑卡 利用率低 浪费排查 降配释放建议",
                "{\"type\":\"object\",\"properties\":{\"tenantId\":{\"type\":\"string\"}},\"required\":[\"tenantId\"]}",
                args -> toJson(Map.of("idleCount", 2, "monthlyWasteCny", 11200.0, "targetIds", List.of("ins-a100-09", "ins-l40s-02")))));

        put(ext("breakdown_cost_by_tag", "FINOPS",
                "按部门、项目或环境标签（Cost Center Tag）拆解租户月度算力与 API 费用分摊明细。",
                "分账 部门成本 项目标签 费用拆解 成本分摊",
                "{\"type\":\"object\",\"properties\":{\"tenantId\":{\"type\":\"string\"},\"tagKey\":{\"type\":\"string\"}},\"required\":[\"tenantId\",\"tagKey\"]}",
                args -> toJson(Map.of("ai-search", 21400.0, "rec-team", 14800.0, "infra-test", 6480.5))));

        put(ext("forecast_month_end_spend", "FINOPS",
                "结合历史消耗趋势与已排期任务预测本月底总账单金额及超预算风险概率。",
                "月底账单预测 预算告警 会不会超支 消费趋势",
                "{\"type\":\"object\",\"properties\":{\"tenantId\":{\"type\":\"string\"}},\"required\":[\"tenantId\"]}",
                args -> toJson(Map.of("forecastCny", 59800.0, "budgetCny", 60000.0, "risk", "MEDIUM"))));

        put(ext("optimize_saving_plan_mix", "FINOPS",
                "基于过去 90 天用量曲线推荐按量 + 节省计划（Saving-Plan）+ Spot 抢占式实例的最优成本配比。",
                "成本优化方案 节省计划配比 混合部署 省钱建议 FinOps优化",
                "{\"type\":\"object\",\"properties\":{\"tenantId\":{\"type\":\"string\"}},\"required\":[\"tenantId\"]}",
                args -> toJson(Map.of("savingPlanRatio", "55%", "spotRatio", "25%", "onDemandRatio", "20%", "estimatedDiscount", "28%"))));

        put(ext("export_cost_reconciliation_csv", "FINOPS",
                "生成指定月份按小时粒度的对账单下载链接，供财务审计与 ERP 对账导入。",
                "对账单 导出CSV 财务对账 小时明细账单 下载",
                "{\"type\":\"object\",\"properties\":{\"tenantId\":{\"type\":\"string\"},\"month\":{\"type\":\"string\"}},\"required\":[\"tenantId\",\"month\"]}",
                args -> toJson(Map.of("downloadUrl", "https://computehub.local/reports/reconcile-2026-11.csv", "rows", 18420))));

        put(ext("check_budget_cap_alert", "FINOPS",
                "查询租户配置的消费硬上限（Budget Cap）及 80%/95%/100% 自动告警联系人规则。",
                "硬停机 预算上限 消费封顶 余额告警 通知规则",
                "{\"type\":\"object\",\"properties\":{\"tenantId\":{\"type\":\"string\"}},\"required\":[\"tenantId\"]}",
                args -> toJson(Map.of("budgetCapCny", 60000.0, "hardStopEnabled", true, "alertThresholds", List.of(80, 95, 100)))));
    }

    private void registerComplianceAndOpsTools() {
        put(ext("submit_quota_increase_ticket", "OPS",
                "创建 GPU 卡数配额或大模型 TPM/RPM 限流临时/永久扩容审批工单并返回工单号。",
                "提工单 申请扩容 增加配额 提高TPM 提高卡数",
                "{\"type\":\"object\",\"properties\":{\"tenantId\":{\"type\":\"string\"},\"resourceType\":{\"type\":\"string\"},\"targetLimit\":{\"type\":\"integer\"},\"reason\":{\"type\":\"string\"}},\"required\":[\"tenantId\",\"resourceType\",\"targetLimit\"]}",
                args -> toJson(Map.of("ticketId", "TK-20261222-8812", "etaHours", 4, "status", "PENDING_ARCHITECT"))));

        put(ext("file_sla_compensation_claim", "OPS",
                "提交月度 SLA 不可用故障赔付申请，附带故障 RequestId 与影响时段。",
                "SLA赔付 故障补偿 申请代金券赔偿 赔钱工单",
                "{\"type\":\"object\",\"properties\":{\"tenantId\":{\"type\":\"string\"},\"requestId\":{\"type\":\"string\"},\"incidentTime\":{\"type\":\"string\"}},\"required\":[\"tenantId\",\"requestId\"]}",
                args -> toJson(Map.of("claimId", "SLA-2026-0091", "status", "VERIFYING"))));

        put(ext("query_invoice_eligibility", "COMPLIANCE",
                "查询租户当前可开具 6% 增值税电子专用发票的累计消费额、抬头认证状态及历史开票记录。",
                "开发票 增值税专票 发票抬头 开票额度 电子发票",
                "{\"type\":\"object\",\"properties\":{\"tenantId\":{\"type\":\"string\"}},\"required\":[\"tenantId\"]}",
                args -> toJson(Map.of("invoiceableCny", 42680.50, "taxRate", "6%", "minThresholdCny", 500))));

        put(ext("verify_data_residency_policy", "COMPLIANCE",
                "核验目标可用区是否满足数据不出境、等保三级、SOC 2 Type II 与零落盘隐私合规认证。",
                "数据不出境 合规认证 等保三级 GDPR SOC2 零落盘 隐私",
                "{\"type\":\"object\",\"properties\":{\"region\":{\"type\":\"string\"}},\"required\":[\"region\"]}",
                args -> toJson(Map.of("region", args.getOrDefault("region", "cn-beijing"), "dataResidency", "CHINA_MAINLAND", "mlpsLevel3", true))));

        put(ext("query_audit_operation_logs", "OPS",
                "按租户和时间范围检索近 180 天内的配额变更、算力包抢领、Key 轮换与权限审计操作日志。",
                "审计日志 操作记录 谁改了配额 180天日志 变更历史",
                "{\"type\":\"object\",\"properties\":{\"tenantId\":{\"type\":\"string\"},\"action\":{\"type\":\"string\"},\"days\":{\"type\":\"integer\"}},\"required\":[\"tenantId\"]}",
                args -> toJson(Map.of("retentionDays", 180, "matchedEvents", 12))));
    }

    private FinOpsTool tool(String name, String category, boolean core, String desc, String kw,
                            String schema, java.util.function.Function<Map<String, Object>, String> exec) {
        return FinOpsTool.builder().name(name).category(category).core(core)
                .description(desc).keywords(kw).parametersJsonSchema(schema).executor(exec).build();
    }

    private FinOpsTool ext(String name, String category, String desc, String kw,
                           String schema, java.util.function.Function<Map<String, Object>, String> exec) {
        return tool(name, category, false, desc, kw, schema, exec);
    }

    private void put(FinOpsTool t) {
        registry.put(t.getName(), t);
    }

    private String toJson(Object obj) {
        try {
            return objectMapper.writeValueAsString(obj);
        } catch (Exception e) {
            return "{}";
        }
    }

    public List<String> listAllNames() {
        return registry.keySet().stream().collect(Collectors.toList());
    }
}
