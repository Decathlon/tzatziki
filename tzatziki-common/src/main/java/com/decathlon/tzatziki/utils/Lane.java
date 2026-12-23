package com.decathlon.tzatziki.utils;

import lombok.AccessLevel;
import lombok.NoArgsConstructor;
import org.awaitility.core.ThrowingRunnable;

import java.util.concurrent.BlockingQueue;
import java.util.concurrent.Callable;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.stream.IntStream;

/**
 * A lane is an isolated slot in which a single scenario runs at a time. When scenarios are executed in parallel in the
 * same JVM, everything Tzatziki would otherwise share statically (time, mocks, database...) is resolved per lane.
 * <p>
 * Lanes are opt-in: unless the system property {@value #LANES_PROPERTY} is greater than 1, none is ever bound and
 * everything resolves to a single shared slot.
 * <p>
 * The lane is bound to the thread of the scenario and has to be explicitly carried to the other threads, see {@link #wrap}.
 */
@NoArgsConstructor(access = AccessLevel.PRIVATE)
public final class Lane {

    public static final String LANES_PROPERTY = "tzatziki.parallel.lanes";
    public static final String HEADER = "X-Tzatziki-Lane";
    /**
     * the slot used when running serially, or from a thread that belongs to no scenario
     */
    public static final int NONE = 0;

    private static final int COUNT = Math.max(1, Integer.getInteger(LANES_PROPERTY, 1));
    private static final ThreadLocal<Integer> CURRENT = new ThreadLocal<>();
    private static final BlockingQueue<Integer> AVAILABLE = new LinkedBlockingQueue<>(IntStream.rangeClosed(1, COUNT).boxed().toList());

    public static boolean isParallel() {
        return COUNT > 1;
    }

    public static int count() {
        return COUNT;
    }

    public static int current() {
        Integer lane = CURRENT.get();
        return lane == null ? NONE : lane;
    }

    public static boolean isBound() {
        return current() != NONE;
    }

    /**
     * Binds the current thread to a free lane, waiting for one if necessary.
     */
    public static void acquire() {
        if (!isParallel()) {
            return;
        }
        if (isBound()) {
            throw new IllegalStateException("this thread is already running a scenario in lane " + current());
        }
        try {
            CURRENT.set(AVAILABLE.take());
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("interrupted while waiting for a lane", e);
        }
    }

    public static void release() {
        if (isBound()) {
            int lane = current();
            CURRENT.remove();
            AVAILABLE.add(lane);
        }
    }

    /**
     * Binds the current thread to the given lane until the returned binding is closed.
     */
    public static Binding bind(int lane) {
        if (lane < NONE || lane > COUNT) {
            throw new IllegalArgumentException("unknown lane: " + lane);
        }
        Integer previous = CURRENT.get();
        set(lane);
        return () -> set(previous == null ? NONE : previous);
    }

    private static void set(int lane) {
        if (lane == NONE) {
            CURRENT.remove();
        } else {
            CURRENT.set(lane);
        }
    }

    /**
     * Carries the lane of the calling thread to the one that will execute the runnable.
     */
    public static Runnable wrap(Runnable runnable) {
        if (!isParallel()) {
            return runnable;
        }
        int lane = current();
        return () -> {
            try (Binding ignored = bind(lane)) {
                runnable.run();
            }
        };
    }

    /**
     * @see #wrap(Runnable)
     */
    public static <T> Callable<T> wrapCallable(Callable<T> callable) {
        if (!isParallel()) {
            return callable;
        }
        int lane = current();
        return () -> {
            try (Binding ignored = bind(lane)) {
                return callable.call();
            }
        };
    }

    static ThrowingRunnable wrapThrowing(ThrowingRunnable runnable) {
        if (!isParallel()) {
            return runnable;
        }
        int lane = current();
        return () -> {
            try (Binding ignored = bind(lane)) {
                runnable.run();
            }
        };
    }

    @FunctionalInterface
    public interface Binding extends AutoCloseable {
        @Override
        void close();
    }
}
