package com.decathlon.tzatziki.spring.parallel;

import com.decathlon.tzatziki.utils.Lane;
import lombok.AccessLevel;
import lombok.NoArgsConstructor;
import org.quartz.simpl.SimpleThreadPool;
import org.quartz.spi.ThreadExecutor;
import org.springframework.beans.factory.BeanFactoryUtils;
import org.springframework.beans.factory.config.ConfigurableListableBeanFactory;
import org.springframework.scheduling.quartz.SchedulerFactoryBean;
import org.springframework.test.util.ReflectionTestUtils;

import java.util.Arrays;
import java.util.List;
import java.util.Properties;

import static org.quartz.impl.StdSchedulerFactory.PROP_THREAD_EXECUTOR_CLASS;
import static org.quartz.impl.StdSchedulerFactory.PROP_THREAD_POOL_CLASS;

/**
 * There is one Quartz scheduler per lane, whose threads all belong to that lane: it only knows the jobs of its scenario,
 * and can be paused or cleared without any effect on the others.
 */
@NoArgsConstructor(access = AccessLevel.PRIVATE)
final class LaneQuartz {

    static List<String> schedulersOf(ConfigurableListableBeanFactory beanFactory) {
        return Arrays.stream(beanFactory.getBeanNamesForType(SchedulerFactoryBean.class, true, false))
                .map(BeanFactoryUtils::transformedBeanName)
                .toList();
    }

    static void configure(Object bean) {
        if (bean instanceof SchedulerFactoryBean scheduler) {
            Properties properties = new Properties();
            Properties existing = (Properties) ReflectionTestUtils.getField(scheduler, SchedulerFactoryBean.class, "quartzProperties");
            if (existing != null) {
                properties.putAll(existing);
            }
            properties.putIfAbsent(PROP_THREAD_EXECUTOR_CLASS, LaneThreadExecutor.class.getName());
            if (SimpleThreadPool.class.getName().equals(properties.getProperty(PROP_THREAD_POOL_CLASS, SimpleThreadPool.class.getName()))) {
                properties.setProperty(PROP_THREAD_POOL_CLASS, LaneThreadPool.class.getName());
            }
            scheduler.setQuartzProperties(properties);
        }
    }

    /**
     * Starts the threads which look for the jobs to execute.
     */
    public static class LaneThreadExecutor implements ThreadExecutor {

        @Override
        public void execute(Thread thread) {
            Thread bound = new Thread(Lane.wrap(thread), thread.getName());
            bound.setDaemon(true);
            bound.start();
        }

        @Override
        public void initialize() {
            // nothing to initialize
        }
    }

    /**
     * Executes the jobs.
     */
    public static class LaneThreadPool extends SimpleThreadPool {

        @Override
        public boolean runInThread(Runnable runnable) {
            return super.runInThread(runnable == null ? null : Lane.wrap(runnable));
        }
    }
}
