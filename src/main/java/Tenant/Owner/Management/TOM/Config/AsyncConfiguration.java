package Tenant.Owner.Management.TOM.Config;

import java.util.concurrent.ThreadPoolExecutor;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.concurrent.ThreadPoolTaskExecutor;

/**
 * Bounded executors for parallel DB fan-out work, sized alongside the HikariCP pool
 * and configured with MDC propagation and CallerRunsPolicy backpressure.
 */
@Configuration
public class AsyncConfiguration {

    @Bean("rentTaskExecutor")
    public ThreadPoolTaskExecutor rentTaskExecutor(
            @Value("${app.async.rent.core-pool-size:4}") int corePoolSize,
            @Value("${app.async.rent.max-pool-size:4}") int maxPoolSize,
            @Value("${app.async.rent.queue-capacity:200}") int queueCapacity) {
        return buildExecutor("rent-job-", corePoolSize, maxPoolSize, queueCapacity, 30);
    }

    @Bean("dashboardExecutor")
    public ThreadPoolTaskExecutor dashboardExecutor(
            @Value("${app.async.dashboard.core-pool-size:4}") int corePoolSize,
            @Value("${app.async.dashboard.max-pool-size:6}") int maxPoolSize,
            @Value("${app.async.dashboard.queue-capacity:64}") int queueCapacity) {
        return buildExecutor("dashboard-", corePoolSize, maxPoolSize, queueCapacity, 10);
    }

    private ThreadPoolTaskExecutor buildExecutor(
            String threadNamePrefix,
            int corePoolSize,
            int maxPoolSize,
            int queueCapacity,
            int awaitTerminationSeconds) {
        ThreadPoolTaskExecutor executor = new ThreadPoolTaskExecutor();
        executor.setCorePoolSize(corePoolSize);
        executor.setMaxPoolSize(maxPoolSize);
        executor.setQueueCapacity(queueCapacity);
        executor.setThreadNamePrefix(threadNamePrefix);
        executor.setTaskDecorator(new MdcTaskDecorator());
        executor.setRejectedExecutionHandler(new ThreadPoolExecutor.CallerRunsPolicy());
        executor.setWaitForTasksToCompleteOnShutdown(true);
        executor.setAwaitTerminationSeconds(awaitTerminationSeconds);
        executor.initialize();
        return executor;
    }
}
