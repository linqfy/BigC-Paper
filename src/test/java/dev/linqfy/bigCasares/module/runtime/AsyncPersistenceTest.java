package dev.linqfy.bigCasares.module.runtime;

import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class AsyncPersistenceTest {

    @Test
    void executesTasksForTheSameKeyInStrictOrderAndIsolatesFailures() {
        List<String> log = Collections.synchronizedList(new ArrayList<>());
        try (AsyncPersistence persistence = new AsyncPersistence(2, "test-persist", Duration.ofSeconds(5))) {
            CountDownLatch gate = new CountDownLatch(1);
            CompletableFuture<Void> first = persistence.run("player-a", () -> {
                gate.await(5, TimeUnit.SECONDS);
                log.add("a1");
            });
            CompletableFuture<Void> failing = persistence.run("player-a", () -> {
                log.add("a2-fail");
                throw new IllegalStateException("boom");
            });
            CompletableFuture<Void> third = persistence.run("player-a", () -> log.add("a3"));
            CompletableFuture<Void> other = persistence.run("player-b", () -> log.add("b1"));

            other.orTimeout(5, TimeUnit.SECONDS).join();
            assertEquals(List.of("b1"), log);

            gate.countDown();
            first.orTimeout(5, TimeUnit.SECONDS).join();
            assertThrows(Exception.class, () -> failing.orTimeout(5, TimeUnit.SECONDS).join());
            third.orTimeout(5, TimeUnit.SECONDS).join();

            assertEquals(List.of("b1", "a1", "a2-fail", "a3"), log);
            assertTrue(persistence.drain(Duration.ofSeconds(5)));
            assertEquals(0, persistence.pendingCount());
        }
    }

    @Test
    void drainWaitsForChainedTasksAndCloseRejectsFurtherWork() throws Exception {
        AtomicBoolean chainedFinished = new AtomicBoolean();
        AsyncPersistence persistence = new AsyncPersistence(1, "test-drain", Duration.ofSeconds(5));
        persistence.run("k", () -> {
            Thread.sleep(25);
            persistence.run("k", () -> {
                Thread.sleep(25);
                chainedFinished.set(true);
            });
        });

        assertTrue(persistence.drain(Duration.ofSeconds(5)));
        assertTrue(chainedFinished.get());

        persistence.close();
        CompletableFuture<Void> afterClose = persistence.run("k", () -> {});
        assertTrue(afterClose.isCompletedExceptionally());
        assertFalse(persistence.pendingCount() > 0);
    }

    @Test
    void shutdownDeadlineFailsUnfinishedJobsIncludingSameKeyWaiters() throws Exception {
        try (var persistence = new AsyncPersistence(1, "test-shutdown", Duration.ofMillis(5))) {
            var running = new CountDownLatch(1);
            var blocked = new CountDownLatch(1);
            var first = persistence.run("k", () -> {
                running.countDown();
                blocked.await();
            });
            assertTrue(running.await(5, TimeUnit.SECONDS));
            var second = persistence.run("k", () -> {});

            persistence.close();

            assertTrue(first.isCompletedExceptionally());
            assertTrue(second.isCompletedExceptionally());
            assertEquals(0, persistence.pendingCount());
        }
    }
}
