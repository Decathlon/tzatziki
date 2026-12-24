package com.decathlon.tzatziki.spring.parallel;

import com.decathlon.tzatziki.utils.Lane;
import com.decathlon.tzatziki.utils.LaneLocal;
import lombok.AccessLevel;
import lombok.NoArgsConstructor;
import lombok.extern.slf4j.Slf4j;

import java.time.Duration;
import java.util.Set;
import java.util.concurrent.Callable;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

/**
 * The asynchronous tasks that the application hasn't finished yet in each lane. The next scenario of the lane would otherwise
 * start while those of the previous one are still writing in its database.
 */
@Slf4j
@NoArgsConstructor(access = AccessLevel.PRIVATE)
public final class LaneTasks {

    private static final Duration TIMEOUT = Duration.ofSeconds(5);
    private static final LaneLocal<Set<CompletableFuture<Void>>> UNFINISHED = new LaneLocal<>(ConcurrentHashMap::newKeySet);

    static Runnable track(Runnable task) {
        if (!Lane.isBound()) {
            return task;
        }
        CompletableFuture<Void> end = start();
        return () -> {
            try {
                task.run();
            } finally {
                end.complete(null);
            }
        };
    }

    static <T> Callable<T> track(Callable<T> task) {
        if (!Lane.isBound()) {
            return task;
        }
        CompletableFuture<Void> end = start();
        return () -> {
            try {
                return task.call();
            } finally {
                end.complete(null);
            }
        };
    }

    private static CompletableFuture<Void> start() {
        Set<CompletableFuture<Void>> unfinished = UNFINISHED.get();
        CompletableFuture<Void> end = new CompletableFuture<>();
        unfinished.add(end);
        end.thenRun(() -> unfinished.remove(end));
        return end;
    }

    /**
     * Waits for the tasks left by the previous scenario of the lane, including the ones they submit themselves.
     */
    public static void awaitPrevious() {
        awaitPrevious(TIMEOUT);
    }

    static void awaitPrevious(Duration timeout) {
        if (!Lane.isBound()) {
            return;
        }
        Set<CompletableFuture<Void>> unfinished = UNFINISHED.get();
        long deadline = System.nanoTime() + timeout.toNanos();
        while (!unfinished.isEmpty()) {
            try {
                CompletableFuture.allOf(unfinished.toArray(CompletableFuture[]::new)).get(deadline - System.nanoTime(), TimeUnit.NANOSECONDS);
            } catch (TimeoutException e) {
                log.warn("{} asynchronous task(s) of the previous scenarios are still running after {}, they might interfere with this one", unfinished.size(), timeout);
                // a task that never ends must not slow down all the scenarios
                unfinished.clear();
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                return;
            } catch (ExecutionException e) {
                throw new IllegalStateException(e);
            }
        }
    }
}
