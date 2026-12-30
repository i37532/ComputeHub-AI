package com.computehub.rag;

import java.util.*;

/**
 * 面向中英文混合云算力/FinOps 领域的高效轻量分词器：
 * - 英文/数字/型号 token（如 h20, a100, cn-beijing, deepseek-v3, sla, 99.95）
 * - 中文 2-gram / 3-gram 切分 + 过滤停用词
 */
public final class BilingualTokenizer {

    private static final Set<String> STOP_WORDS = Set.of(
            "的", "了", "吗", "呢", "是", "在", "和", "与", "或", "及", "对", "请", "问",
            "一下", "怎么", "什么", "多少", "可以", "如何", "我们", "你们", "当前", "现在",
            "帮我", "查看", "查询", "一个", "这个", "那个", "关于", "需要", "是否"
    );

    private BilingualTokenizer() {}

    public static List<String> tokenize(String text) {
        if (text == null || text.isBlank()) {
            return List.of();
        }
        String normalized = text.toLowerCase(Locale.ROOT);
        List<String> tokens = new ArrayList<>();

        StringBuilder ascii = new StringBuilder();
        StringBuilder cjk = new StringBuilder();

        for (int i = 0; i < normalized.length(); i++) {
            char ch = normalized.charAt(i);
            if ((ch >= 'a' && ch <= 'z') || (ch >= '0' && ch <= '9') || ch == '-' || ch == '_' || ch == '.') {
                flushCjk(cjk, tokens);
                ascii.append(ch);
            } else if (isCjk(ch)) {
                flushAscii(ascii, tokens);
                cjk.append(ch);
            } else {
                flushAscii(ascii, tokens);
                flushCjk(cjk, tokens);
            }
        }
        flushAscii(ascii, tokens);
        flushCjk(cjk, tokens);
        return tokens;
    }

    private static void flushAscii(StringBuilder sb, List<String> out) {
        if (sb.length() == 0) return;
        String token = sb.toString().replaceAll("^[-_.]+|[-_.]+$", "");
        sb.setLength(0);
        if (token.length() >= 1 && !STOP_WORDS.contains(token)) {
            out.add(token);
            if (token.contains("-")) {
                for (String part : token.split("-")) {
                    if (!part.isBlank() && part.length() >= 2) {
                        out.add(part);
                    }
                }
            }
        }
    }

    private static void flushCjk(StringBuilder sb, List<String> out) {
        if (sb.length() == 0) return;
        String s = sb.toString();
        sb.setLength(0);
        if (s.length() == 1) {
            if (!STOP_WORDS.contains(s)) {
                out.add(s);
            }
            return;
        }
        for (int i = 0; i < s.length() - 1; i++) {
            String bg = s.substring(i, i + 2);
            if (!STOP_WORDS.contains(bg)) {
                out.add(bg);
            }
        }
        for (int i = 0; i < s.length() - 2; i++) {
            out.add(s.substring(i, i + 3));
        }
    }

    private static boolean isCjk(char ch) {
        return ch >= 0x4E00 && ch <= 0x9FFF;
    }
}
