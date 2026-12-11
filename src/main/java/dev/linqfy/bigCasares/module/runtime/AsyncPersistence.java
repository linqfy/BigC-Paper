package dev.linqfy.bigCasares.module.runtime;

import org.bukkit.Server;
import org.bukkit.plugin.Plugin;

import java.time.Duration;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.Executor;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Bounded background persistence queue with per-key FIFO ordering and clean shutdown draining.
 * Tasks submitted with the same key run strictly in submission order; tasks for different keys
 * may run concurrently across worker threads.
 */
public final class AsyncPersistence implements AutoCloseable {

    private static final CompletableFuture<Void> COMPLETED = CompletableFuture.completedFuture(null);
    private static final Duration DEFAULT_SHUTDOWN_TIMEOUT = Duration.ofSeconds(10);
    private static final int MAX_PENDING = 128;

    @FunctionalInterface
    public interface ThrowingSupplier<T> {
        T get() throws Exception;
    }

    @FunctionalInterface
    public interface ThrowingRunnable {
        void run() throws Exception;
    }

    private final Executor executor;
    private final ExecutorService ownedPool;
    private final Duration shutdownTimeout;
    private final Object lifecycle = new Object();
    private final Map<Object, CompletableFuture<Void>> tails = new HashMap<>();
    private final Map<CompletableFuture<Void>, CompletableFuture<?>> inFlight = new HashMap<>();
    private boolean closed;
    private volatile boolean aborting;

    public AsyncPersistence(String threadPrefix) {
        this(Math.max(2, Math.min(4, Runtime.getRuntime().availableProcessors())), threadPrefix, DEFAULT_SHUTDOWN_TIMEOUT);
    }

    public AsyncPersistence(int workers, String threadPrefix, Duration shutdownTimeout) {
        if (workers < 1) {
            throw new IllegalArgumentException("workers must be at least 1");
        }
        Objects.requireNonNull(threadPrefix, "threadPrefix");
        this.shutdownTimeout = Objects.requireNonNull(shutdownTimeout, "shutdownTimeout");
        AtomicInteger threadIds = new AtomicInteger();
        this.ownedPool = Executors.newFixedThreadPool(workers, runnable -> {
            Thread thread = new Thread(runnable, threadPrefix + "-" + threadIds.incrementAndGet());
            thread.setDaemon(true);
            return thread;
        });
        this.executor = this.ownedPool;
    }

    private AsyncPersistence(Executor executor, Duration shutdownTimeout) {
        this.executor = Objects.requireNonNull(executor, "executor");
        this.ownedPool = null;
        this.shutdownTimeout = Objects.requireNonNull(shutdownTimeout, "shutdownTimeout");
    }

    /** Executes tasks inline in submission order; intended for unit tests. */
    public static AsyncPersistence direct() {
        return new AsyncPersistence(Runnable::run, DEFAULT_SHUTDOWN_TIMEOUT);
    }

    /**
     * Returns an executor that runs tasks on the Bukkit main thread (guarded by the runtime scope when provided),
     * or inline when {@code plugin} is {@code null} (such as in unit tests).
     */
    public static Executor mainThread(Plugin plugin, RuntimeRegistrationScope scope) {
        if (plugin == null) {
            return Runnable::run;
        }
        return task -> {
            if (task == null || !isActive(plugin, scope)) {
                return;
            }
            Server server = plugin.getServer();
            if (server == null) {
                task.run();
                return;
            }
            Runnable guarded = scope == null ? task : scope.guard(task);
            if (server.isPrimaryThread()) {
                guarded.run();
                return;
            }
            try {
                server.getScheduler().runTask(plugin, guarded);
            } catch (RuntimeException ignored) {
                // Plugin is shutting down or scheduler is unavailable.
            }
        };
    }

    public CompletableFuture<Void> run(Object key, ThrowingRunnable task) {
        Objects.requireNonNull(task, "task");
        return submit(key, () -> {
            task.run();
            return null;
        });
    }

    public <T> CompletableFuture<T> submit(Object key, ThrowingSupplier<T> task) {
        Objects.requireNonNull(key, "key");
        Objects.requireNonNull(task, "task");
        CompletableFuture<Void> prev;
        CompletableFuture<T> result = new CompletableFuture<>();
        CompletableFuture<Void> tail = new CompletableFuture<>();
        synchronized (lifecycle) {
            if (closed) {
                return CompletableFuture.failedFuture(new IllegalStateException("Async persistence is closed"));
            }
            if (inFlight.size() >= MAX_PENDING) {
                return CompletableFuture.failedFuture(new RejectedExecutionException("Async persistence queue is full"));
            }
            prev = tails.getOrDefault(key, COMPLETED);
            tails.put(key, tail);
            inFlight.put(tail, result);
        }
        prev.thenApplyAsync(ignored -> {
            if (aborting) throw new RejectedExecutionException("Async persistence is stopping");
            try {
                return task.get();
            } catch (Exception failure) {
                throw new CompletionException(failure);
            }
        }, executor).whenComplete((value, failure) -> {
            try {
                if (failure == null) result.complete(value);
                else result.completeExceptionally(failure);
            } finally {
                synchronized (lifecycle) {
                    inFlight.remove(tail);
                    tails.remove(key, tail);
                }
                tail.complete(null);
            }
        });
        return result;
    }

    public int pendingCount() {
        synchronized (lifecycle) {
            return inFlight.size();
        }
    }

    /** Waits for currently queued I/O tasks to finish without closing the executor. */
    public boolean drain(Duration timeout) {
        Objects.requireNonNull(timeout, "timeout");
        long deadlineNanos = System.nanoTime() + Math.max(0L, timeout.toNanos());
        while (true) {
            List<CompletableFuture<?>> snapshot;
            synchronized (lifecycle) {
                if (inFlight.isEmpty()) {
                    return true;
                }
                snapshot = List.copyOf(inFlight.keySet());
            }
            long remainingNanos = deadlineNanos - System.nanoTime();
            if (remainingNanos <= 0L) {
                return pendingCount() == 0;
            }
            try {
                CompletableFuture.allOf(snapshot.toArray(CompletableFuture[]::new))
                    .get(remainingNanos, TimeUnit.NANOSECONDS);
            } catch (InterruptedException interrupted) {
                Thread.currentThread().interrupt();
                return false;
            } catch (TimeoutException timedOut) {
                return false;
            } catch (Exception ignored) {
                // Individual task failures still leave the future completed; loop to verify remaining work.
            }
        }
    }

    @Override
    public void close() {
        synchronized (lifecycle) {
            if (closed) return;
            closed = true;
        }
        if (drain(shutdownTimeout)) {
            if (ownedPool != null) ownedPool.shutdown();
            return;
        }
        Map<CompletableFuture<Void>, CompletableFuture<?>> unfinished;
        synchronized (lifecycle) {
            aborting = true;
            unfinished = Map.copyOf(inFlight);
            inFlight.clear();
            tails.clear();
        }
        if (ownedPool != null) ownedPool.shutdownNow();
        var stopped = new RejectedExecutionException("Async persistence shutdown deadline expired");
        unfinished.forEach((tail, result) -> {
            result.completeExceptionally(stopped);
            tail.complete(null);
        });
    }

    private static boolean isActive(Plugin plugin, RuntimeRegistrationScope scope) {
        return plugin.isEnabled() && (scope == null || scope.generation().isActive());
    }
}
