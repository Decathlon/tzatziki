package com.decathlon.tzatziki.spring.parallel;

import com.decathlon.tzatziki.utils.Lane;
import org.springframework.beans.factory.config.BeanPostProcessor;
import org.springframework.cache.CacheManager;
import org.springframework.core.task.SimpleAsyncTaskExecutor;
import org.springframework.core.task.TaskDecorator;
import org.springframework.scheduling.concurrent.ThreadPoolTaskExecutor;
import org.springframework.test.util.ReflectionTestUtils;

/**
 * Carries the lane to the threads of the Spring executors, and isolates the caches per lane.
 */
public class LaneBeanPostProcessor implements BeanPostProcessor {

    @Override
    public Object postProcessBeforeInitialization(Object bean, String beanName) {
        if (bean instanceof ThreadPoolTaskExecutor executor) {
            executor.setTaskDecorator(carryingLane(executor, ThreadPoolTaskExecutor.class));
        } else if (bean instanceof SimpleAsyncTaskExecutor executor) {
            executor.setTaskDecorator(carryingLane(executor, SimpleAsyncTaskExecutor.class));
        }
        return bean;
    }

    @Override
    public Object postProcessAfterInitialization(Object bean, String beanName) {
        return bean instanceof CacheManager cacheManager ? new LaneCacheManager(cacheManager) : bean;
    }

    private static TaskDecorator carryingLane(Object executor, Class<?> type) {
        // there is no getter for the decorator the application might have configured
        TaskDecorator existing = (TaskDecorator) ReflectionTestUtils.getField(executor, type, "taskDecorator");
        return existing == null ? Lane::wrap : task -> Lane.wrap(existing.decorate(task));
    }
}
