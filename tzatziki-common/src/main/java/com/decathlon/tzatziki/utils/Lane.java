package com.decathlon.tzatziki.utils;

import lombok.AccessLevel;
import lombok.NoArgsConstructor;
import org.awaitility.core.ThrowingRunnable;

import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.lang.reflect.Method;
import java.util.List;
import java.util.Properties;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.Callable;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.Semaphore;
import java.util.concurrent.atomic.AtomicIntegerArray;
import java.util.stream.IntStream;

/**
 * A lane is an isolated slot in which a single scenario runs at a time. When scenarios are executed in parallel in the
 * same JVM, everything Tzatziki would otherwise share statically (time, mocks, database...) is resolved per lane.
 * <p>
 * Lanes are opt-in: unless {@value #LANES_PROPERTY} is greater than 1, none is ever bound and everything resolves to a
 * single shared slot. It is read from the system properties, then from {@value #CONFIGURATION_FILE}.
 * <p>
 * The lane is bound to the thread of the scenario. The virtual threads inherit the one of the thread that created them, but it
 * has to be explicitly carried to the other threads, see {@link #wrap}.
 */
@NoArgsConstructor(access = AccessLevel.PRIVATE)
public final class Lane {

    public static final String LANES_PROPERTY = "tzatziki.parallel.lanes";
    public static final String CONFIGURATION_FILE = "junit-platform.properties";
    public static final String HEADER = "X-Tzatziki-Lane";
    /**
     * the slot used when running serially, or from a thread that belongs to no scenario
     */
    public static final int NONE = 0;

    private static final int COUNT = readCount();
    private static final Method IS_VIRTUAL = isVirtualMethod();
    private static final InheritableThreadLocal<Bound> CURRENT = new InheritableThreadLocal<>() {
        @Override
        protected Bound childValue(Bound parent) {
            return isEffective(parent) ? new Bound(parent.lane(), true) : null;
        }
    };
    private static final BlockingQueue<Integer> AVAILABLE = new LinkedBlockingQueue<>(IntStream.rangeClosed(1, COUNT).boxed().toList());
    // fair, so that a scenario waiting to run alone is not overtaken forever by the others
    private static final Semaphore RUNNING = new Semaphore(COUNT, true);
    private static final AtomicIntegerArray SCENARIOS = new AtomicIntegerArray(COUNT + 1);
    private static final Object SHARED_RESOURCES = new Object();
    private static int sharedResourcesOwner = NONE;
    private static volatile int isolated = NONE;
    private static volatile boolean started = false;

    private static int readCount() {
        String count = configuration(LANES_PROPERTY, "1");
        try {
            return Math.max(1, Integer.parseInt(count.trim()));
        } catch (NumberFormatException e) {
            throw new IllegalArgumentException("%s should be a number but was: %s".formatted(LANES_PROPERTY, count), e);
        }
    }

    /**
     * Reads a property from the system properties, then from {@value #CONFIGURATION_FILE}.
     */
    public static String configuration(String property, String defaultValue) {
        String value = System.getProperty(property);
        if (value != null) {
            return value;
        }
        Properties properties = new Properties();
        ClassLoader classLoader = Thread.currentThread().getContextClassLoader();
        try (InputStream file = (classLoader == null ? Lane.class.getClassLoader() : classLoader).getResourceAsStream(CONFIGURATION_FILE)) {
            if (file != null) {
                properties.load(file);
            }
        } catch (IOException e) {
            throw new UncheckedIOException("couldn't read " + CONFIGURATION_FILE, e);
        }
        return properties.getProperty(property, defaultValue);
    }

    public static boolean isParallel() {
        return COUNT > 1;
    }

    public static int count() {
        return COUNT;
    }

    /**
     * The lane bound to this thread. While an isolated scenario is running, every thread belongs to its lane.
     */
    public static int current() {
        Bound bound = CURRENT.get();
        return isEffective(bound) ? bound.lane() : isolated;
    }

    /**
     * A platform thread may be pooled, and executing the work of another scenario than the one during which it was created.
     */
    private static boolean isEffective(Bound bound) {
        return bound != null && (!bound.inherited() || isVirtual(Thread.currentThread()));
    }

    private static boolean isVirtual(Thread thread) {
        try {
            return IS_VIRTUAL != null && (boolean) IS_VIRTUAL.invoke(thread);
        } catch (ReflectiveOperationException e) {
            throw new IllegalStateException(e);
        }
    }

    private static Method isVirtualMethod() {
        try {
            return Thread.class.getMethod("isVirtual");
        } catch (NoSuchMethodException e) {
            return null; // before Java 21
        }
    }

    public static boolean isBound() {
        return current() != NONE;
    }

    /**
     * @return whether this thread has its own lane, as opposed to the one of the isolated scenario currently running
     */
    public static boolean isOwnedByThread() {
        return isEffective(CURRENT.get());
    }

    /**
     * @return the number of scenarios started so far in the current lane, which identifies the one being executed
     */
    public static int scenario() {
        return SCENARIOS.get(current());
    }

    /**
     * Binds the current thread to a free lane, waiting for one if necessary.
     *
     * @param alone waits for all the other scenarios to finish, and prevents new ones from starting until the release
     */
    public static void acquire(boolean alone) {
        if (!isParallel()) {
            return;
        }
        if (isEffective(CURRENT.get())) {
            throw new IllegalStateException("this thread is already running a scenario in lane " + current());
        }
        try {
            RUNNING.acquire(alone ? COUNT : 1);
            int lane = AVAILABLE.take();
            started = true;
            SCENARIOS.incrementAndGet(lane);
            CURRENT.set(new Bound(lane, false));
            if (alone) {
                isolated = lane;
            }
        } catch (InterruptedException e) {
            throw interrupted(e);
        }
    }

    public static void release() {
        Bound bound = CURRENT.get();
        if (!isEffective(bound)) {
            return;
        }
        int lane = bound.lane();
        CURRENT.remove();
        synchronized (SHARED_RESOURCES) {
            if (sharedResourcesOwner == lane) {
                sharedResourcesOwner = NONE;
                SHARED_RESOURCES.notifyAll();
            }
        }
        boolean alone = isolated == lane;
        isolated = NONE;
        AVAILABLE.add(lane);
        RUNNING.release(alone ? COUNT : 1);
    }

    /**
     * Reserves for the current scenario, until its end, the resources that can't be isolated per lane. There is a single
     * lock for all of them, so that two scenarios using several of these resources can't wait for each other.
     */
    public static void lockSharedResources() {
        if (!isBound()) {
            return;
        }
        synchronized (SHARED_RESOURCES) {
            try {
                while (sharedResourcesOwner != NONE && sharedResourcesOwner != current()) {
                    SHARED_RESOURCES.wait();
                }
                sharedResourcesOwner = current();
            } catch (InterruptedException e) {
                throw interrupted(e);
            }
        }
    }

    /**
     * @return whether the current scenario can safely alter the resources shared by all the lanes
     */
    public static boolean ownsSharedResources() {
        return isAlone() || (isBound() && sharedResourcesOwner() == current());
    }

    /**
     * @return the lane of the scenario that reserved the shared resources, {@link #NONE} if there isn't any
     */
    public static int sharedResourcesOwner() {
        synchronized (SHARED_RESOURCES) {
            return sharedResourcesOwner;
        }
    }

    /**
     * @return whether no other scenario can be running at the same time as the current one
     */
    public static boolean isAlone() {
        return !isParallel() || (isBound() && isolated == current());
    }

    /**
     * For the work done periodically by the application, which concerns every scenario: runs it once for each of the lanes
     * in which a scenario is running. It is run without any lane while the application is starting.
     */
    public static Runnable forEachRunning(Runnable runnable) {
        return () -> {
            if (!started) {
                runnable.run();
                return;
            }
            List<Integer> running = IntStream.rangeClosed(1, COUNT).filter(lane -> !AVAILABLE.contains(lane)).boxed().toList();
            RuntimeException failure = null;
            for (int lane : running) {
                try (Binding ignored = bind(lane)) {
                    runnable.run();
                } catch (RuntimeException e) {
                    if (failure == null) {
                        failure = e;
                    } else {
                        failure.addSuppressed(e);
                    }
                }
            }
            if (failure != null) {
                throw failure;
            }
        };
    }

    private static IllegalStateException interrupted(InterruptedException e) {
        Thread.currentThread().interrupt();
        return new IllegalStateException("interrupted while waiting for a lane", e);
    }

    /**
     * Binds the current thread to the given lane until the returned binding is closed.
     */
    public static Binding bind(int lane) {
        if (lane < NONE || lane > COUNT) {
            throw new IllegalArgumentException("unknown lane: " + lane);
        }
        Bound previous = CURRENT.get();
        set(lane == NONE ? null : new Bound(lane, false));
        return () -> set(previous);
    }

    private static void set(Bound bound) {
        if (bound == null) {
            CURRENT.remove();
        } else {
            CURRENT.set(bound);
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

    private record Bound(int lane, boolean inherited) {
    }

    @FunctionalInterface
    public interface Binding extends AutoCloseable {
        @Override
        void close();
    }
}
