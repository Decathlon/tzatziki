package com.decathlon.tzatziki.logging;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.turbo.TurboFilter;
import ch.qos.logback.core.spi.FilterReply;
import com.decathlon.tzatziki.utils.LaneLocal;
import org.slf4j.Marker;

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * The loggers are shared by all the scenarios, so when they run in parallel their levels are resolved per lane.
 */
public class LaneLevelFilter extends TurboFilter {

    private final LaneLocal<Levels> levels = new LaneLocal<>(() -> null);

    public void setLevels(Level root, Map<String, Level> loggers) {
        levels.set(new Levels(root, Map.copyOf(loggers), new ConcurrentHashMap<>()));
    }

    @Override
    public FilterReply decide(Marker marker, Logger logger, Level level, String format, Object[] params, Throwable t) {
        Levels current = levels.get();
        if (current == null) {
            return FilterReply.NEUTRAL;
        }
        return level.isGreaterOrEqual(current.of(logger.getName())) ? FilterReply.ACCEPT : FilterReply.DENY;
    }

    private record Levels(Level root, Map<String, Level> loggers, Map<String, Level> resolved) {

        Level of(String logger) {
            return resolved.computeIfAbsent(logger, this::resolve);
        }

        private Level resolve(String logger) {
            for (String name = logger; !name.isEmpty(); name = parentOf(name)) {
                Level level = loggers.get(name);
                if (level != null) {
                    return level;
                }
            }
            return loggers.getOrDefault(org.slf4j.Logger.ROOT_LOGGER_NAME, root);
        }

        private static String parentOf(String name) {
            return name.substring(0, Math.max(0, Math.max(name.lastIndexOf('.'), name.lastIndexOf('$'))));
        }
    }
}
