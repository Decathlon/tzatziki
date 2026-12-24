package com.decathlon.tzatziki.spring.parallel;

import com.decathlon.tzatziki.utils.Lane;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.springframework.scheduling.TaskScheduler;
import org.springframework.scheduling.concurrent.ThreadPoolTaskScheduler;

import java.time.Duration;
import java.util.Map;
import java.util.concurrent.Callable;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.ForkJoinPool;
import java.util.concurrent.Future;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;

import static java.util.concurrent.TimeUnit.SECONDS;
import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

@Timeout(30)
class LaneSchedulingParallelTest {

    private static final Duration DELAY = Duration.ofMillis(10);

    private final ThreadPoolTaskScheduler scheduler = new ThreadPoolTaskScheduler();
    private final ExecutorService scenarios = Executors.newCachedThreadPool();
    private final CountDownLatch end = new CountDownLatch(1);

    @AfterEach
    void stop() throws InterruptedException {
        end.countDown();
        scenarios.shutdown();
        assertThat(scenarios.awaitTermination(10, SECONDS)).isTrue();
        scheduler.shutdown();
    }

    @Test
    void aLaneDoesNotWaitForTheJobsOfTheOthers() throws Exception {
        int blocked = startScenario();
        int other = startScenario();
        Map<Integer, AtomicInteger> executions = new ConcurrentHashMap<>();

        scheduler().scheduleWithFixedDelay(() -> {
            executions.computeIfAbsent(Lane.current(), lane -> new AtomicInteger()).incrementAndGet();
            if (Lane.current() == blocked) {
                awaitEnd();
            }
        }, DELAY);

        await().until(() -> executions.containsKey(blocked) && executions.containsKey(other) && executions.get(other).get() > 5);
        assertThat(executions).containsOnlyKeys(blocked, other);
        assertThat(executions.get(blocked)).as("a job doesn't overlap with itself").hasValue(1);
    }

    @Test
    void theJobsOfALaneShareAsManyThreadsAsTheScheduler() throws Exception {
        startScenario();
        startScenario();
        scheduler.setPoolSize(2);
        TaskScheduler carrier = scheduler();
        Map<Integer, AtomicInteger> active = new ConcurrentHashMap<>();
        Map<Integer, Integer> overlaps = new ConcurrentHashMap<>();
        AtomicInteger executions = new AtomicInteger();

        for (int job = 0; job < 4; job++) {
            carrier.scheduleWithFixedDelay(() -> {
                AtomicInteger activeInLane = active.computeIfAbsent(Lane.current(), lane -> new AtomicInteger());
                overlaps.merge(Lane.current(), activeInLane.incrementAndGet(), Math::max);
                sleep();
                activeInLane.decrementAndGet();
                executions.incrementAndGet();
            }, DELAY);
        }

        await().until(() -> executions.get() > 40);
        assertThat(overlaps).hasSize(2).allSatisfy((lane, overlap) -> assertThat(overlap).isEqualTo(2));
    }

    @Test
    void theErrorsAreHandledInTheirLaneAndDoNotStopTheJob() throws Exception {
        int lane = startScenario();
        Map<Integer, AtomicInteger> errors = new ConcurrentHashMap<>();
        scheduler.setErrorHandler(error -> errors.computeIfAbsent(Lane.current(), current -> new AtomicInteger()).incrementAndGet());

        scheduler().scheduleWithFixedDelay(() -> {
            throw new IllegalStateException("expected");
        }, DELAY);

        await().until(() -> errors.containsKey(lane) && errors.get(lane).get() > 2);
        assertThat(errors).containsOnlyKeys(lane);
    }

    @Test
    void anIsolatedScenarioWaitsWithoutHoldingTheOthersBack() throws Exception {
        startScenario();
        AtomicBoolean ended = new AtomicBoolean();
        ForkJoinPool pool = new ForkJoinPool(1);
        try {
            Future<Boolean> isolated = pool.submit((Callable<Boolean>) () -> {
                Lane.acquire(true);
                try {
                    return ended.get() && Lane.isAlone();
                } finally {
                    Lane.release();
                }
            });
            // the waiting thread is replaced, otherwise this would never be executed
            pool.submit(() -> {
                Lane.acquire(false);
                Lane.release();
            }).get(5, SECONDS);
            assertThat(isolated).isNotDone();

            ended.set(true);
            end.countDown();
            assertThat(isolated.get(5, SECONDS)).isTrue();
        } finally {
            pool.shutdownNow();
        }
    }

    private TaskScheduler scheduler() {
        scheduler.initialize();
        return (TaskScheduler) LaneCarrier.proxy(scheduler, true);
    }

    /**
     * @return the lane of a scenario that runs until the end of the test
     */
    private int startScenario() throws Exception {
        CountDownLatch started = new CountDownLatch(1);
        AtomicInteger lane = new AtomicInteger();
        scenarios.execute(() -> {
            Lane.acquire(false);
            try {
                lane.set(Lane.current());
                started.countDown();
                awaitEnd();
            } finally {
                Lane.release();
            }
        });
        assertThat(started.await(5, SECONDS)).isTrue();
        return lane.get();
    }

    private void awaitEnd() {
        try {
            end.await();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    private static void sleep() {
        try {
            Thread.sleep(20);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }
}
