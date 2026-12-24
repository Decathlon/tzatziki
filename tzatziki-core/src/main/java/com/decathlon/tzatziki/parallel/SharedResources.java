package com.decathlon.tzatziki.parallel;

import com.decathlon.tzatziki.utils.Fields;
import com.decathlon.tzatziki.utils.Lane;
import io.cucumber.java.Scenario;
import io.cucumber.plugin.event.PickleStepTestStep;
import io.cucumber.plugin.event.TestCase;
import io.cucumber.plugin.event.TestStep;
import lombok.AccessLevel;
import lombok.NoArgsConstructor;
import lombok.extern.slf4j.Slf4j;

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

@Slf4j
@NoArgsConstructor(access = AccessLevel.PRIVATE)
public final class SharedResources {

    private static final Map<String, Boolean> SHARED_CLASSES = new ConcurrentHashMap<>();

    /**
     * The steps have to be known before running the first one, since the application might use the resource before them.
     */
    public static boolean areUsedBy(Scenario scenario) {
        TestCase testCase;
        try {
            // Cucumber doesn't expose the steps to the hooks
            testCase = Fields.getValue(Fields.getValue(scenario, "delegate"), "testCase");
        } catch (RuntimeException | Error e) {
            log.warn("couldn't read the steps of the scenario '{}', it will wait for the shared resources", scenario.getName(), e);
            return true;
        }
        // not the hooks, which are executed for every scenario
        return testCase.getTestSteps().stream()
                .filter(PickleStepTestStep.class::isInstance)
                .map(TestStep::getCodeLocation)
                .anyMatch(SharedResources::isShared);
    }

    // the location is the one of a method, such as: com.decathlon.Steps.a_step(java.lang.String)
    private static boolean isShared(String location) {
        int arguments = location == null ? -1 : location.indexOf('(');
        int method = arguments < 0 ? -1 : location.lastIndexOf('.', arguments);
        return method > 0 && SHARED_CLASSES.computeIfAbsent(location.substring(0, method), className -> {
            try {
                SharedResource sharedResource = Class.forName(className, false, Thread.currentThread().getContextClassLoader())
                        .getAnnotation(SharedResource.class);
                return sharedResource != null
                        && (sharedResource.unless().isEmpty() || !Boolean.parseBoolean(Lane.configuration(sharedResource.unless(), "false")));
            } catch (ClassNotFoundException e) {
                return false;
            }
        });
    }
}
