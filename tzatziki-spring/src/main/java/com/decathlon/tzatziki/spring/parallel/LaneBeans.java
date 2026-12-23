package com.decathlon.tzatziki.spring.parallel;

import com.decathlon.tzatziki.utils.Lane;
import com.decathlon.tzatziki.utils.LaneLocal;
import org.springframework.aop.scope.ScopedProxyUtils;
import org.springframework.beans.factory.ObjectFactory;
import org.springframework.beans.factory.config.BeanDefinition;
import org.springframework.beans.factory.config.BeanDefinitionHolder;
import org.springframework.beans.factory.config.ConfigurableListableBeanFactory;
import org.springframework.beans.factory.config.Scope;
import org.springframework.beans.factory.support.AbstractBeanDefinition;
import org.springframework.beans.factory.support.BeanDefinitionRegistry;
import org.springframework.beans.factory.support.BeanDefinitionRegistryPostProcessor;

import java.util.Arrays;
import java.util.HashMap;
import java.util.Map;

/**
 * Instantiates once per lane the beans listed in {@value #PROPERTY}, for the ones that keep a state in their fields.
 */
class LaneBeans implements BeanDefinitionRegistryPostProcessor {

    static final String PROPERTY = "tzatziki.parallel.beans";
    private static final String SCOPE = "tzatzikiLane";

    @Override
    public void postProcessBeanDefinitionRegistry(BeanDefinitionRegistry registry) {
        Arrays.stream(Lane.configuration(PROPERTY, "").split(","))
                .map(String::trim)
                .filter(name -> !name.isEmpty())
                .forEach(name -> {
                    if (!registry.containsBeanDefinition(name)) {
                        throw new IllegalStateException("there is no bean named '%s', check %s".formatted(name, PROPERTY));
                    }
                    BeanDefinition definition = registry.getBeanDefinition(name);
                    BeanDefinitionHolder proxy = ScopedProxyUtils.createScopedProxy(new BeanDefinitionHolder(definition, name), registry, true);
                    definition.setScope(SCOPE);
                    // the post processors of the application have to see the instances, not the proxy whose fields are empty
                    ((AbstractBeanDefinition) proxy.getBeanDefinition()).setSynthetic(true);
                    // Spring Boot refuses to override a definition
                    registry.removeBeanDefinition(name);
                    registry.registerBeanDefinition(name, proxy.getBeanDefinition());
                });
    }

    @Override
    public void postProcessBeanFactory(ConfigurableListableBeanFactory beanFactory) {
        beanFactory.registerScope(SCOPE, new LaneScope());
    }

    private static class LaneScope implements Scope {

        private final LaneLocal<Map<String, Object>> beans = new LaneLocal<>(HashMap::new);

        @Override
        public Object get(String name, ObjectFactory<?> objectFactory) {
            Map<String, Object> ofTheLane = beans.get();
            synchronized (ofTheLane) {
                Object bean = ofTheLane.get(name);
                if (bean == null) {
                    bean = objectFactory.getObject();
                    ofTheLane.put(name, bean);
                }
                return bean;
            }
        }

        @Override
        public Object remove(String name) {
            Map<String, Object> ofTheLane = beans.get();
            synchronized (ofTheLane) {
                return ofTheLane.remove(name);
            }
        }

        @Override
        public void registerDestructionCallback(String name, Runnable callback) {
            // these beans live as long as the application, which stops with the JVM
        }
    }
}
