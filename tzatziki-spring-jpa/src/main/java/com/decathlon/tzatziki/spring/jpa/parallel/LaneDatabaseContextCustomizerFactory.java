package com.decathlon.tzatziki.spring.jpa.parallel;

import com.decathlon.tzatziki.spring.parallel.LaneContextCustomizerFactory;
import com.decathlon.tzatziki.utils.Lane;
import org.springframework.beans.factory.support.BeanDefinitionRegistry;
import org.springframework.beans.factory.support.RootBeanDefinition;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.test.context.ContextConfigurationAttributes;
import org.springframework.test.context.ContextCustomizer;
import org.springframework.test.context.ContextCustomizerFactory;
import org.springframework.test.context.MergedContextConfiguration;

import java.util.List;

/**
 * Gives each {@link Lane} its own database when the scenarios are executed in parallel, does nothing otherwise.
 */
public class LaneDatabaseContextCustomizerFactory implements ContextCustomizerFactory {

    @Override
    public ContextCustomizer createContextCustomizer(Class<?> testClass, List<ContextConfigurationAttributes> configAttributes) {
        return LaneContextCustomizerFactory.concerns(testClass) ? new LaneDatabaseContextCustomizer() : null;
    }

    // a record, since the customizers are part of the key used to cache the application context
    record LaneDatabaseContextCustomizer() implements ContextCustomizer {

        @Override
        public void customizeContext(ConfigurableApplicationContext context, MergedContextConfiguration mergedConfig) {
            ((BeanDefinitionRegistry) context.getBeanFactory()).registerBeanDefinition(
                    "tzatzikiLaneDatabaseBeanPostProcessor", new RootBeanDefinition(LaneDatabaseBeanPostProcessor.class));
        }
    }
}
