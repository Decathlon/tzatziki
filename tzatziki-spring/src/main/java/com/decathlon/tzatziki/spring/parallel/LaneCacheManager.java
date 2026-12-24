package com.decathlon.tzatziki.spring.parallel;

import com.decathlon.tzatziki.utils.LaneLocal;
import org.springframework.cache.Cache;
import org.springframework.cache.CacheManager;
import org.springframework.cache.concurrent.ConcurrentMapCache;
import org.springframework.util.function.SingletonSupplier;

import java.io.Serializable;
import java.util.Collection;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Supplier;

/**
 * Gives each lane its own view of the caches, so that a scenario neither sees nor clears the entries of another one.
 */
class LaneCacheManager implements CacheManager {

    private final CacheManager delegate;
    private final Map<String, Cache> caches = new ConcurrentHashMap<>();

    LaneCacheManager(CacheManager delegate) {
        this.delegate = delegate;
    }

    @Override
    public Cache getCache(String name) {
        return caches.computeIfAbsent(name, key -> {
            Cache cache = delegate.getCache(key);
            return cache == null ? null : new LaneCache(cache);
        });
    }

    @Override
    public Collection<String> getCacheNames() {
        return delegate.getCacheNames();
    }

    // some caches serialize their keys, and treat a failure to do so as a missing entry
    private record LaneKey(String generation, Object key) implements Serializable {
    }

    private static class LaneCache implements Cache {

        private final Cache delegate;
        // clearing the cache for a lane is done by changing the generation of its keys
        private final LaneLocal<String> generation = new LaneLocal<>(LaneCache::newGeneration);

        private final Supplier<Cache> cacheOfOtherKeys = SingletonSupplier.of(this::cacheAcceptingLaneKeys);

        private LaneCache(Cache delegate) {
            this.delegate = delegate;
        }

        private Cache cacheOf(Object key) {
            return key instanceof String ? delegate : cacheOfOtherKeys.get();
        }

        /**
         * A cache configured for another type of keys, such as Long, can't contain ours: its entries are kept in memory.
         */
        private Cache cacheAcceptingLaneKeys() {
            try {
                delegate.get(new LaneKey(newGeneration(), ""));
                return delegate;
            } catch (ClassCastException e) {
                return new ConcurrentMapCache(delegate.getName());
            }
        }

        private static String newGeneration() {
            return UUID.randomUUID().toString();
        }

        private Object laneKey(Object key) {
            // the type of the keys can be enforced by the cache, and it is usually a String
            return key instanceof String ? generation.get() + ":" + key : new LaneKey(generation.get(), key);
        }

        @Override
        public String getName() {
            return delegate.getName();
        }

        @Override
        public Object getNativeCache() {
            return delegate.getNativeCache();
        }

        @Override
        public ValueWrapper get(Object key) {
            return cacheOf(key).get(laneKey(key));
        }

        @Override
        public <T> T get(Object key, Class<T> type) {
            return cacheOf(key).get(laneKey(key), type);
        }

        @Override
        public <T> T get(Object key, Callable<T> valueLoader) {
            return cacheOf(key).get(laneKey(key), valueLoader);
        }

        @Override
        public CompletableFuture<?> retrieve(Object key) {
            return cacheOf(key).retrieve(laneKey(key));
        }

        @Override
        public <T> CompletableFuture<T> retrieve(Object key, Supplier<CompletableFuture<T>> valueLoader) {
            return cacheOf(key).retrieve(laneKey(key), valueLoader);
        }

        @Override
        public void put(Object key, Object value) {
            cacheOf(key).put(laneKey(key), value);
        }

        @Override
        public ValueWrapper putIfAbsent(Object key, Object value) {
            return cacheOf(key).putIfAbsent(laneKey(key), value);
        }

        @Override
        public void evict(Object key) {
            cacheOf(key).evict(laneKey(key));
        }

        @Override
        public boolean evictIfPresent(Object key) {
            return cacheOf(key).evictIfPresent(laneKey(key));
        }

        @Override
        public void clear() {
            generation.set(newGeneration());
        }

        @Override
        public boolean invalidate() {
            clear();
            return true;
        }
    }
}
