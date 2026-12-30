package com.computehub.agent;

import com.computehub.config.ComputeHubProperties;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

import java.time.Clock;
import java.util.concurrent.*;
import java.util.function.Supplier;

/**
 * 外部工具递进容错执行器：
 * 1) 熔断保护（默认连续失败 3 次打开 60s，HALF_OPEN 探活恢复）
 * 2) 单次调用超时控制（默认 20s）
 * 3) 瞬态异常指数退避重试（默认最多重试 2 次：200ms -> 400ms）
 * 非瞬态 IllegalArgumentException 不重试，不计入熔断。
 */
@Slf4j
@Component
public class ToolResilienceExecutor {

    private final long timeoutMs;
    private final int maxRetries;
    private final long retryBaseDelayMs;
    private final ToolCircuitBreaker circuitBreaker;
    private final ExecutorService executor;
    private final SleepFunction sleeper;

    @FunctionalInterface
    public interface SleepFunction {
        void sleep(long millis) throws InterruptedException;
    }

    @org.springframework.beans.factory.annotation.Autowired
    public ToolResilienceExecutor(ComputeHubProperties props) {
        this(
                props.getAgent().getToolTimeoutMs(),
                props.getAgent().getToolMaxRetries(),
                props.getAgent().getToolRetryBaseDelayMs(),
                new ToolCircuitBreaker(
                        props.getAgent().getCircuitFailureThreshold(),
                        props.getAgent().getCircuitOpenDurationMs(),
                        Clock.systemUTC()),
                Thread::sleep
        );
    }

    public ToolResilienceExecutor(long timeoutMs,
                                  int maxRetries,
                                  long retryBaseDelayMs,
                                  ToolCircuitBreaker circuitBreaker,
                                  SleepFunction sleeper) {
        this.timeoutMs = timeoutMs;
        this.maxRetries = maxRetries;
        this.retryBaseDelayMs = retryBaseDelayMs;
        this.circuitBreaker = circuitBreaker;
        this.sleeper = sleeper;
        this.executor = Executors.newCachedThreadPool(r -> {
            Thread t = new Thread(r, "agent-tool-exec");
            t.setDaemon(true);
            return t;
        });
    }

    public ToolExecutionResult execute(String toolName, Supplier<String> action) {
        long startNs = System.nanoTime();
        if (!circuitBreaker.allowRequest(toolName)) {
            long elapsed = elapsedMs(startNs);
            log.warn("Tool circuit breaker OPEN, fast-degrade tool={}", toolName);
            return ToolExecutionResult.degraded(toolName, "CIRCUIT_OPEN", 0, elapsed);
        }

        int totalAttempts = maxRetries + 1;
        Throwable lastError = null;
        int attempts = 0;

        for (int attempt = 1; attempt <= totalAttempts; attempt++) {
            attempts = attempt;
            Future<String> future = executor.submit(action::get);
            try {
                String result = future.get(timeoutMs, TimeUnit.MILLISECONDS);
                circuitBreaker.recordSuccess(toolName);
                return ToolExecutionResult.ok(toolName, result, attempt, elapsedMs(startNs));
            } catch (TimeoutException te) {
                future.cancel(true);
                lastError = te;
                log.warn("Tool timeout tool={} attempt={}/{} timeoutMs={}", toolName, attempt, totalAttempts, timeoutMs);
            } catch (ExecutionException ee) {
                Throwable cause = ee.getCause() != null ? ee.getCause() : ee;
                lastError = cause;
                if (cause instanceof IllegalArgumentException) {
                    // 参数校验类非瞬态错误：不重试也不触发熔断
                    return ToolExecutionResult.degraded(toolName, "INVALID_ARGS: " + cause.getMessage(), attempt, elapsedMs(startNs));
                }
                log.warn("Tool failure tool={} attempt={}/{} err={}", toolName, attempt, totalAttempts, cause.getMessage());
            } catch (InterruptedException ie) {
                future.cancel(true);
                Thread.currentThread().interrupt();
                lastError = ie;
                break;
            }

            if (attempt < totalAttempts) {
                long backoffMs = retryBaseDelayMs * (1L << (attempt - 1));
                try {
                    sleeper.sleep(backoffMs);
                } catch (InterruptedException ie) {
                    Thread.currentThread().interrupt();
                    lastError = ie;
                    break;
                }
            }
        }

        circuitBreaker.recordFailure(toolName);
        String reason = lastError == null ? "UNKNOWN" : lastError.getClass().getSimpleName() + ": " + lastError.getMessage();
        return ToolExecutionResult.degraded(toolName, reason, attempts, elapsedMs(startNs));
    }

    public ToolCircuitBreaker.State getCircuitState(String toolName) {
        return circuitBreaker.getState(toolName);
    }

    private long elapsedMs(long startNs) {
        return TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - startNs);
    }
}
