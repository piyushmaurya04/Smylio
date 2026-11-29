package Tenant.Owner.Management.TOM.Config;

import java.util.Map;

import org.slf4j.MDC;
import org.springframework.core.task.TaskDecorator;

/**
 * Propagates SLF4J MDC entries (such as {@code correlationId}) across async task threads
 * while preserving any existing context on the executing thread (important under CallerRunsPolicy).
 */
public class MdcTaskDecorator implements TaskDecorator {

    @Override
    public Runnable decorate(Runnable runnable) {
        Map<String, String> callerContext = MDC.getCopyOfContextMap();
        return () -> {
            Map<String, String> previousContext = MDC.getCopyOfContextMap();
            setMdc(callerContext);
            try {
                runnable.run();
            } finally {
                setMdc(previousContext);
            }
        };
    }

    private static void setMdc(Map<String, String> context) {
        if (context == null || context.isEmpty()) {
            MDC.clear();
        } else {
            MDC.setContextMap(context);
        }
    }
}
