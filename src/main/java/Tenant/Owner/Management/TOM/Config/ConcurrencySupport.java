package Tenant.Owner.Management.TOM.Config;

import java.util.Collection;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.ExecutionException;

/**
 * Shared helpers for waiting on {@link CompletableFuture} batches and unwrapping
 * {@link CompletionException} so Spring's exception handlers see original domain/DB causes.
 */
public final class ConcurrencySupport {

    private ConcurrencySupport() {
    }

    public static void awaitAll(CompletableFuture<?>... futures) {
        if (futures == null || futures.length == 0) {
            return;
        }
        try {
            CompletableFuture.allOf(futures).join();
        } catch (CompletionException ex) {
            throw unwrap(ex);
        }
    }

    public static void awaitAll(Collection<? extends CompletableFuture<?>> futures) {
        if (futures == null || futures.isEmpty()) {
            return;
        }
        awaitAll(futures.toArray(CompletableFuture[]::new));
    }

    public static RuntimeException unwrap(Throwable throwable) {
        Throwable current = throwable;
        while ((current instanceof CompletionException || current instanceof ExecutionException)
                && current.getCause() != null) {
            current = current.getCause();
        }
        if (current instanceof RuntimeException runtimeException) {
            return runtimeException;
        }
        if (current instanceof Error error) {
            throw error;
        }
        return new IllegalStateException(current.getMessage(), current);
    }
}
