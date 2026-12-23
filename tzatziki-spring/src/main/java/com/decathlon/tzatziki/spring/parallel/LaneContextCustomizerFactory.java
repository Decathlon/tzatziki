package com.decathlon.tzatziki.spring.parallel;

import com.decathlon.tzatziki.utils.Lane;
import org.springframework.beans.factory.support.BeanDefinitionRegistry;
import org.springframework.beans.factory.support.RootBeanDefinition;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.test.context.ContextConfigurationAttributes;
import org.springframework.test.context.ContextCustomizer;
import org.springframework.test.context.ContextCustomizerFactory;
import org.springframework.test.context.MergedContextConfiguration;
import org.springframework.util.ClassUtils;

import java.util.List;

/**
 * Makes the application aware of the {@link Lane}s when the scenarios are executed in parallel, does nothing otherwise.
 */
public class LaneContextCustomizerFactory implements ContextCustomizerFactory {

    @Override
    public ContextCustomizer createContextCustomizer(Class<?> testClass, List<ContextConfigurationAttributes> configAttributes) {
        return Lane.isParallel() ? new LaneContextCustomizer() : null;
    }

    // a record, since the customizers are part of the key used to cache the application context
    record LaneContextCustomizer() implements ContextCustomizer {

        @Override
        public void customizeContext(ConfigurableApplicationContext context, MergedContextConfiguration mergedConfig) {
            BeanDefinitionRegistry registry = (BeanDefinitionRegistry) context.getBeanFactory();
            registry.registerBeanDefinition("tzatzikiLaneBeanPostProcessor", new RootBeanDefinition(LaneBeanPostProcessor.class));
            if (ClassUtils.isPresent("jakarta.servlet.Filter", context.getClassLoader())) {
                registry.registerBeanDefinition("tzatzikiLaneFilter", new RootBeanDefinition(LaneFilter.class));
            }
        }
    }
}
