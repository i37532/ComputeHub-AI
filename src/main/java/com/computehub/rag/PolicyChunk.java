package com.computehub.rag;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.time.LocalDate;
import java.util.List;
import java.util.Map;

@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class PolicyChunk {
    private String id;
    private String docId;
    private String title;
    private String content;
    private List<String> keywords;
    private String status;
    private String region;
    private String category;
    private LocalDate effectiveFrom;
    private LocalDate effectiveTo;
    private float[] embedding;
    private Map<String, Object> metadata;

    public String searchableText() {
        String kw = keywords == null ? "" : String.join(" ", keywords);
        return title + " " + kw + " " + content;
    }
}
