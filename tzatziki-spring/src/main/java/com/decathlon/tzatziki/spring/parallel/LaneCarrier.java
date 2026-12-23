package com.decathlon.tzatziki.spring.parallel;

import com.decathlon.tzatziki.utils.Lane;
import org.aopalliance.intercept.MethodInterceptor;
import org.aopalliance.intercept.MethodInvocation;
import org.springframework.aop.framework.ProxyFactory;

import java.lang.reflect.Method;
import java.util.Collection;
import java.util.concurrent.Callable;

/**
 * Carries the lane to the tasks submitted to an executor or a scheduler. The tasks scheduled by the application itself
 * (typically the ones annotated with @Scheduled) belong to no scenario, so they are executed for each running one.
 */
class LaneCarrier implements MethodInterceptor {

    /**
     * @param type whether the proxy should extend the class of the executor, or only implement its interfaces
     */
    static Object proxy(Object executor, boolean type) {
        ProxyFactory factory = new ProxyFactory(executor);
        factory.setProxyTargetClass(type);
        factory.addAdvice(new LaneCarrier());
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

    private static Object carryingLane(Method method, Object argument) {
        if (argument instanceof Runnable task) {
            return method.getName().startsWith("schedule") && !Lane.isBound() ? Lane.forEachRunning(task) : Lane.wrap(task);
        }
        if (argument instanceof Callable<?> task) {
            return Lane.wrapCallable(task);
        }
        if (argument instanceof Collection<?> tasks) {
            return tasks.stream().map(task -> carryingLane(method, task)).toList();
        }
        return argument;
    }
}
