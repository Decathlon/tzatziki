package com.decathlon.tzatziki.spring.parallel;

import com.decathlon.tzatziki.utils.Lane;
import com.decathlon.tzatziki.utils.LaneProxySelector;
import lombok.extern.slf4j.Slf4j;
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
@Slf4j
public class LaneContextCustomizerFactory implements ContextCustomizerFactory {

    @Override
    public ContextCustomizer createContextCustomizer(Class<?> testClass, List<ContextConfigurationAttributes> configAttributes) {
        return Lane.isParallel() ? new LaneContextCustomizer() : null;
    }

    // a record, since the customizers are part of the key used to cache the application context
    record LaneContextCustomizer() implements ContextCustomizer {

        @Override
        public void customizeContext(ConfigurableApplicationContext context, MergedContextConfiguration mergedConfig) {
            if (ClassUtils.isPresent("com.decathlon.tzatziki.steps.HttpSteps", context.getClassLoader())) {
                // before the creation of the beans, since the HttpClient of the JDK reads the default selector when it is built
                LaneProxySelector.install();
            }
            if (ClassUtils.isPresent("net.bytebuddy.agent.ByteBuddyAgent", context.getClassLoader())) {
                LanePools.install();
                if (ClassUtils.isPresent("org.mockito.Mockito", context.getClassLoader())) {
                    LaneMocks.install(context);
                }
            } else {
                log.warn("add net.bytebuddy:byte-buddy-agent (or Mockito) to the test classpath if your scenarios running in parallel use thread pools that are not beans");
            }
            BeanDefinitionRegistry registry = (BeanDefinitionRegistry) context.getBeanFactory();
            registry.registerBeanDefinition("tzatzikiLaneBeanPostProcessor", new RootBeanDefinition(LaneBeanPostProcessor.class));
            registry.registerBeanDefinition("tzatzikiLaneBeans", new RootBeanDefinition(LaneBeans.class));
            if (ClassUtils.isPresent("jakarta.servlet.Filter", context.getClassLoader())) {
                registry.registerBeanDefinition("tzatzikiLaneFilter", new RootBeanDefinition(LaneFilter.class));
            }
            if (ClassUtils.isPresent("reactor.core.publisher.Hooks", context.getClassLoader())) {
                if (ClassUtils.isPresent("org.springframework.web.server.WebFilter", context.getClassLoader())) {
                    registry.registerBeanDefinition("tzatzikiLaneWebFilter", new RootBeanDefinition(LaneWebFilter.class));
                }
                if (ClassUtils.isPresent("io.micrometer.context.ContextRegistry", context.getClassLoader())) {
                    LaneThreadLocalAccessor.register();
                } else {
                    log.warn("add io.micrometer:context-propagation to the test classpath if your scenarios running in parallel use mocks or data from the Reactor threads");
                }
            }
        }
    }
}
