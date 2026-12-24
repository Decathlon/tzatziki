package com.decathlon.tzatziki.utils;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledForJreRange;
import org.junit.jupiter.api.condition.JRE;

import java.util.concurrent.Callable;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

import static org.assertj.core.api.Assertions.assertThat;

class LaneTest {

    @Test
    void aPooledThreadDoesNotKeepTheLaneInWhichItWasCreated() throws Exception {
        ExecutorService pool = Executors.newSingleThreadExecutor();
        try (Lane.Binding ignored = Lane.bind(1)) {
            assertThat(pool.submit(Lane::current).get()).isEqualTo(Lane.NONE);
        } finally {
            pool.shutdown();
        }
    }

    @Test
    @EnabledForJreRange(min = JRE.JAVA_21)
    void aVirtualThreadInheritsTheLane() throws Exception {
        try (Lane.Binding ignored = Lane.bind(1)) {
            assertThat(inVirtualThread(Lane::current)).isEqualTo(1);
            assertThat(inVirtualThread(() -> inVirtualThread(Lane::current))).isEqualTo(1);
            assertThat(inVirtualThread(() -> {
                try (Lane.Binding none = Lane.bind(Lane.NONE)) {
                    assertThat(Lane.current()).isEqualTo(Lane.NONE);
                }
                return Lane.current();
            })).isEqualTo(1);
        }
        assertThat(inVirtualThread(Lane::current)).isEqualTo(Lane.NONE);
    }

    @Test
    @EnabledForJreRange(min = JRE.JAVA_21)
    void aVirtualThreadDoesNotInheritFromAPooledThread() throws Exception {
        ExecutorService pool = Executors.newSingleThreadExecutor();
        try (Lane.Binding ignored = Lane.bind(1)) {
            assertThat(pool.submit(() -> inVirtualThread(Lane::current)).get()).isEqualTo(Lane.NONE);
        } finally {
            pool.shutdown();
        }
    }

    private static <T> T inVirtualThread(Callable<T> callable) throws Exception {
        CompletableFuture<T> result = new CompletableFuture<>();
        Runnable runnable = () -> {
            try {
                result.complete(callable.call());
            } catch (Throwable e) {
                result.completeExceptionally(e);
            }
        };
        Thread.class.getMethod("startVirtualThread", Runnable.class).invoke(null, runnable);
        return result.get();
    }
}
