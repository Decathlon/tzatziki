package com.decathlon.tzatziki.spring.parallel;

import com.decathlon.tzatziki.utils.Lane;
import org.junit.jupiter.api.Test;

import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

import static org.assertj.core.api.Assertions.assertThat;

class LanePoolsParallelTest {

    @Test
    void the_pools_carry_the_lane_even_when_the_bridge_was_already_loaded_from_the_classpath() throws Exception {
        Class.forName(LanePoolBridge.class.getName());
        LanePools.install();

        ExecutorService threadPool = Executors.newCachedThreadPool();
        ExecutorService forkJoinPool = Executors.newWorkStealingPool(1);
        try (Lane.Binding ignored = Lane.bind(2)) {
            assertThat(threadPool.submit(Lane::current).get()).isEqualTo(2);
            assertThat(CompletableFuture.supplyAsync(Lane::current, forkJoinPool).get()).isEqualTo(2);
        } finally {
            threadPool.shutdown();
            forkJoinPool.shutdown();
        }
    }
}
