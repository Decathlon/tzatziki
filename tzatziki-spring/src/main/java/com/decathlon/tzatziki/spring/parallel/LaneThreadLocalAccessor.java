package com.decathlon.tzatziki.spring.parallel;

import com.decathlon.tzatziki.utils.Lane;
import io.micrometer.context.ContextRegistry;
import io.micrometer.context.ThreadLocalAccessor;
import reactor.core.publisher.Hooks;

/**
 * Makes the lane follow the reactive pipelines from one thread to another.
 */
class LaneThreadLocalAccessor implements ThreadLocalAccessor<Integer> {

    static void register() {
        ContextRegistry.getInstance().registerThreadLocalAccessor(new LaneThreadLocalAccessor());
        Hooks.enableAutomaticContextPropagation();
    }

    @Override
    public Object key() {
        return LaneWebFilter.KEY;
    }

    @Override
    public Integer getValue() {
        return Lane.isBound() ? Lane.current() : null;
    }

    // the previous lane is restored by the caller
    @Override
    @SuppressWarnings("resource")
    public void setValue(Integer lane) {
        Lane.bind(lane);
    }

    // the pipeline carries no lane when it is subscribed without block(), so we keep the one of the thread
    @Override
    public void setValue() {
    }

    @Override
    public void restore() {
        setValue(Lane.NONE);
    }
}
