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
import java.util.Set;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.Callable;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Executor;
import java.util.concurrent.ForkJoinPool;
import java.util.concurrent.ForkJoinTask;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.Semaphore;
import java.util.concurrent.atomic.AtomicIntegerArray;
import java.util.function.Consumer;
import java.util.function.IntFunction;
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
     * @param alone waits for all the other scenarios to finish, and prevents new ones from starting until the release. In a
     *              {@link ForkJoinPool}, which replaces the threads that are waiting, the others can still start in the meantime:
     *              holding them back would leave most of the lanes empty until the longest of the running scenarios ends
     */
    public static void acquire(boolean alone) {
        if (!isParallel()) {
            return;
        }
        if (isEffective(CURRENT.get())) {
            throw new IllegalStateException("this thread is already running a scenario in lane " + current());
        }
        try {
            if (alone && ForkJoinTask.inForkJoinPool()) {
                ForkJoinPool.managedBlock(new UntilIdle());
            } else {
                RUNNING.acquire(alone ? COUNT : 1);
            }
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
        synchronized (RUNNING) {
            RUNNING.notifyAll();
        }
    }

    /**
     * Reserves all the lanes as soon as none of them is used, without queueing for them.
     */
    private static class UntilIdle implements ForkJoinPool.ManagedBlocker {
        private boolean acquired = false;

        @Override
        public boolean block() throws InterruptedException {
            synchronized (RUNNING) {
                while (!isReleasable()) {
                    RUNNING.wait();
                }
            }
            return true;
        }

        @Override
        public boolean isReleasable() {
            acquired = acquired || RUNNING.tryAcquire(COUNT);
            return acquired;
        }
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
     * <p>
     * The lanes don't wait for each other. One in which the previous execution isn't finished is skipped until the next time.
     *
     * @param executors provides the executor of a lane
     * @param onError   called from the lane in which the task failed
     */
    public static Runnable forEachRunning(Runnable task, IntFunction<Executor> executors, Consumer<Throwable> onError) {
        Set<Integer> busy = ConcurrentHashMap.newKeySet();
        return () -> {
            if (!started) {
                task.run();
                return;
            }
            List<Integer> lanes = IntStream.rangeClosed(1, COUNT).filter(Lane::isRunning).filter(busy::add).boxed().toList();
            lanes.forEach(lane -> executors.apply(lane).execute(() -> {
                try {
                    runIn(lane, task, onError);
                } finally {
                    busy.remove(lane);
                }
            }));
        };
    }

    private static void runIn(int lane, Runnable task, Consumer<Throwable> onError) {
        try (Binding ignored = bind(lane)) {
            // the scenario might have ended while the task was waiting for a thread
            if (isRunning(lane)) {
                try {
                    task.run();
                } catch (Throwable e) {
                    onError.accept(e);
                }
            }
        }
    }

    private static boolean isRunning(int lane) {
        return !AVAILABLE.contains(lane);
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
