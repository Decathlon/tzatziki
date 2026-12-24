package com.decathlon.tzatziki.parallel;

import com.decathlon.tzatziki.utils.Lane;
import lombok.extern.slf4j.Slf4j;
import org.junit.platform.launcher.LauncherSession;
import org.junit.platform.launcher.LauncherSessionListener;

import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.util.Map;
import java.util.Properties;

import static io.cucumber.junit.platform.engine.Constants.*;

/**
 * Makes Cucumber run as many scenarios at once as there are {@link Lane}s, so that a single property enables everything.
 * What is explicitly configured by the project is left untouched.
 */
@Slf4j
public class LaneLauncherSessionListener implements LauncherSessionListener {

    @Override
    public void launcherSessionOpened(LauncherSession session) {
        if (!Lane.isParallel()) {
            return;
        }
        require("org.junit.platform.engine.support.hierarchical.ParallelHierarchicalTestExecutorServiceFactory", "JUnit 6.1");
        require("io.cucumber.core.plugin.JsonInstance", "Cucumber 8.1");
        Properties configured = configurationFile();
        if ("false".equalsIgnoreCase(Lane.configuration(PARALLEL_EXECUTION_ENABLED_PROPERTY_NAME, "true").trim())) {
            log.warn("the scenarios will run one by one despite {}={}, because your project sets {}=false: remove it to run them in parallel",
                    Lane.LANES_PROPERTY, Lane.count(), PARALLEL_EXECUTION_ENABLED_PROPERTY_NAME);
        }
        if (isConfigured(PARALLEL_CONFIG_STRATEGY_PROPERTY_NAME, configured)) {
            setDefault(PARALLEL_EXECUTION_ENABLED_PROPERTY_NAME, "true", configured);
            return;
        }
        // the size of the pool is not limited: the additional threads wait for a lane
        Map.of(
                PARALLEL_EXECUTION_ENABLED_PROPERTY_NAME, "true",
                PARALLEL_CONFIG_STRATEGY_PROPERTY_NAME, "fixed",
                PARALLEL_CONFIG_FIXED_PARALLELISM_PROPERTY_NAME, String.valueOf(Lane.count())
        ).forEach((property, value) -> setDefault(property, value, configured));
    }

    // a project often forces older versions than the ones of Tzatziki, through the BOM of Spring Boot for instance
    static void require(String className, String version) {
        try {
            Class.forName(className, false, LaneLauncherSessionListener.class.getClassLoader());
        } catch (ClassNotFoundException e) {
            throw new IllegalStateException("tzatziki.parallel.lanes needs %s or later, but your project uses an older version: upgrade it, or remove the property to run the scenarios one by one"
                    .formatted(version), e);
        }
    }

    private static void setDefault(String property, String value, Properties configured) {
        if (!isConfigured(property, configured)) {
            System.setProperty(property, value);
        }
    }

    private static boolean isConfigured(String property, Properties configured) {
        return System.getProperty(property) != null || configured.containsKey(property);
    }

    private static Properties configurationFile() {
        Properties properties = new Properties();
        ClassLoader classLoader = Thread.currentThread().getContextClassLoader();
        try (InputStream file = classLoader.getResourceAsStream(Lane.CONFIGURATION_FILE)) {
            if (file != null) {
                properties.load(file);
            }
        } catch (IOException e) {
            throw new UncheckedIOException("couldn't read " + Lane.CONFIGURATION_FILE, e);
        }
        return properties;
    }
}
