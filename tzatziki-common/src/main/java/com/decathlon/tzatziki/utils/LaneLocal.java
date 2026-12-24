package com.decathlon.tzatziki.utils;

import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Supplier;

/**
 * A value held once per {@link Lane}, or only once when the scenarios are not executed in parallel.
 */
public class LaneLocal<T> {

    private final Map<Integer, AtomicReference<T>> values = new ConcurrentHashMap<>();
    private final Supplier<T> initialValue;

    public LaneLocal(Supplier<T> initialValue) {
        this.initialValue = initialValue;
    }

    public T get() {
        return reference().get();
    }

    public void set(T value) {
        reference().set(value);
    }

    /**
     * the values of all the lanes that have been initialized so far
     */
    public List<T> all() {
        return values.values().stream().map(AtomicReference::get).toList();
    }

    public void clear() {
        values.clear();
    }

    private AtomicReference<T> reference() {
        return values.computeIfAbsent(Lane.current(), lane -> new AtomicReference<>(initialValue.get()));
    }
}
