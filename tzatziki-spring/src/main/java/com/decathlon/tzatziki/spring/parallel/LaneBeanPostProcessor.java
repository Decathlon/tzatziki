package com.decathlon.tzatziki.spring.parallel;

import com.decathlon.tzatziki.utils.Lane;
import org.springframework.beans.factory.BeanFactory;
import org.springframework.beans.factory.BeanFactoryAware;
import org.springframework.beans.factory.DisposableBean;
import org.springframework.beans.factory.config.BeanPostProcessor;
import org.springframework.beans.factory.config.ConfigurableListableBeanFactory;
import org.springframework.cache.CacheManager;
import org.springframework.core.task.SimpleAsyncTaskExecutor;
import org.springframework.core.task.TaskDecorator;
import org.springframework.core.task.TaskExecutor;
import org.springframework.scheduling.TaskScheduler;
import org.springframework.scheduling.concurrent.ThreadPoolTaskExecutor;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.util.ClassUtils;

import java.lang.reflect.Modifier;
import java.util.Arrays;
import java.util.concurrent.Executor;

/**
 * Carries the lane to the threads of the executors and of the schedulers, isolates the caches per lane, and routes the
 * RestClients to the mocks of the lane.
 */
public class LaneBeanPostProcessor implements BeanPostProcessor, BeanFactoryAware, DisposableBean {

    private static final boolean REST_CLIENT = ClassUtils.isPresent("org.springframework.web.client.RestClient", LaneBeanPostProcessor.class.getClassLoader())
            && ClassUtils.isPresent("com.decathlon.tzatziki.steps.HttpSteps", LaneBeanPostProcessor.class.getClassLoader());
    static final boolean REDIS = ClassUtils.isPresent("org.springframework.data.redis.connection.lettuce.LettuceConnectionFactory", LaneBeanPostProcessor.class.getClassLoader())
            && ClassUtils.isPresent("io.lettuce.core.RedisClient", LaneBeanPostProcessor.class.getClassLoader());

    private final LaneRedis redis = REDIS ? new LaneRedis() : null;
    private ConfigurableListableBeanFactory beanFactory;

    @Override
    public void setBeanFactory(BeanFactory beanFactory) {
        this.beanFactory = (ConfigurableListableBeanFactory) beanFactory;
    }

    @Override
    public Object postProcessBeforeInitialization(Object bean, String beanName) {
        if (bean instanceof ThreadPoolTaskExecutor executor) {
            executor.setTaskDecorator(carryingLane(executor, ThreadPoolTaskExecutor.class));
        } else if (bean instanceof SimpleAsyncTaskExecutor executor) {
            executor.setTaskDecorator(carryingLane(executor, SimpleAsyncTaskExecutor.class));
        } else if (LaneBeans.QUARTZ) {
            LaneQuartz.configure(bean);
        }
        return bean;
    }

    @Override
    public Object postProcessAfterInitialization(Object bean, String beanName) {
        if (bean instanceof CacheManager cacheManager) {
            if (redis != null && redis.isRouted() && LaneRedis.isRedisCacheManager(bean)) {
                return bean;
            }
            return new LaneCacheManager(cacheManager);
        }
        if (bean instanceof TaskScheduler || (bean instanceof TaskExecutor && !isDecorated(bean))) {
            return LaneCarrier.proxy(bean, isExtensible(bean.getClass()));
        }
        if (bean instanceof Executor && !isDecorated(bean) && isDeclaredAsAnInterface(beanName)) {
            return LaneCarrier.proxy(bean, false);
        }
        Object result = redis == null ? bean : redis.routed(bean);
        return REST_CLIENT ? LaneRestClient.routed(result) : result;
    }

    @Override
    public void destroy() {
        if (redis != null) {
            redis.close();
        }
    }

    // a final method would be executed on the proxy itself, whose fields are empty
    private static boolean isExtensible(Class<?> type) {
        return !Modifier.isFinal(type.getModifiers()) && Arrays.stream(type.getMethods())
                .filter(method -> method.getDeclaringClass() != Object.class)
                .noneMatch(method -> Modifier.isFinal(method.getModifiers()) && !Modifier.isStatic(method.getModifiers()));
    }

    private static boolean isDecorated(Object executor) {
        return executor instanceof ThreadPoolTaskExecutor || executor instanceof SimpleAsyncTaskExecutor;
    }

    // the classes of the JDK can't be extended by a proxy, so it can't be injected in place of a ThreadPoolExecutor
    private boolean isDeclaredAsAnInterface(String beanName) {
        if (!beanFactory.containsBeanDefinition(beanName)) {
            return false;
        }
        Class<?> declaredType = beanFactory.getMergedBeanDefinition(beanName).getResolvableType().resolve();
        return declaredType != null && declaredType.isInterface();
    }

    private static TaskDecorator carryingLane(Object executor, Class<?> type) {
        // there is no getter for the decorator the application might have configured
        TaskDecorator existing = (TaskDecorator) ReflectionTestUtils.getField(executor, type, "taskDecorator");
        return task -> LaneTasks.track(Lane.wrap(existing == null ? task : existing.decorate(task)));
    }
}
