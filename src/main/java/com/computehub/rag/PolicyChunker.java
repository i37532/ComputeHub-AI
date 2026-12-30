package com.computehub.rag;

import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.List;

/**
 * 按 Markdown 标题层级与最大长度切分文档，保留父标题上下文避免语义丢失。
 */
@Component
public class PolicyChunker {

    private static final int MAX_CHARS = 360;

    public List<PolicyChunk> chunk(PolicyDocument doc) {
        List<PolicyChunk> chunks = new ArrayList<>();
        String content = doc.getMarkdownContent() == null ? "" : doc.getMarkdownContent().trim();
        if (content.isEmpty()) {
            return chunks;
        }
        String[] sections = content.split("(?m)^##\\s+");
        int idx = 0;
        for (String sec : sections) {
            String trimmed = sec.trim();
            if (trimmed.isEmpty()) continue;
            String sectionTitle = doc.getTitle();
            String body = trimmed;
            if (trimmed.contains("\n")) {
                int nl = trimmed.indexOf('\n');
                String head = trimmed.substring(0, nl).replaceFirst("^#+\\s*", "").trim();
                if (!head.isEmpty() && head.length() <= 64) {
                    sectionTitle = doc.getTitle() + " - " + head;
                    body = trimmed.substring(nl + 1).trim();
                }
            }
            if (body.length() <= MAX_CHARS) {
                idx++;
                chunks.add(buildChunk(doc, idx, sectionTitle, body));
            } else {
                int start = 0;
                while (start < body.length()) {
                    int end = Math.min(body.length(), start + MAX_CHARS);
                    String slice = body.substring(start, end).trim();
                    if (!slice.isEmpty()) {
                        idx++;
                        chunks.add(buildChunk(doc, idx, sectionTitle, slice));
                    }
                    if (end == body.length()) break;
                    start = Math.max(end - 40, start + 1);
                }
            }
        }
        return chunks;
    }

    private PolicyChunk buildChunk(PolicyDocument doc, int idx, String title, String content) {
        return PolicyChunk.builder()
                .id(doc.getDocId() + "#c" + idx)
                .docId(doc.getDocId())
                .title(title)
                .content(content)
                .keywords(List.of())
                .status(doc.getStatus())
                .region(doc.getRegion())
                .category(doc.getCategory())
                .effectiveFrom(doc.getEffectiveFrom())
                .effectiveTo(doc.getEffectiveTo())
                .metadata(doc.getMetadata())
                .build();
    }
}
