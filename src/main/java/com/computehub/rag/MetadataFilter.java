package com.computehub.rag;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class MetadataFilter {
    private String status;
    private String region;
    private String category;

    public boolean matches(PolicyChunk chunk) {
        if (status != null && !status.isBlank() && !status.equalsIgnoreCase(chunk.getStatus())) {
            return false;
        }
        if (region != null && !region.isBlank()) {
            boolean regionOk = region.equalsIgnoreCase(chunk.getRegion())
                    || "GLOBAL".equalsIgnoreCase(chunk.getRegion());
            if (!regionOk) {
                return false;
            }
        }
        if (category != null && !category.isBlank() && !category.equalsIgnoreCase(chunk.getCategory())) {
            return false;
        }
        return true;
    }
}
