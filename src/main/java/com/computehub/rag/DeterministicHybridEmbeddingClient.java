package com.computehub.rag;

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

import java.util.List;

/**
 * 确定性 256 维稠密特征向量编码器（memory / 离线评测模式）：
 * 使用双哈希符号投影（Feature Hashing / Signed Random Projection）将中英文 n-gram 映射到 256 维 L2 归一化向量，
 * 支持余弦相似度检索且无外部 API 依赖。
 */
@Component
@ConditionalOnProperty(name = "computehub.infra.mode", havingValue = "memory", matchIfMissing = true)
public class DeterministicHybridEmbeddingClient implements EmbeddingClient {

    public static final int DIM = 256;

    @Override
    public float[] embed(String text) {
        float[] vec = new float[DIM];
        if (text == null || text.isBlank()) {
            return vec;
        }
        List<String> tokens = BilingualTokenizer.tokenize(text);
        for (String tok : tokens) {
            int h1 = fnv1a(tok, 0x811c9dc5);
            int h2 = fnv1a(tok, 0x9e3779b9);
            int idx = Math.floorMod(h1, DIM);
            float sign = ((h2 & 1) == 0) ? 1.0f : -1.0f;
            float weight = isAsciiEntity(tok) ? 1.8f : (tok.length() >= 3 ? 1.25f : 1.0f);
            vec[idx] += sign * weight;
        }
        l2Normalize(vec);
        return vec;
    }

    @Override
    public int dimensions() {
        return DIM;
    }

    public static double cosineSimilarity(float[] a, float[] b) {
        if (a == null || b == null || a.length != b.length) {
            return 0.0;
        }
        double dot = 0.0, na = 0.0, nb = 0.0;
        for (int i = 0; i < a.length; i++) {
            dot += a[i] * b[i];
            na += a[i] * a[i];
            nb += b[i] * b[i];
        }
        if (na == 0.0 || nb == 0.0) {
            return 0.0;
        }
        return dot / (Math.sqrt(na) * Math.sqrt(nb));
    }

    private static void l2Normalize(float[] v) {
        double norm = 0.0;
        for (float x : v) {
            norm += x * x;
        }
        if (norm > 0.0) {
            float inv = (float) (1.0 / Math.sqrt(norm));
            for (int i = 0; i < v.length; i++) {
                v[i] *= inv;
            }
        }
    }

    private static int fnv1a(String s, int seed) {
        int h = seed;
        for (int i = 0; i < s.length(); i++) {
            h ^= s.charAt(i);
            h *= 0x01000193;
        }
        return h;
    }

    private static boolean isAsciiEntity(String tok) {
        return tok.matches("[a-z0-9][a-z0-9_.-]*") && tok.length() >= 2;
    }
}
