package com.computehub.rag;

import com.computehub.config.ComputeHubProperties;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertTrue;

class RagEvaluationBenchmarkTest {

    record EvalCase(String query, String expectedDocId, Map<String, String> prefs) {}

    @Test
    void evaluateHybridRagVsNaiveVectorSearch() {
        ComputeHubProperties props = new ComputeHubProperties();
        EmbeddingClient embedding = new DeterministicHybridEmbeddingClient();
        InMemoryHybridPolicyStore store = new InMemoryHybridPolicyStore();
        PolicyIngestionPipeline pipeline = new PolicyIngestionPipeline(new PolicyChunker(), new KeywordEnricher(), embedding, store);
        int chunks = pipeline.ingestDocuments(FinOpsPolicyCorpusLoader.buildCorpus());

        HybridPolicyRetriever retriever = new HybridPolicyRetriever(embedding, store, new QueryRewriter(), props);

        List<EvalCase> cases = List.of(
                // 1-12: 强干扰场景（库中同时存在 2024/2025 DEPRECATED 同名规则和跨区域差异规则）
                new EvalCase("北京区H20按量多少钱一小时", "gpu-h20-bj-active", Map.of()),
                new EvalCase("上海区H20包年包月几折", "gpu-h20-sh-active", Map.of()),
                new EvalCase("北京抢占卡A100回收前多久通知", "gpu-a100-bj-active", Map.of()),
                new EvalCase("上海区A100抢占式中断前几分钟发钩子", "gpu-a100-sh-active", Map.of()),
                new EvalCase("美西L40S推理卡按量美元单价", "gpu-l40s-us-active", Map.of()),
                new EvalCase("北京H800八卡裸金属整机包月价格", "gpu-h800-bj-active", Map.of()),
                new EvalCase("美西H100 NVLink集群准入信用分要求", "gpu-h100-us-active", Map.of()),
                new EvalCase("北京昇腾910B科研补贴比例", "gpu-910b-bj-active", Map.of()),
                new EvalCase("预留实例RI能不能北京上海跨区抵扣", "gpu-ri-discount-global", Map.of()),
                new EvalCase("省钱计划Saving-Plan能不能抵扣大模型API", "gpu-saving-plan-global", Map.of()),
                new EvalCase("新加坡4090微调卡多少钱", "gpu-4090-sg-active", Map.of()),
                new EvalCase("连续7天闲置GPU利用率低于多少会告警", "gpu-idle-policy-global", Map.of()),

                // 13-22: Token API 规则（口语别名 + 2024旧规干扰）
                new EvalCase("满血V3夜间错峰打几折", "tok-dsv3-active", Map.of()),
                new EvalCase("R1推理模型输出思维链怎么计费", "tok-dsr1-active", Map.of()),
                new EvalCase("Qwen-Max月消耗超5亿Token阶梯价几折", "tok-qwen-max-active", Map.of()),
                new EvalCase("GLM-5超过128K长上下文倍率多少", "tok-glm-active", Map.of()),
                new EvalCase("缓存打折Prompt-Cache写入收不收费", "tok-prompt-cache-active", Map.of()),
                new EvalCase("标准租户爆并发限速RPM和TPM是多少", "tok-ratelimit-std", Map.of()),
                new EvalCase("VIP企业租户月消费5万怎么提高限流", "tok-ratelimit-ent", Map.of()),
                new EvalCase("批量打折Batch离线推理API享几折", "tok-batch-active", Map.of()),
                new EvalCase("Embedding-V3向量接口每百万多少钱", "tok-embedding-active", Map.of()),
                new EvalCase("北京内网PrivateLink调用大模型降多少延迟", "tok-bj-internal-active", Map.of()),

                // 23-28: 退订与退款规则（口语“退钱”+旧规30天干扰）
                new EvalCase("包年包月开通几天内可以无理由退钱", "refund-ri-active", Map.of()),
                new EvalCase("限时秒杀特惠算力包能不能中途退款", "refund-flash-active", Map.of()),
                new EvalCase("Token资源包没用几天内可以退订过期结转吗", "refund-token-pack-active", Map.of()),
                new EvalCase("抢占卡被系统回收尾数时长怎么退", "refund-spot-active", Map.of()),
                new EvalCase("北京政务云包月退订免违约金吗", "refund-bj-special", Map.of()),
                new EvalCase("V100存量卡迁移到A100有什么补贴", "gpu-v100-global-active", Map.of()),

                // 29-33: 秒杀活动规则
                new EvalCase("特惠算力包抢包是不是一人一单", "flash-limit-active", Map.of()),
                new EvalCase("秒杀算力包能不能叠券或者转让", "flash-stack-active", Map.of()),
                new EvalCase("秒杀中签订单超时多久自动取消回补库存", "flash-pay-expire-active", Map.of()),
                new EvalCase("上海区A100抢占式特惠包有效期几天", "flash-sh-spot-active", Map.of()),
                new EvalCase("Token额度包耗尽会不会硬停机", "tok-overage-active", Map.of()),

                // 34-40: SLA 与合规规则 + 长期偏好补全缺省 Region
                new EvalCase("独享GPU挂了赔多少SLA可用性是多少", "sla-gpu-active", Map.of()),
                new EvalCase("大模型API服务端5xx掉线赔付怎么算", "sla-api-active", Map.of()),
                new EvalCase("北京H20 RDMA延迟SLA是多少微秒", "sla-bj-rdma-active", Map.of()),
                new EvalCase("国内可用区数据不出境合规承诺", "comp-data-residency-active", Map.of()),
                new EvalCase("审计日志留存多少天等保三级", "comp-log-retention-active", Map.of()),
                new EvalCase("企业开票满多少钱开6%增值税专票", "comp-invoice-active", Map.of()),
                new EvalCase("H20包年包月按量多少钱", "gpu-h20-bj-active", Map.of("preferred_region", "cn-beijing"))
        );

        int naiveTop1 = 0, naiveTop3 = 0;
        int hybridTop1 = 0, hybridTop3 = 0;
        double hybridMrr = 0.0;
        int naiveStaleHits = 0;

        for (EvalCase ec : cases) {
            List<RetrievedChunk> naive = retriever.naiveVectorSearch(ec.query(), 3);
            if (!naive.isEmpty() && naive.get(0).getChunk().getDocId().equals(ec.expectedDocId())) naiveTop1++;
            if (!naive.isEmpty() && "DEPRECATED".equals(naive.get(0).getChunk().getStatus())) naiveStaleHits++;
            if (naive.stream().anyMatch(h -> h.getChunk().getDocId().equals(ec.expectedDocId()))) naiveTop3++;

            List<RetrievedChunk> hybrid = retriever.retrieve(ec.query(), ec.prefs(), 3);
            if (!hybrid.isEmpty() && hybrid.get(0).getChunk().getDocId().equals(ec.expectedDocId())) hybridTop1++;
            if (hybrid.stream().anyMatch(h -> h.getChunk().getDocId().equals(ec.expectedDocId()))) hybridTop3++;

            for (int r = 0; r < hybrid.size(); r++) {
                if (hybrid.get(r).getChunk().getDocId().equals(ec.expectedDocId())) {
                    hybridMrr += 1.0 / (r + 1);
                    break;
                }
            }
        }

        double n1 = naiveTop1 * 100.0 / cases.size();
        double n3 = naiveTop3 * 100.0 / cases.size();
        double h1 = hybridTop1 * 100.0 / cases.size();
        double h3 = hybridTop3 * 100.0 / cases.size();
        double mrr = hybridMrr / cases.size();

        System.out.printf("RAG_BENCHMARK corpusChunks=%d queries=%d naiveTop1=%.1f%% (%d/%d) naiveTop3=%.1f%% naiveStaleTop1=%d hybridTop1=%.1f%% (%d/%d) hybridTop3=%.1f%% hybridMRR=%.3f%n",
                chunks, cases.size(), n1, naiveTop1, cases.size(), n3, naiveStaleHits, h1, hybridTop1, cases.size(), h3, mrr);

        assertTrue(h1 >= 85.0, "Expected Hybrid RAG Top-1 >= 85%, got " + h1);
        assertTrue(h1 > n1, "Expected Hybrid RAG Top-1 > Naive Top-1");
    }
}
