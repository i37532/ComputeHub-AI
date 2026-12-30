package com.computehub.rag;

import jakarta.annotation.PostConstruct;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * 内置云算力配额与 FinOps 政策语料库（64 条规则切片）：
 * 同时包含现行 ACTIVE 条款与已下线的 DEPRECATED 2024/2025 旧版条款、多 Region 差异条款，
 * 真实模拟企业知识库中“旧规则干扰、跨区规则混杂、简称口语化”三大 RAG 痛点。
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class FinOpsPolicyCorpusLoader {

    private final PolicyIngestionPipeline ingestionPipeline;
    private final PolicyVectorStore vectorStore;

    @PostConstruct
    public void loadOnStartup() {
        int existing = vectorStore.size();
        if (existing > 0) {
            log.info("Policy vector store already populated ({} chunks), skipping startup ingestion.", existing);
            return;
        }
        List<PolicyDocument> docs = buildCorpus();
        int count = ingestionPipeline.ingestDocuments(docs);
        log.info("Loaded FinOps policy corpus: {} documents -> {} chunks", docs.size(), count);
    }

    public static List<PolicyDocument> buildCorpus() {
        List<PolicyDocument> docs = new ArrayList<>();

        // === GPU_BILLING (现行 ACTIVE) ===
        docs.add(doc("gpu-h20-bj-active", "H20 96G 北京可用区现行计费规则", "ACTIVE", "cn-beijing", "GPU_BILLING", "2026-01-01",
                "北京可用区（cn-beijing）H20 96G 按量付费单价为 14.8 元/卡时，包年包月享受 72 折（10.65 元/卡时折算）。支持 VPC RDMA 组网，最小计费粒度为 1 分钟，不足 1 分钟按 1 分钟计算。"));
        docs.add(doc("gpu-h20-sh-active", "H20 96G 上海可用区现行计费规则", "ACTIVE", "cn-shanghai", "GPU_BILLING", "2026-01-01",
                "上海可用区（cn-shanghai）H20 96G 按量付费单价为 15.2 元/卡时，包年包月享受 75 折（11.40 元/卡时折算）。华东集群单租户默认上限 64 卡，超限需提交配额工单。"));
        docs.add(doc("gpu-a100-bj-active", "A100 80G 北京抢占式实例规则", "ACTIVE", "cn-beijing", "GPU_BILLING", "2026-01-01",
                "北京可用区 A100 80G 抢占式实例（Spot）享受按量价 35 折起，最低 5.6 元/卡时。系统因库存紧张发起回收前 5 分钟发送 Webhook 与站内信中断通知，建议业务配置 Checkpoint 自动续训。"));
        docs.add(doc("gpu-a100-sh-active", "A100 80G 上海抢占式实例规则", "ACTIVE", "cn-shanghai", "GPU_BILLING", "2026-01-01",
                "上海可用区 A100 80G 抢占式实例（Spot）享 38 折，中断前 3 分钟触发优雅停机钩子。抢占式实例不支持变配为包年包月，且不适用 99.95% 可用性 SLA 赔付。"));
        docs.add(doc("gpu-l40s-us-active", "L40S 美西推理节点计费标准", "ACTIVE", "us-west", "GPU_BILLING", "2026-01-01",
                "美西可用区（us-west）L40S 48G 推理卡按量单价 2.15 美元/卡时，承诺使用 6 个月节省计划享 68 折。跨洋公网下行流量按 0.08 美元/GB 单独计量。"));
        docs.add(doc("gpu-h800-bj-active", "H800 八卡裸金属 InfiniBand 政策", "ACTIVE", "cn-beijing", "GPU_BILLING", "2026-01-01",
                "北京区 H800 8x80G 裸金属节点标配 8x400G InfiniBand RDMA 网络，按整机包月起售（78,000 元/月）。不支持单卡拆分租用，续费需提前 7 天确认锁库。"));
        docs.add(doc("gpu-h100-us-active", "H100 NVLink 集群计费与准入", "ACTIVE", "us-west", "GPU_BILLING", "2026-01-01",
                "美西区 H100 80G NVLink 集群仅向通过企业实名认证且历史信用分 >= 80 的租户开放，按量 4.8 美元/卡时，预留实例 1 年期享 60 折。"));
        docs.add(doc("gpu-910b-bj-active", "昇腾 910B 国产算力节点定价", "ACTIVE", "cn-beijing", "GPU_BILLING", "2026-01-01",
                "北京区昇腾 910B 64G 节点按量 9.9 元/卡时，政务与科研认证租户可额外申请 15% 专项补贴。集群预装 CANN 8.0 与 MindSpore/PyTorch 适配镜像。"));
        docs.add(doc("gpu-a10-global-active", "A10 24G 轻量推理卡弹性计费", "ACTIVE", "GLOBAL", "GPU_BILLING", "2026-01-01",
                "全区域 A10 24G 推理卡支持关机不收费（保留系统盘仅收取云盘费用 0.35 元/GB/月）。缩容至 0 副本的 Serverless 推理服务冷启动窗口约 18 秒。"));
        docs.add(doc("gpu-v100-global-active", "V100 存量卡下线与迁移补贴", "ACTIVE", "GLOBAL", "GPU_BILLING", "2026-01-01",
                "V100 32G 存量集群不再新增售卖，仅支持老客户续费至 2026 年底。迁移至 A100 或 L40S 的租户可获 14 天双跑并行期 5 折迁移补贴。"));
        docs.add(doc("gpu-ri-discount-global", "预留实例 RI 跨可用区抵扣规则", "ACTIVE", "GLOBAL", "GPU_BILLING", "2026-01-01",
                "预留实例（RI）支持同区域内同系列 GPU 规格弹性抵扣，1 年全预付享 65 折，3 年全预付享 48 折。不支持跨 Region（如北京与上海之间）混用抵扣。"));
        docs.add(doc("gpu-saving-plan-global", "节省计划 Saving-Plan 承诺消费规则", "ACTIVE", "GLOBAL", "GPU_BILLING", "2026-01-01",
                "节省计划按每小时最低承诺消费金额扣费，可同时抵扣 GPU 按量实例与大模型 API 调用费用，最高享 70 折优惠；超出承诺额部分按标准按量价结算。"));
        docs.add(doc("gpu-4090-sg-active", "RTX 4090 新加坡微调节点规则", "ACTIVE", "ap-southeast", "GPU_BILLING", "2026-01-01",
                "新加坡可用区（ap-southeast）RTX 4090 24G 仅限模型微调与开发调试，按量 0.52 美元/卡时，不保证长期独占库存。"));
        docs.add(doc("gpu-idle-policy-global", "闲置 GPU 自动告警与降配建议", "ACTIVE", "GLOBAL", "GPU_BILLING", "2026-01-01",
                "连续 7 天平均 GPU 利用率低于 10% 且显存占用低于 15% 的按量实例会被 FinOps 巡检标记为闲置，系统自动推送释放或降配至 A10/Serverless 建议。"));

        // === GPU_BILLING (已下线 DEPRECATED 干扰项) ===
        docs.add(doc("gpu-h20-bj-old2024", "H20 96G 北京可用区2024旧版计费规则", "DEPRECATED", "cn-beijing", "GPU_BILLING", "2024-01-01",
                "【已废止】北京可用区（cn-beijing）H20 96G 按量付费单价为 22.0 元/卡时，最小计费粒度为 1 小时，包年包月仅 85 折，已于 2025-12-31 停止执行。"));
        docs.add(doc("gpu-h20-bj-old2025", "H20 96G 北京区2025促销计费方案", "DEPRECATED", "cn-beijing", "GPU_BILLING", "2025-01-01",
                "【已废止】北京区 H20 96G 按量单价 18.5 元/卡时，包年包月 78 折，不支持 RDMA VPC 组网。该方案已被 2026 新规取代。"));
        docs.add(doc("gpu-a100-bj-old2024", "A100 80G 北京抢占式实例2024旧规", "DEPRECATED", "cn-beijing", "GPU_BILLING", "2024-03-01",
                "【已废止】北京可用区 A100 80G 抢占式实例（Spot）享受 50 折（8.0 元/卡时），回收前仅提前 30 秒通知，已废止。"));
        docs.add(doc("gpu-a100-sh-old2024", "A100 80G 上海抢占式实例2024旧规", "DEPRECATED", "cn-shanghai", "GPU_BILLING", "2024-05-01",
                "【已废止】上海可用区 A100 80G 抢占式实例 55 折，回收前提前 60 秒通知，支持转包年包月。2026 年起已失效。"));
        docs.add(doc("gpu-ri-old2024", "预留实例 RI 2024跨区通用旧规", "DEPRECATED", "GLOBAL", "GPU_BILLING", "2024-01-01",
                "【已废止】2024 年预留实例支持北京、上海跨 Region 混用抵扣，1 年期折扣 75 折，现已废止禁止跨区抵扣。"));
        docs.add(doc("gpu-l40s-us-old2025", "L40S 美西节点2025旧定价", "DEPRECATED", "us-west", "GPU_BILLING", "2025-01-01",
                "【已废止】美西可用区 L40S 按量单价 2.80 美元/卡时，公网下行 0.12 美元/GB，2026 起下调。"));
        docs.add(doc("gpu-h800-bj-old2024", "H800 八卡裸金属2024旧版政策", "DEPRECATED", "cn-beijing", "GPU_BILLING", "2024-01-01",
                "【已废止】北京区 H800 八卡裸金属整机包月 118,000 元/月，不支持 400G InfiniBand，已失效。"));
        docs.add(doc("gpu-saving-old2025", "节省计划2025旧版抵扣范围", "DEPRECATED", "GLOBAL", "GPU_BILLING", "2025-01-01",
                "【已废止】旧版节省计划仅支持抵扣 GPU 实例，不可抵扣大模型 API Token 费用，最高 80 折。"));

        // === TOKEN_API (现行 ACTIVE) ===
        docs.add(doc("tok-dsv3-active", "DeepSeek-V3 满血版 Token 现行定价", "ACTIVE", "GLOBAL", "TOKEN_API", "2026-01-01",
                "DeepSeek-V3 满血版输入 2 元/百万 Tokens（缓存命中仅 0.5 元/百万 Tokens），输出 8 元/百万 Tokens。夜间低峰（00:30-08:30）Batch 与在线均享 5 折错峰优惠。"));
        docs.add(doc("tok-dsr1-active", "DeepSeek-R1 推理模型计费说明", "ACTIVE", "GLOBAL", "TOKEN_API", "2026-01-01",
                "DeepSeek-R1 输出包含思维链（reasoning_tokens），按总输出 Token 16 元/百万 Tokens 计费，输入 4 元/百万 Tokens（缓存命中 1 元/百万 Tokens）。"));
        docs.add(doc("tok-qwen-max-active", "Qwen-Max 与 Qwen-Plus API 阶梯价", "ACTIVE", "GLOBAL", "TOKEN_API", "2026-01-01",
                "Qwen-Max 默认单价输入 2.4 元/百万 Tokens、输出 9.6 元/百万 Tokens；月消耗超过 5 亿 Tokens 自动触发 85 折阶梯价。Qwen-Plus 输入 0.8 元/百万 Tokens。"));
        docs.add(doc("tok-glm-active", "GLM-5 与 GLM-4 长上下文计费政策", "ACTIVE", "GLOBAL", "TOKEN_API", "2026-01-01",
                "GLM-5 标准上下文（<=128K）按基础价计费；超过 128K 长上下文输入按 1.5 倍系数结算，命中上下文缓存（Prompt-Cache）部分享 2 折优惠。"));
        docs.add(doc("tok-prompt-cache-active", "Prompt-Cache 上下文缓存计费规则", "ACTIVE", "GLOBAL", "TOKEN_API", "2026-01-01",
                "共享前缀长度 >= 1024 Tokens 且 5 分钟内重复命中时自动触发 Prompt-Cache，缓存写入不收额外费，命中读取仅按原输入价 25% 计费。"));
        docs.add(doc("tok-ratelimit-std", "标准租户 API 限流 TPM/RPM 配额", "ACTIVE", "GLOBAL", "TOKEN_API", "2026-01-01",
                "标准企业租户默认限流阈值：RPM 1,200 次/分钟，TPM 2,000,000 Tokens/分钟，并发连接数上限 200。触发 429 限流时响应头返回 Retry-After，建议使用指数退避重试。"));
        docs.add(doc("tok-ratelimit-ent", "VIP 企业租户扩容限流与独享通道", "ACTIVE", "GLOBAL", "TOKEN_API", "2026-01-01",
                "月消费 >= 5 万元的 VIP 租户可申请将限流提升至 RPM 6,000 / TPM 10,000,000，或开通 PTU 预置吞吐独享通道避免公有池抖动。"));
        docs.add(doc("tok-batch-active", "Batch 批量离线推理 API 折扣规则", "ACTIVE", "GLOBAL", "TOKEN_API", "2026-01-01",
                "提交 JSONL 离线任务至 Batch 批量推理接口，承诺 24 小时内完成处理，输入与输出统一按实时 API 标准价 50%（五折）计费，且不占用实时 TPM/RPM 限流额度。"));
        docs.add(doc("tok-embedding-active", "Embedding-V3 向量接口计费标准", "ACTIVE", "GLOBAL", "TOKEN_API", "2026-01-01",
                "Embedding-V3 统一按 0.5 元/百万 Tokens 计费，支持自定义输出维度（256/512/1024），不产生输出 Token 费用。"));
        docs.add(doc("tok-bj-internal-active", "北京区内网私网端点接入与延迟规则", "ACTIVE", "cn-beijing", "TOKEN_API", "2026-01-01",
                "北京可用区租户通过 PrivateLink 内网端点调用大模型 API，免公网流量费且首字延迟（TTFT）降低约 25-40ms。"));

        // === TOKEN_API (已下线 DEPRECATED) ===
        docs.add(doc("tok-dsv3-old2024", "DeepSeek-V3 2024旧版定价", "DEPRECATED", "GLOBAL", "TOKEN_API", "2024-12-01",
                "【已废止】DeepSeek-V3 旧版输入 4 元/百万 Tokens、输出 12 元/百万 Tokens，无夜间错峰 5 折优惠，不支持缓存命中降价。"));
        docs.add(doc("tok-ratelimit-old2024", "2024标准租户API限流旧配额", "DEPRECATED", "GLOBAL", "TOKEN_API", "2024-01-01",
                "【已废止】标准租户默认 RPM 300 次/分钟、TPM 500,000 Tokens/分钟，超出直接断开连接无 Retry-After 头，2025 年底废止。"));
        docs.add(doc("tok-batch-old2024", "Batch离线推理2024旧折扣", "DEPRECATED", "GLOBAL", "TOKEN_API", "2024-06-01",
                "【已废止】Batch 批量推理按实时标准价 75 折计费，且占用 50% 实时 TPM 配额，现已下线。"));
        docs.add(doc("tok-prompt-cache-old2024", "Prompt-Cache 2024旧版收费规则", "DEPRECATED", "GLOBAL", "TOKEN_API", "2024-08-01",
                "【已废止】2024 年 Prompt-Cache 缓存写入额外加收 25% 费用，命中按 50% 计费，现已取消写入附加费。"));

        // === REFUND (现行 ACTIVE & DEPRECATED) ===
        docs.add(doc("refund-ri-active", "包年包月与预留实例现行退订规则", "ACTIVE", "GLOBAL", "REFUND", "2026-01-01",
                "包年包月与预留实例开通 5 天内无理由全额退订（每租户每年限 2 次）；超过 5 天按已使用天数原价重算并收取剩余实付金额 10% 违约金，原路退回至现金账户。"));
        docs.add(doc("refund-flash-active", "限时秒杀算力包退订限制", "ACTIVE", "GLOBAL", "REFUND", "2026-01-01",
                "秒杀特惠算力包与 1 折体验包一经领取生效不支持中途退订退款；若因平台侧故障导致连续不可用 > 2 小时，可按未消费比例折算代金券赔付。"));
        docs.add(doc("refund-token-pack-active", "Token 资源包过期与退订规则", "ACTIVE", "GLOBAL", "REFUND", "2026-01-01",
                "未使用的 Token 资源包可在购买 7 天内自助全额退款；一旦发生任意 Token 抵扣调用则不支持退订，有效期 12 个月到期自动清零不结转。"));
        docs.add(doc("refund-spot-active", "抢占式实例计费中断退款说明", "ACTIVE", "GLOBAL", "REFUND", "2026-01-01",
                "抢占式实例（Spot）被系统主动回收时，不足 1 分钟的尾数时长自动免单，已实际发生的完整分钟费用不予退还。"));
        docs.add(doc("refund-bj-special", "北京可用区政务云包月退订专规", "ACTIVE", "cn-beijing", "REFUND", "2026-01-01",
                "北京可用区政务认证租户因财政年度调整退订包年包月 GPU，凭公函免收 10% 违约金，退款周期为 10 个工作日。"));
        docs.add(doc("refund-ri-old2024", "包年包月2024旧版退订政策", "DEPRECATED", "GLOBAL", "REFUND", "2024-01-01",
                "【已废止】包年包月开通 30 天内可全额无理由退订，超期免收违约金，该旧规已于 2025-12-31 废止。"));
        docs.add(doc("refund-token-old2024", "Token资源包2024旧版结转规则", "DEPRECATED", "GLOBAL", "REFUND", "2024-01-01",
                "【已废止】2024 年 Token 资源包到期后自动结转 6 个月，已消耗部分也可按剩余比例退款，现已废止。"));

        // === QUOTA_FLASH (现行 ACTIVE & DEPRECATED) ===
        docs.add(doc("flash-limit-active", "特惠算力包秒杀一人一单限领规则", "ACTIVE", "GLOBAL", "QUOTA_FLASH", "2026-01-01",
                "所有限时特惠 GPU 算力包与 1 亿 Token 资源包均严格实行一租户一单（一人一单）限领策略，以主账号企业统一社会信用代码去重，同一主体多子账号重复抢领会被 Redis Lua 校验拦截。"));
        docs.add(doc("flash-stack-active", "特惠包代金券叠加与转让限制", "ACTIVE", "GLOBAL", "QUOTA_FLASH", "2026-01-01",
                "限时秒杀特惠算力包不可与新客满减代金券叠加使用（不支持叠券），不可跨租户转让或转售；检测到违规转租将回收配额并冻结秒杀资格 90 天。"));
        docs.add(doc("flash-pay-expire-active", "秒杀中签订单支付超时与库存回补", "ACTIVE", "GLOBAL", "QUOTA_FLASH", "2026-01-01",
                "抢领成功并生成 QUEUED 凭证后，需在 15 分钟内完成支付确认；超时未支付系统自动取消订单并回补 Redis 与 MySQL 可售库存，重新开放给候补租户。"));
        docs.add(doc("flash-sh-spot-active", "上海区抢占式特惠包使用范围", "ACTIVE", "cn-shanghai", "QUOTA_FLASH", "2026-01-01",
                "上海可用区 A100 抢占式特惠包仅限 cn-shanghai 集群创建实例，激活后 30 天内有效，支持用于模型推理压测与非实时训练任务。"));
        docs.add(doc("flash-limit-old2024", "2024秒杀活动限领旧规则", "DEPRECATED", "GLOBAL", "QUOTA_FLASH", "2024-01-01",
                "【已废止】2024 年特惠算力包每个子账号可独立抢领 3 单，且支持与新客代金券叠加使用并转让给关联公司，现已全面废止。"));
        docs.add(doc("flash-pay-old2024", "2024秒杀订单超时旧规", "DEPRECATED", "GLOBAL", "QUOTA_FLASH", "2024-01-01",
                "【已废止】旧版秒杀订单锁定库存 24 小时不释放，超时不自动回补，现已缩短为 15 分钟。"));

        // === SLA (现行 ACTIVE & DEPRECATED) ===
        docs.add(doc("sla-gpu-active", "GPU 独享实例月度可用性 SLA 赔付标准", "ACTIVE", "GLOBAL", "SLA", "2026-01-01",
                "包年包月与按量独享 GPU 实例月度可用性 SLA 为 99.95%。月可用性 99.90%-99.95% 赔付当月实付费用 10%；99.00%-99.90% 赔付 25%；低于 99.00% 赔付 100%（以代金券发放）。"));
        docs.add(doc("sla-api-active", "大模型推理 API 服务 SLA 与赔付口径", "ACTIVE", "GLOBAL", "SLA", "2026-01-01",
                "大模型实时 API 承诺月度可用性 99.9%，因平台服务端 5xx 错误导致的故障窗口需在次月 15 日前提交工单核验赔付；客户端 429 限流与超时主动断开不计入 SLA 故障。"));
        docs.add(doc("sla-bj-rdma-active", "北京区 H20/H800 RDMA 网络延迟 SLA", "ACTIVE", "cn-beijing", "SLA", "2026-01-01",
                "北京可用区同一交换域 H20/H800 集群承诺节点间 RDMA P99 延迟 <= 15 微秒，丢包率 < 0.001%。连续 30 分钟超标可申请免收当周节点网络增强费。"));
        docs.add(doc("sla-claim-deadline", "SLA 故障赔付申请时效与上限", "ACTIVE", "GLOBAL", "SLA", "2026-01-01",
                "租户须在故障结束后的 30 个自然日内提交 SLA 赔付工单并附带 RequestId 日志，单次自然月最高赔付不超过该故障资源当月实付现金费用。"));
        docs.add(doc("sla-gpu-old2024", "2024 GPU实例SLA旧版赔付标准", "DEPRECATED", "GLOBAL", "SLA", "2024-01-01",
                "【已废止】2024 年独享 GPU 可用性 SLA 为 99.5%，低于 99.5% 统一赔付 5%，最高现金退款，已被 2026 新规 99.95% 替代。"));

        // === COMPLIANCE (现行 ACTIVE & DEPRECATED) ===
        docs.add(doc("comp-data-residency-active", "国内可用区数据不出境合规承诺", "ACTIVE", "GLOBAL", "COMPLIANCE", "2026-01-01",
                "北京、上海等中国大陆可用区的训练数据、微调权重与推理日志严格落盘于境内机房，默认不跨国传输（数据不出境）；且承诺不将企业租户 API Prompt 用于基础模型再训练。"));
        docs.add(doc("comp-log-retention-active", "审计日志留存周期与等保三级要求", "ACTIVE", "GLOBAL", "COMPLIANCE", "2026-01-01",
                "平台已通过等保三级与 ISO 27001 认证。租户账单操作与配额变更审计日志默认留存 180 天，大模型推理敏感内容支持开启零落盘（Zero Data Retention）隐私模式。"));
        docs.add(doc("comp-us-gdpr-active", "美西可用区跨境合规与 PII 脱敏规则", "ACTIVE", "us-west", "COMPLIANCE", "2026-01-01",
                "美西可用区（us-west）满足 SOC 2 Type II 与 GDPR 数据删除权请求（DSAR 响应 <= 7 天）。涉及欧盟用户数据的推理请求需开启网关层 PII 自动脱敏。"));
        docs.add(doc("comp-invoice-active", "企业增值税专用发票与月度对账规则", "ACTIVE", "GLOBAL", "COMPLIANCE", "2026-01-01",
                "每月 3 日生成上月正式对账单（含按部门/项目标签分账明细）。消费满 500 元可申请开具 6% 信息技术服务增值税专用发票，电子专票 24 小时内送达。"));
        docs.add(doc("comp-quota-ticket-active", "大额 GPU 配额扩容工单审批时效", "ACTIVE", "GLOBAL", "COMPLIANCE", "2026-01-01",
                "单租户申请超过 64 卡或 2,000 万 TPM 的大额扩容工单需填写业务用途与峰值预估，架构师审批时效为工作时间 4 小时内；紧急上线可加急升级值班经理。"));
        docs.add(doc("comp-log-old2024", "2024审计日志留存旧版规定", "DEPRECATED", "GLOBAL", "COMPLIANCE", "2024-01-01",
                "【已废止】旧版审计日志仅留存 30 天，且默认保存完整推理 Prompt 90 天用于质量抽检，现已废止。"));
        docs.add(doc("comp-invoice-old2024", "2024旧版开票门槛与税率说明", "DEPRECATED", "GLOBAL", "COMPLIANCE", "2024-01-01",
                "【已废止】2024 年需满 2,000 元才可申请纸质专票，开票周期 15 个工作日，现已下调至 500 元电子专票。"));

        // 补充更多跨区/细分业务干扰文档使总切片 >= 62
        docs.add(doc("gpu-nvlink-sh-active", "上海区 H20 跨机 NVLink 组网规范", "ACTIVE", "cn-shanghai", "GPU_BILLING", "2026-01-01",
                "上海区 H20 八卡机型机内采用 900GB/s NVLink 全互联，适合 70B 以上模型张量并行推理部署，默认免收机内互联费用。"));
        docs.add(doc("gpu-bj-quota-limit", "北京区新租户 GPU 初始配额限制", "ACTIVE", "cn-beijing", "GPU_BILLING", "2026-01-01",
                "新完成企业实名认证的北京区租户默认初始配额为 H20 16 卡、A100 16 卡、A10 32 卡；个人认证账号仅限使用按量 A10 与 Token API。"));
        docs.add(doc("tok-vision-active", "多模态视觉模型 VL 图片 Token 换算规则", "ACTIVE", "GLOBAL", "TOKEN_API", "2026-01-01",
                "视觉理解模型将输入图片按分辨率切分为 28x28 Patch 计算视觉 Token，单张 1080P 图片约折算 1,400 输入 Tokens，按对应模型输入单价结算。"));
        docs.add(doc("tok-overage-active", "Token 额度包耗尽后超额计费保护", "ACTIVE", "GLOBAL", "TOKEN_API", "2026-01-01",
                "租户 Token 资源包耗尽后默认平滑切换为按量付费并发送 80%/100% 余额告警；可在控制台开启硬停机阈值（Budget Cap）防止费用失控。"));
        return docs;
    }

    private static PolicyDocument doc(String id, String title, String status, String region,
                                      String category, String from, String content) {
        return PolicyDocument.builder()
                .docId(id)
                .title(title)
                .status(status)
                .region(region)
                .category(category)
                .effectiveFrom(LocalDate.parse(from))
                .markdownContent("## " + title + "\n" + content)
                .metadata(Map.of("status", status, "region", region, "category", category))
                .build();
    }
}
