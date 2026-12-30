package com.computehub.rag;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.time.LocalDate;
import java.util.Map;

@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class PolicyDocument {
    private String docId;
    private String title;
    private String markdownContent;
    private String status;      // ACTIVE | DEPRECATED
    private String region;      // cn-beijing | cn-shanghai | us-west | GLOBAL
    private String category;    // GPU_BILLING | TOKEN_API | QUOTA_FLASH | SLA | COMPLIANCE | REFUND
    private LocalDate effectiveFrom;
    private LocalDate effectiveTo;
    private Map<String, Object> metadata;
}
