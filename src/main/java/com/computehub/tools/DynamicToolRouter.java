package com.computehub.tools;

import com.computehub.config.ComputeHubProperties;
import com.computehub.rag.BilingualTokenizer;
import com.computehub.rag.DeterministicHybridEmbeddingClient;
import com.computehub.rag.EmbeddingClient;
import jakarta.annotation.PostConstruct;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

import java.util.*;

/**
 * 工具动态路由与 Prompt 瘦身引擎：
 * - 第一级：仅常驻 4 个核心工具（含 searchTools 元工具）
 * - 第二级：基于语义向量相似度 + BM25 关键词双路检索 + RRF 融合，从 32 个扩展工具中按需拉取 Top-K Schema
 */
@Service
@RequiredArgsConstructor
public class DynamicToolRouter {

    private final FinOpsToolRegistry toolRegistry;
    private final EmbeddingClient embeddingClient;
    private final ComputeHubProperties properties;

    private final List<IndexedTool> index = new ArrayList<>();
    private Map<String, Integer> docFreq = Map.of();
    private double avgDocLen = 1.0;

    @PostConstruct
    public synchronized void buildIndex() {
        index.clear();
        Map<String, Integer> df = new HashMap<>();
        long totalLen = 0;
        for (FinOpsTool tool : toolRegistry.getExtensionTools()) {
            String text = tool.searchableText();
            float[] vec = embeddingClient.embed(text);
            List<String> tokens = BilingualTokenizer.tokenize(text);
            Map<String, Integer> tf = new HashMap<>();
            for (String t : tokens) {
                tf.merge(t, 1, Integer::sum);
            }
            for (String uniq : tf.keySet()) {
                df.merge(uniq, 1, Integer::sum);
            }
            totalLen += tokens.size();
            index.add(new IndexedTool(tool, vec, tf, tokens.size()));
        }
        this.docFreq = df;
        this.avgDocLen = index.isEmpty() ? 1.0 : (double) totalLen / index.size();
    }

    public List<FinOpsTool> searchTools(String query, int topK) {
        if (index.isEmpty()) {
            buildIndex();
        }
        int k = topK <= 0 ? properties.getToolRouter().getDefaultTopK() : topK;
        int rrfK = properties.getToolRouter().getRrfK();

        float[] qVec = embeddingClient.embed(query);
        List<String> qTokens = BilingualTokenizer.tokenize(query);

        // 路 1：语义向量排序
        List<ScoredTool> vecRank = new ArrayList<>();
        for (IndexedTool it : index) {
            double sim = DeterministicHybridEmbeddingClient.cosineSimilarity(qVec, it.vector);
            vecRank.add(new ScoredTool(it.tool, sim));
        }
        vecRank.sort(Comparator.comparingDouble(ScoredTool::score).reversed());

        // 路 2：BM25 关键词排序
        int totalDocs = Math.max(1, index.size());
        double k1 = 1.5, b = 0.75;
        List<ScoredTool> kwRank = new ArrayList<>();
        for (IndexedTool it : index) {
            double bm25 = 0.0;
            for (String qt : qTokens) {
                int tf = it.tf.getOrDefault(qt, 0);
                if (tf == 0) continue;
                int df = docFreq.getOrDefault(qt, 0);
                double idf = Math.log(1.0 + (totalDocs - df + 0.5) / (df + 0.5));
                bm25 += idf * ((tf * (k1 + 1.0)) / (tf + k1 * (1.0 - b + b * (it.len / avgDocLen))));
            }
            if (bm25 > 0.0) {
                kwRank.add(new ScoredTool(it.tool, bm25));
            }
        }
        kwRank.sort(Comparator.comparingDouble(ScoredTool::score).reversed());

        // RRF 融合
        Map<String, FinOpsTool> byName = new LinkedHashMap<>();
        Map<String, Double> rrf = new HashMap<>();
        for (int i = 0; i < vecRank.size(); i++) {
            FinOpsTool t = vecRank.get(i).tool;
            byName.put(t.getName(), t);
            rrf.merge(t.getName(), 1.0 / (rrfK + i + 1), Double::sum);
        }
        for (int i = 0; i < kwRank.size(); i++) {
            FinOpsTool t = kwRank.get(i).tool;
            byName.put(t.getName(), t);
            rrf.merge(t.getName(), 1.4 / (rrfK + i + 1), Double::sum);
        }

        return rrf.entrySet().stream()
                .sorted(Map.Entry.<String, Double>comparingByValue().reversed())
                .limit(k)
                .map(e -> byName.get(e.getKey()))
                .toList();
    }

    /**
     * 估算单轮 Tool Schema 注入的 Token 消耗（按中英文混合经验系数：ASCII ~3.8 字符/token，中文 ~1.5 字符/token）。
     */
    public int estimateSchemaTokens(Collection<FinOpsTool> tools) {
        double tokens = 0.0;
        for (FinOpsTool t : tools) {
            String schema = t.compactSchemaPrompt();
            for (int i = 0; i < schema.length(); i++) {
                char c = schema.charAt(i);
                tokens += (c >= 0x4E00 && c <= 0x9FFF) ? (1.0 / 1.5) : (1.0 / 3.8);
            }
            tokens += 6; // 工具边界结构开销
        }
        return (int) Math.ceil(tokens);
    }

    private record IndexedTool(FinOpsTool tool, float[] vector, Map<String, Integer> tf, int len) {}
    private record ScoredTool(FinOpsTool tool, double score) {}
}
