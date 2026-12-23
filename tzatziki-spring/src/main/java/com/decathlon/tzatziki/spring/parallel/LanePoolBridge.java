package com.decathlon.tzatziki.spring.parallel;

import java.util.function.UnaryOperator;

/**
 * Called by the thread pools of the JDK, hence loaded by the bootstrap class loader: it can't depend on anything else than the JDK,
 * and must not be loaded before {@link LanePools} has made it available there.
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
