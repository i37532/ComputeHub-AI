package com.computehub;

import com.computehub.agent.AgentOrchestratorService;
import com.computehub.agent.AgentResponse;
import com.computehub.agent.AgentState;
import com.computehub.quota.QuotaClaimService;
import com.computehub.quota.QuotaPackageCacheService;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;

import static org.junit.jupiter.api.Assertions.*;

@SpringBootTest
class ComputeHubApplicationSmokeTest {

    @Autowired
    private AgentOrchestratorService orchestratorService;

    @Autowired
    private QuotaPackageCacheService cacheService;

    @Autowired
    private QuotaClaimService claimService;

    @Test
    void contextLoadsAndCoreFlowsWork() {
        AgentResponse resp = orchestratorService.chat("smoke-s1", "smoke-t1", "北京区H20按量计费规则是什么", null);
        assertEquals(AgentState.FINISHED, resp.getState());
        assertNotNull(resp.getAnswer());
        assertTrue(resp.getSteps().get(0).getObservation().contains("14.8"));

        assertTrue(cacheService.getPackage(1001L).isPresent());
        claimService.warmUp(1001L, 5);
        assertTrue(claimService.claim(1001L, "smoke-t1").isSuccess());
        assertEquals("DUPLICATE_CLAIM", claimService.claim(1001L, "smoke-t1").getCode());
    }
}
