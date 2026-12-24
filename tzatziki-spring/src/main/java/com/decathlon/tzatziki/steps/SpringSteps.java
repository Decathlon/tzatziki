package com.decathlon.tzatziki.steps;

import com.decathlon.tzatziki.spring.parallel.LaneBeans;
import com.decathlon.tzatziki.spring.parallel.LaneTasks;
import com.decathlon.tzatziki.utils.Comparison;
import com.decathlon.tzatziki.utils.Guard;
import com.decathlon.tzatziki.utils.JacksonMapper;
import com.decathlon.tzatziki.utils.Lane;
import com.decathlon.tzatziki.utils.Mapper;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.cucumber.java.After;
import io.cucumber.java.Before;
import io.cucumber.java.en.Given;
import io.cucumber.java.en.Then;
import org.jetbrains.annotations.NotNull;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.cache.Cache;
import org.springframework.cache.CacheManager;
import org.springframework.context.ApplicationContext;
import org.springframework.scheduling.concurrent.ThreadPoolTaskExecutor;

import java.util.*;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Executor;
import java.util.concurrent.Executors;
import java.util.function.Predicate;

import static com.decathlon.tzatziki.utils.Comparison.COMPARING_WITH;
import static com.decathlon.tzatziki.utils.Guard.GUARD;
import static com.decathlon.tzatziki.utils.Guard.always;
import static com.decathlon.tzatziki.utils.Patterns.*;
import static org.junit.jupiter.api.Assertions.assertNotNull;

@SuppressWarnings("java:S100") // Allow method names with underscores for BDD steps
public class SpringSteps {

    private static final Executor CACHE_CLEARING = Executors.newCachedThreadPool(runnable -> {
        Thread thread = new Thread(runnable, "tzatziki-cache-clearing");
        thread.setDaemon(true);
        return thread;
    });

    private final ObjectSteps objects;
    private final HttpSteps http;
    @Autowired
    private ApplicationContext applicationContext;
    @Autowired(required = false)
    private List<CacheManager> cacheManagers;
    @Autowired(required = false)
    private ObjectMapper objectMapper;

    @Autowired(required = false)
    private ThreadPoolTaskExecutor taskExecutor;
    
    @Value("${local.server.port:#{null}}")
    private Integer localServerPort;

    public static boolean copyNamingStrategyFromSpringMapper = true;
    public static boolean clearThreadPoolExecutor = false;

    public SpringSteps(ObjectSteps objects, HttpSteps http) {
        this.objects = objects;
        this.http = http;
    }

    public ApplicationContext applicationContext() {
        return applicationContext;
    }

    @Before(order = -1)
    public void before() {
        if(Objects.nonNull(localServerPort)){
            http.setRelativeUrlRewriter(path -> "http://localhost:%s%s".formatted(localServerPort, path));
        }
        if (applicationContext != null) {
            // they could otherwise fill again the caches and the database once cleaned
            LaneTasks.awaitPrevious();
            we_clear_all_the_caches(always());
            applicationContext.getBeanProvider(LaneBeans.class).ifAvailable(LaneBeans::startSchedulers);

            synchronized (SpringSteps.class) {
                if (copyNamingStrategyFromSpringMapper) {
                    if (Mapper.isJackson3()) {
                        if (Jackson3NamingStrategyConfigurer.copyFrom(applicationContext)) {
                            // not thread-safe but it's a test setup static configuration:
                            copyNamingStrategyFromSpringMapper = false; // NOSONAR
                        }
                    } else if (Objects.nonNull(objectMapper)) {
                        JacksonMapper.with(mapper -> mapper.setPropertyNamingStrategy(objectMapper.getPropertyNamingStrategy()));
                        // not thread-safe but it's a test setup static configuration:
                        copyNamingStrategyFromSpringMapper = false; // NOSONAR
                    }
                }
            }

            objects.add("_application", applicationContext);
        }

        if (canClearThreadPoolExecutor()) {
            taskExecutor.initialize();
        }

    }

    @Given(THAT + GUARD + A_USER + "clears? all the caches$")
    public void we_clear_all_the_caches(Guard guard) {
        clear_caches(guard, s -> true);
    }

    @Given(THAT + GUARD + A_USER + "clears? the " + VARIABLE + " cache$")
    public void we_clear_the_cache(Guard guard, String name) {
        clear_caches(guard, name::equals);
    }

    private void clear_caches(Guard guard, Predicate<String> cachePredicate) {
        guard.in(objects, () -> {
            if (cacheManagers != null) {
                // clearing a remote cache is mostly waiting for its answer
                CompletableFuture.allOf(cacheManagers.stream()
                        .flatMap(cacheManager -> cacheManager.getCacheNames().stream()
                                .filter(cachePredicate)
                                .map(cacheManager::getCache).filter(Objects::nonNull))
                        .map(cache -> CompletableFuture.runAsync(Lane.wrap(cache::invalidate), CACHE_CLEARING))
                        .toArray(CompletableFuture[]::new)).join();
            }
        });
    }

    @Then(THAT + GUARD + "the cache " + VARIABLE + " contains" + COMPARING_WITH + "?:$")
    public void theCacheContains(Guard guard, String cacheName, Comparison comparison, Object message) {
        Cache cache = getCache(cacheName);
        guard.in(objects, () -> {
            Map<String, Object> expected = Mapper.read(this.objects.resolve(message));
            Map<String, Object> cacheMap = expected.keySet().stream().collect(HashMap::new, (m, k) -> m.put(k, cache.get(k, Object.class)), HashMap::putAll);
            comparison.compare(cacheMap, expected);
        });

    }

    @Given(THAT + GUARD + "the cache " + VARIABLE + " will contain:$")
    public void theCacheWillContain(Guard guard, String cacheName, Object message) {
        Cache cache = getCache(cacheName);
        guard.in(objects, () -> Mapper.<Map<String, Object>>read(this.objects.resolve(message)).forEach(cache::put));
    }

    @After(order = 10001)
    public void after() {
        if (canClearThreadPoolExecutor()) {
            taskExecutor.shutdown();
        }
    }

    // the other scenarios running in parallel might be using it
    private boolean canClearThreadPoolExecutor() {
        return clearThreadPoolExecutor && taskExecutor != null && Lane.isAlone();
    }

    @NotNull
    private Cache getCache(String cacheName) {
        assertNotNull(cacheManagers);
        return cacheManagers.stream()
                .map(cacheManager -> cacheManager.getCache(cacheName)).filter(Objects::nonNull)
                .findAny()
                .orElseThrow(() -> new AssertionError("cache %s is missing".formatted(cacheName)));
    }

}
