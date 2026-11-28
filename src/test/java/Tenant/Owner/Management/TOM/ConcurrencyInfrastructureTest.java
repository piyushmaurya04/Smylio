package Tenant.Owner.Management.TOM;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.NoSuchElementException;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.atomic.AtomicReference;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.slf4j.MDC;
import org.springframework.scheduling.concurrent.ThreadPoolTaskExecutor;

import Tenant.Owner.Management.TOM.Config.AsyncConfiguration;
import Tenant.Owner.Management.TOM.Config.ConcurrencySupport;
import Tenant.Owner.Management.TOM.Config.MdcTaskDecorator;

class ConcurrencyInfrastructureTest {

    @AfterEach
    void clearMdc() {
        MDC.clear();
    }

    @Test
    void mdcTaskDecoratorPropagatesAndCleansWorkerMdcAndRestoresCallerContext() throws Exception {
        MdcTaskDecorator decorator = new MdcTaskDecorator();
        MDC.put("correlationId", "req-parallel-1");

        AtomicReference<String> seenInWorker = new AtomicReference<>();
        Runnable decorated = decorator.decorate(() -> seenInWorker.set(MDC.get("correlationId")));

        Thread worker = new Thread(decorated);
        worker.start();
        worker.join();
        assertEquals("req-parallel-1", seenInWorker.get());

        // Simulate CallerRunsPolicy where the calling thread already has a different MDC value
        MDC.put("correlationId", "caller-other-id");
        decorated.run();
        assertEquals("req-parallel-1", seenInWorker.get());
        assertEquals("caller-other-id", MDC.get("correlationId"));
    }

    @Test
    void mdcTaskDecoratorClearsWorkerMdcDuringTaskWhenCallerHadNoneAndRestoresPreviousMdc() throws Exception {
        MDC.clear();
        MdcTaskDecorator decorator = new MdcTaskDecorator();
        AtomicReference<String> seenInWorker = new AtomicReference<>("stale-value");
        AtomicReference<String> restoredInWorker = new AtomicReference<>();
        AtomicReference<Throwable> threadError = new AtomicReference<>();

        Runnable decorated = decorator.decorate(() -> seenInWorker.set(MDC.get("correlationId")));

        Thread worker = new Thread(() -> {
            try {
                MDC.put("correlationId", "stale-worker-id");
                decorated.run();
                restoredInWorker.set(MDC.get("correlationId"));
            } catch (Throwable ex) {
                threadError.set(ex);
            } finally {
                MDC.clear();
            }
        });
        worker.start();
        worker.join();

        assertNull(threadError.get());
        assertNull(seenInWorker.get());
        assertEquals("stale-worker-id", restoredInWorker.get());
    }

    @Test
    void concurrencySupportUnwrapsCompletionAndExecutionExceptions() {
        NoSuchElementException original = new NoSuchElementException("missing");
        CompletableFuture<Void> failed = CompletableFuture.failedFuture(
                new CompletionException(new ExecutionException(original)));

        NoSuchElementException thrown = assertThrows(
                NoSuchElementException.class,
                () -> ConcurrencySupport.awaitAll(failed));
        assertSame(original, thrown);
    }

    @Test
    void asyncExecutorsPropagateCorrelationIdAcrossThreads() throws Exception {
        AsyncConfiguration config = new AsyncConfiguration();
        ThreadPoolTaskExecutor dashboardExecutor = config.dashboardExecutor(2, 2, 16);
        ThreadPoolTaskExecutor rentExecutor = config.rentTaskExecutor(2, 2, 16);

        try {
            MDC.put("correlationId", "trace-42");
            CompletableFuture<String> dashboardThreadName = CompletableFuture.supplyAsync(
                    () -> Thread.currentThread().getName() + ":" + MDC.get("correlationId"),
                    dashboardExecutor);
            CompletableFuture<String> rentThreadName = CompletableFuture.supplyAsync(
                    () -> Thread.currentThread().getName() + ":" + MDC.get("correlationId"),
                    rentExecutor);

            ConcurrencySupport.awaitAll(dashboardThreadName, rentThreadName);
            assertTrue(dashboardThreadName.join().startsWith("dashboard-"));
            assertTrue(dashboardThreadName.join().endsWith(":trace-42"));
            assertTrue(rentThreadName.join().startsWith("rent-job-"));
            assertTrue(rentThreadName.join().endsWith(":trace-42"));
        } finally {
            dashboardExecutor.shutdown();
            rentExecutor.shutdown();
        }
    }
}
