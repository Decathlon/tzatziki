package com.decathlon.tzatziki.spring.parallel;

import com.decathlon.tzatziki.utils.Lane;
import org.aopalliance.intercept.MethodInterceptor;
import org.aopalliance.intercept.MethodInvocation;
import org.springframework.aop.framework.ProxyFactory;
import org.springframework.scheduling.concurrent.ConcurrentTaskScheduler;
import org.springframework.scheduling.concurrent.CustomizableThreadFactory;
import org.springframework.scheduling.concurrent.SimpleAsyncTaskScheduler;
import org.springframework.scheduling.concurrent.ThreadPoolTaskScheduler;
import org.springframework.scheduling.support.TaskUtils;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.util.ErrorHandler;
import org.springframework.util.ReflectionUtils;

import java.lang.reflect.Method;
import java.util.Collection;
import java.util.Map;
import java.util.concurrent.Callable;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Executor;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.SynchronousQueue;
import java.util.concurrent.ThreadPoolExecutor;

import static java.util.concurrent.TimeUnit.SECONDS;

/**
 * Carries the lane to the tasks submitted to an executor or a scheduler. The tasks scheduled by the application itself
 * (typically the ones annotated with @Scheduled) belong to no scenario, so they are executed for each running one, at the
 * same time. Within a lane, there are as many threads as in the scheduler: the tasks overlap as they do in the application.
 */
class LaneCarrier implements MethodInterceptor {

    private static final int UNLIMITED = Integer.MAX_VALUE;

    private final Object executor;
    private final Map<LaneThreads, Executor> executors = new ConcurrentHashMap<>();

    private LaneCarrier(Object executor) {
        this.executor = executor;
    }

    /**
     * @param type whether the proxy should extend the class of the executor, or only implement its interfaces
     */
    static Object proxy(Object executor, boolean type) {
        ProxyFactory factory = new ProxyFactory(executor);
        factory.setProxyTargetClass(type);
        factory.addAdvice(new LaneCarrier(executor));
        return factory.getProxy(executor.getClass().getClassLoader());
    }

    @Override
    public Object invoke(MethodInvocation invocation) throws Throwable {
        Object[] arguments = invocation.getArguments();
        for (int i = 0; i < arguments.length; i++) {
            arguments[i] = carryingLane(invocation.getMethod(), arguments[i]);
        }
        return invocation.proceed();
    }

    private Object carryingLane(Method method, Object argument) {
        if (argument instanceof Runnable task) {
            if (method.getName().startsWith("schedule")) {
                return Lane.isBound() ? Lane.wrap(task) : forEachRunning(method, task);
            }
            return LaneTasks.track(Lane.wrap(task));
        }
        if (argument instanceof Callable<?> task) {
            Callable<?> carrying = Lane.wrapCallable(task);
            return method.getName().startsWith("schedule") ? carrying : LaneTasks.track(carrying);
        }
        if (argument instanceof Collection<?> tasks) {
            return tasks.stream().map(task -> carryingLane(method, task)).toList();
        }
        return argument;
    }

    private Runnable forEachRunning(Method method, Runnable task) {
        int threads = threads(method);
        return Lane.forEachRunning(task,
                lane -> executors.computeIfAbsent(new LaneThreads(lane, threads), LaneThreads::start),
                error -> errorHandler().handleError(error));
    }

    private int threads(Method method) {
        if (executor instanceof SimpleAsyncTaskScheduler) {
            // it has a thread per execution, except for these tasks that all share the same one
            return method.getName().equals("scheduleWithFixedDelay") ? 1 : UNLIMITED;
        }
        Object pool = executor;
        if (executor instanceof ThreadPoolTaskScheduler scheduler) {
            pool = scheduler.getScheduledThreadPoolExecutor();
        } else if (executor instanceof ConcurrentTaskScheduler) {
            pool = ReflectionTestUtils.getField(executor, ConcurrentTaskScheduler.class, "scheduledExecutor");
        }
        return pool instanceof ThreadPoolExecutor threadPool ? Math.max(1, threadPool.getCorePoolSize()) : 1;
    }

    // there is no getter for the one the application might have configured
    private ErrorHandler errorHandler() {
        boolean configurable = ReflectionUtils.findField(executor.getClass(), "errorHandler", ErrorHandler.class) != null;
        ErrorHandler configured = configurable ? (ErrorHandler) ReflectionTestUtils.getField(executor, "errorHandler") : null;
        return configured == null ? TaskUtils.getDefaultErrorHandler(true) : configured;
    }

    private record LaneThreads(int lane, int count) {

        Executor start() {
            CustomizableThreadFactory threads = new CustomizableThreadFactory("lane-%d-scheduling-".formatted(lane));
            threads.setDaemon(true);
            if (count == UNLIMITED) {
                return new ThreadPoolExecutor(0, UNLIMITED, 10, SECONDS, new SynchronousQueue<>(), threads);
            }
            ThreadPoolExecutor pool = new ThreadPoolExecutor(count, count, 10, SECONDS, new LinkedBlockingQueue<>(), threads);
            pool.allowCoreThreadTimeOut(true);
            return pool;
        }
    }
}
