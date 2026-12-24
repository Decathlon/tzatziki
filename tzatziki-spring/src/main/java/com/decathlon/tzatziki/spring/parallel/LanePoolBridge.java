package com.decathlon.tzatziki.spring.parallel;

import java.util.function.UnaryOperator;

/**
 * Called by the thread pools of the JDK, hence loaded by the bootstrap class loader: it can't depend on anything else than the JDK.
 * A copy of it might also be loaded from the classpath, that nothing calls: see {@link LanePools}.
 */
public final class LanePoolBridge {

    public static volatile UnaryOperator<Runnable> wrapper;

    private LanePoolBridge() {
    }

    public static Runnable wrap(Runnable task) {
        UnaryOperator<Runnable> current = wrapper;
        return current == null || task == null ? task : current.apply(task);
    }
}
