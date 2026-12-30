package com.computehub.memory;

import com.computehub.config.ComputeHubProperties;
import org.junit.jupiter.api.Test;

import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

class TieredMemoryServiceTest {

    @Test
    void shouldCompressAsyncWhenExceedingThresholdAndPersistLongTermPreferences() throws Exception {
        ComputeHubProperties props = new ComputeHubProperties();
        props.getMemory().setWindowSize(4);
        props.getMemory().setCompressThreshold(6);
        TieredMemoryService memory = new TieredMemoryService(props);

        for (int i = 1; i <= 10; i++) {
            memory.recordMessage("sess-A", "tenant-88", "user",
                    "第" + i + "轮：我主要用北京区的 H20 卡，成本优先，想用 DeepSeek-V3。");
        }
        memory.flushAsyncCompressor();

        assertEquals(4, memory.getWindowSize("sess-A"));
        assertTrue(memory.getAsyncCompressCount() >= 1);
        assertNotNull(memory.getSummary("sess-A"));
        assertTrue(memory.getSummary("sess-A").getCompressedTurns() >= 6);

        // 换一个全新会话 sess-B，仍可自动带出 L3 长期偏好
        Map<String, String> prefs = memory.getLongTermPreferences("tenant-88");
        assertEquals("cn-beijing", prefs.get("preferred_region"));
        assertEquals("H20", prefs.get("preferred_gpu"));
        assertEquals("DeepSeek-V3", prefs.get("preferred_model"));
        assertEquals("COST_FIRST", prefs.get("cost_priority"));

        String prompt = memory.buildContextPrompt("sess-B", "tenant-88");
        assertTrue(prompt.contains("cn-beijing"));
    }
}
