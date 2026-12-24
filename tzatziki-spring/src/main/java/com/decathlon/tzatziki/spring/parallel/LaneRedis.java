package com.decathlon.tzatziki.spring.parallel;

import com.decathlon.tzatziki.utils.Lane;
import com.decathlon.tzatziki.utils.LaneLocal;
import org.springframework.aop.TargetSource;
import org.springframework.aop.framework.ProxyFactory;
import org.springframework.data.redis.cache.RedisCacheManager;
import org.springframework.data.redis.connection.RedisStandaloneConfiguration;
import org.springframework.data.redis.connection.lettuce.LettuceClientConfiguration;
import org.springframework.data.redis.connection.lettuce.LettuceConnectionFactory;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;

/**
 * Gives each lane its own logical database of the Redis server. The threads without a lane use the one of the application.
 */
class LaneRedis {

    private final List<LaneLocal<LettuceConnectionFactory>> factories = new CopyOnWriteArrayList<>();

    static boolean isRedisCacheManager(Object bean) {
        return bean instanceof RedisCacheManager;
    }

    /**
     * whether there is nothing else to do for the caches stored in Redis
     */
    boolean isRouted() {
        return !factories.isEmpty();
    }

    Object routed(Object bean) {
        if (!(bean instanceof LettuceConnectionFactory factory) || !isRoutable(factory)) {
            return bean;
        }
        LaneLocal<LettuceConnectionFactory> perLane = new LaneLocal<>(() -> Lane.isBound() ? inDatabaseOfTheLane(factory) : factory);
        factories.add(perLane);
        ProxyFactory proxy = new ProxyFactory();
        proxy.setProxyTargetClass(true);
        proxy.setTargetClass(factory.getClass());
        proxy.setTargetSource(new TargetSource() {
            @Override
            public Class<?> getTargetClass() {
                return factory.getClass();
            }

            @Override
            public Object getTarget() {
                return perLane.get();
            }
        });
        return proxy.getProxy(factory.getClass().getClassLoader());
    }

    static boolean isRoutable(LettuceConnectionFactory factory) {
        return !factory.isClusterAware() && !factory.isRedisSentinelAware();
    }

    static LettuceConnectionFactory inDatabaseOfTheLane(LettuceConnectionFactory factory) {
        RedisStandaloneConfiguration source = factory.getStandaloneConfiguration();
        RedisStandaloneConfiguration configuration = new RedisStandaloneConfiguration(source.getHostName(), source.getPort());
        configuration.setUsername(source.getUsername());
        configuration.setPassword(source.getPassword());
        configuration.setDatabase(source.getDatabase() + Lane.current());
        LettuceConnectionFactory result = new LaneConnectionFactory(configuration, factory.getClientConfiguration());
        result.setShareNativeConnection(factory.getShareNativeConnection());
        result.setValidateConnection(factory.getValidateConnection());
        result.setConvertPipelineAndTxResults(factory.getConvertPipelineAndTxResults());
        result.afterPropertiesSet();
        result.start();
        return result;
    }

    void close() {
        List<LettuceConnectionFactory> all = new ArrayList<>();
        factories.forEach(perLane -> all.addAll(perLane.all()));
        all.forEach(LettuceConnectionFactory::destroy);
    }

    static class LaneConnectionFactory extends LettuceConnectionFactory {
        LaneConnectionFactory(RedisStandaloneConfiguration configuration, LettuceClientConfiguration clientConfiguration) {
            super(configuration, clientConfiguration);
        }
    }
}
