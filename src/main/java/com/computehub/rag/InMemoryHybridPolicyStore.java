package com.computehub.rag;

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

import java.util.*;
import java.util.concurrent.CopyOnWriteArrayList;

/**
 * memory / 离线评测模式下的双路混合检索存储：
 * 严格实现与 PGVector 相同的余弦相似度检索 + BM25 词频逆文档频率检索 + 元数据过滤语义。
 */
@Component
@ConditionalOnProperty(name = "computehub.infra.mode", havingValue = "memory", matchIfMissing = true)
public class InMemoryHybridPolicyStore implements PolicyVectorStore {

    private final List<IndexedChunk> store = new CopyOnWriteArrayList<>();
    private volatile Map<String, Integer> docFreq = Map.of();
    private volatile double avgDocLen = 1.0;

    @Override
    public synchronized void upsertAll(List<PolicyChunk> chunks) {
        Map<String, PolicyChunk> byId = new LinkedHashMap<>();
        for (IndexedChunk existing : store) {
            byId.put(existing.chunk.getId(), existing.chunk);
        }
        for (PolicyChunk chunk : chunks) {
            byId.put(chunk.getId(), chunk);
        }

        List<IndexedChunk> rebuilt = new ArrayList<>();
        Map<String, Integer> df = new HashMap<>();
        long totalLen = 0;
        for (PolicyChunk c : byId.values()) {
            List<String> tokens = BilingualTokenizer.tokenize(c.searchableText());
            Map<String, Integer> tf = new HashMap<>();
            for (String t : tokens) {
                tf.merge(t, 1, Integer::sum);
            }
            for (String uniq : tf.keySet()) {
                df.merge(uniq, 1, Integer::sum);
            }
            totalLen += tokens.size();
            rebuilt.add(new IndexedChunk(c, tf, tokens.size()));
        }
        store.clear();
        store.addAll(rebuilt);
        this.docFreq = df;
        this.avgDocLen = rebuilt.isEmpty() ? 1.0 : (double) totalLen / rebuilt.size();
    }

    @Override
    public List<RetrievedChunk> vectorSearch(float[] queryVector, MetadataFilter filter, int topK) {
        List<RetrievedChunk> hits = new ArrayList<>();
        for (IndexedChunk ic : store) {
            if (filter != null && !filter.matches(ic.chunk)) {
                continue;
            }
            double sim = DeterministicHybridEmbeddingClient.cosineSimilarity(queryVector, ic.chunk.getEmbedding());
            hits.add(RetrievedChunk.builder().chunk(ic.chunk).score(sim).vectorScore(sim).build());
        }
        hits.sort(Comparator.comparingDouble(RetrievedChunk::getVectorScore).reversed());
        return hits.size() > topK ? hits.subList(0, topK) : hits;
    }

    @Override
    public List<RetrievedChunk> keywordSearch(String queryText, MetadataFilter filter, int topK) {
        List<String> qTokens = BilingualTokenizer.tokenize(queryText);
        if (qTokens.isEmpty()) {
            return List.of();
        }
        int totalDocs = Math.max(1, store.size());
        double k1 = 1.5;
        double b = 0.75;
        Map<String, Integer> dfSnapshot = this.docFreq;
        double avgLen = this.avgDocLen;

        List<RetrievedChunk> hits = new ArrayList<>();
        for (IndexedChunk ic : store) {
            if (filter != null && !filter.matches(ic.chunk)) {
                continue;
            }
            double bm25 = 0.0;
            for (String qt : qTokens) {
                int tf = ic.tf.getOrDefault(qt, 0);
                if (tf == 0) continue;
                int df = dfSnapshot.getOrDefault(qt, 0);
                double idf = Math.log(1.0 + (totalDocs - df + 0.5) / (df + 0.5));
                double denom = tf + k1 * (1.0 - b + b * (ic.len / avgLen));
                bm25 += idf * ((tf * (k1 + 1.0)) / denom);
            }
            if (bm25 > 0.0) {
                hits.add(RetrievedChunk.builder().chunk(ic.chunk).score(bm25).bm25Score(bm25).build());
            }
        }
        hits.sort(Comparator.comparingDouble(RetrievedChunk::getBm25Score).reversed());
        return hits.size() > topK ? hits.subList(0, topK) : hits;
    }

    @Override
    public int size() {
        return store.size();
    }

    private record IndexedChunk(PolicyChunk chunk, Map<String, Integer> tf, int len) {}
}
