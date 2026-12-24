package com.decathlon.tzatziki.spring.parallel;

import com.decathlon.tzatziki.utils.Lane;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;
import org.springframework.cache.Cache;
import org.springframework.cache.CacheManager;
import org.springframework.cache.concurrent.ConcurrentMapCache;
import org.springframework.cache.interceptor.SimpleKey;
import org.springframework.cache.support.SimpleCacheManager;
import org.springframework.core.task.AsyncTaskExecutor;
import org.springframework.core.task.support.TaskExecutorAdapter;
import org.springframework.util.SerializationUtils;

import java.io.Serializable;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.Future;

import static org.assertj.core.api.Assertions.assertThat;

class LaneBeanPostProcessorParallelTest {

    private final LaneBeanPostProcessor postProcessor = new LaneBeanPostProcessor();

    static List<Object> keys() {
        return List.of("key", new SimpleKey("key", 1));
    }

    @ParameterizedTest
    @MethodSource("keys")
    void a_cache_serializing_its_keys_is_isolated_per_lane(Object key) {
        Cache cache = cache(new ConcurrentMapCache("cache") {
            @Override
            protected Object lookup(Object laneKey) {
                return super.lookup(SerializationUtils.clone((Serializable) laneKey));
            }
        });

        try (Lane.Binding ignored = Lane.bind(1)) {
            cache.put(key, "value");
            assertThat(cache.get(key, String.class)).isEqualTo("value");
        }
        try (Lane.Binding ignored = Lane.bind(2)) {
            assertThat(cache.get(key)).isNull();
        }
    }

    @Test
    void a_cache_restricted_to_string_keys_still_receives_strings() {
        Cache cache = cache(new ConcurrentMapCache("cache") {
            @Override
            public void put(Object key, Object value) {
                super.put(String.class.cast(key), value);
            }
        });

        try (Lane.Binding ignored = Lane.bind(1)) {
            cache.put("key", "value");
            assertThat(cache.get("key", String.class)).isEqualTo("value");
        }
    }

    @Test
    void an_executor_with_final_methods_carries_the_lane() throws Exception {
        AsyncTaskExecutor executor = (AsyncTaskExecutor) postProcessor
                .postProcessAfterInitialization(new ExecutorWithFinalMethods(new TaskExecutorAdapter(task -> new Thread(task).start())), "executor");

        try (Lane.Binding ignored = Lane.bind(2)) {
            assertThat(executor.submit(Lane::current).get()).isEqualTo(2);
        }
    }

    private Cache cache(Cache cache) {
        SimpleCacheManager cacheManager = new SimpleCacheManager();
        cacheManager.setCaches(List.of(cache));
        cacheManager.initializeCaches();
        return ((CacheManager) postProcessor.postProcessAfterInitialization(cacheManager, "cacheManager")).getCache("cache");
    }

    // like the ones of Spring Security
    static class ExecutorWithFinalMethods implements AsyncTaskExecutor {

        private final AsyncTaskExecutor delegate;

        ExecutorWithFinalMethods(AsyncTaskExecutor delegate) {
            this.delegate = delegate;
        }

        @Override
        public final void execute(Runnable task) {
            delegate.execute(task);
        }

        @Override
        public final <T> Future<T> submit(Callable<T> task) {
            return delegate.submit(task);
        }
    }
}
