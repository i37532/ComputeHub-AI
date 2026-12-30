package com.computehub.quota;

import com.computehub.config.ComputeHubProperties;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.*;

class QuotaConcurrencyAndCacheTest {

    @Test
    void shouldPreventOversellAndDuplicateClaimUnder100ConcurrentRequests() throws Exception {
        ComputeHubProperties props = new ComputeHubProperties();
        InMemoryQuotaRepository repo = new InMemoryQuotaRepository();
        repo.seed();
        repo.resetPackageStock(1001L, 20);

        InMemoryQuotaStockGate stockGate = new InMemoryQuotaStockGate();
        stockGate.warmUpStock(1001L, 20);

        CompensationService comp = new CompensationService(props);
        InMemoryQuotaEventPublisher publisher = new InMemoryQuotaEventPublisher(repo);
        QuotaClaimService claimService = new QuotaClaimService(stockGate, publisher, repo, comp);

        int threads = 100;
        ExecutorService pool = Executors.newFixedThreadPool(32);
        CountDownLatch start = new CountDownLatch(1);
        CountDownLatch done = new CountDownLatch(threads);
        AtomicInteger success = new AtomicInteger();
        AtomicInteger duplicate = new AtomicInteger();
        AtomicInteger outOfStock = new AtomicInteger();

        for (int i = 0; i < threads; i++) {
            // 故意让前 40 个请求集中在 20 个租户（每租户并发抢 2 次），后 60 个请求来自 60 个新租户
            String tenantId = (i < 40) ? ("tenant-dup-" + (i % 20)) : ("tenant-u-" + i);
            pool.submit(() -> {
                try {
                    start.await();
                    QuotaClaimService.ClaimResult res = claimService.claim(1001L, tenantId);
                    if (res.isSuccess()) success.incrementAndGet();
                    else if ("DUPLICATE_CLAIM".equals(res.getCode())) duplicate.incrementAndGet();
                    else if ("OUT_OF_STOCK".equals(res.getCode())) outOfStock.incrementAndGet();
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                } finally {
                    done.countDown();
                }
            });
        }
        start.countDown();
        assertTrue(done.await(10, TimeUnit.SECONDS));
        pool.shutdown();

        Map<String, Object> recon = claimService.reconcileStock(1001L);
        System.out.printf("QUOTA_CONCURRENCY_TEST threads=%d stock=20 success=%d duplicate=%d outOfStock=%d reconcile=%s%n",
                threads, success.get(), duplicate.get(), outOfStock.get(), recon);

        assertEquals(20, success.get());
        assertEquals(20, repo.countOrdersByPackage(1001L));
        assertEquals(20, repo.countDistinctTenantsByPackage(1001L));
        assertEquals(0, stockGate.currentStock(1001L));
        assertEquals(0, repo.findById(1001L).orElseThrow().getAvailableStock());
        assertEquals(true, recon.get("consistent"));
    }

    @Test
    void shouldUseMultiLevelCacheNullGuardDelayedDoubleDeleteAndCompensation() throws Exception {
        ComputeHubProperties props = new ComputeHubProperties();
        props.getQuota().setDelayedDoubleDeleteMs(80L);

        InMemoryQuotaRepository repo = new InMemoryQuotaRepository();
        repo.seed();
        InMemoryQuotaCacheStore l2 = new InMemoryQuotaCacheStore();
        CompensationService comp = new CompensationService(props);
        ObjectMapper mapper = new ObjectMapper().findAndRegisterModules();
        QuotaPackageCacheService cacheService = new QuotaPackageCacheService(repo, l2, comp, mapper, props);

        // 1. 首次读回源 DB 并写入 L2 + L1，后续读命中 L1 Caffeine
        assertTrue(cacheService.getPackage(1001L).isPresent());
        assertTrue(l2.get("computehub:quota:pkg:1001").isPresent());
        assertTrue(cacheService.getPackage(1001L).isPresent());
        assertTrue((Long) cacheService.getCacheStats().get("l1HitCount") >= 1L);

        // 2. 不存在的 ID 写空值占位防缓存穿透
        assertEquals(Optional.empty(), cacheService.getPackage(999999L));
        assertEquals(Optional.empty(), cacheService.getPackage(999999L));
        assertTrue(l2.get("computehub:quota:pkg:999999").isPresent());

        // 3. 注入一次 L2 删缓存异常 -> 自动落补偿表 -> 定时任务执行后状态变为 DONE
        l2.injectNextDeleteFailure();
        QuotaPackage updated = cacheService.getPackage(1001L).orElseThrow();
        updated.setUnitPrice(new BigDecimal("179.00"));
        cacheService.updatePackageWithDelayedDoubleDelete(updated);

        Thread.sleep(200L); // 等待延迟双删完成
        assertEquals(1, comp.countByStatus("PENDING"));
        int fixed = comp.runPendingNow(l2);
        assertEquals(1, fixed);
        assertEquals(0, comp.countByStatus("PENDING"));
        assertEquals(1, comp.countByStatus("DONE"));
        assertEquals(new BigDecimal("179.00"), cacheService.getPackage(1001L).orElseThrow().getUnitPrice());
        assertTrue(l2.getBroadcastCount() >= 1);
    }
}
