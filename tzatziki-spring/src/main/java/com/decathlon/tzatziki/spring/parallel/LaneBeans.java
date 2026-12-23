package com.decathlon.tzatziki.spring.parallel;

import com.decathlon.tzatziki.utils.Lane;
import com.decathlon.tzatziki.utils.LaneLocal;
import lombok.extern.slf4j.Slf4j;
import org.springframework.aop.scope.ScopedProxyUtils;
import org.springframework.beans.factory.ObjectFactory;
import org.springframework.beans.factory.config.BeanDefinition;
import org.springframework.beans.factory.config.BeanDefinitionHolder;
import org.springframework.beans.factory.config.ConfigurableListableBeanFactory;
import org.springframework.beans.factory.config.Scope;
import org.springframework.beans.factory.support.AbstractBeanDefinition;
import org.springframework.beans.factory.support.BeanDefinitionRegistry;
import org.springframework.beans.factory.support.BeanDefinitionRegistryPostProcessor;
import org.springframework.context.SmartLifecycle;
import org.springframework.util.ClassUtils;

import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Stream;

/**
 * Instantiates once per lane the Quartz schedulers and the beans listed in {@value #PROPERTY}, for the ones that keep a
 * state in their fields.
 */
@Slf4j
public class LaneBeans implements BeanDefinitionRegistryPostProcessor {

    static final String PROPERTY = "tzatziki.parallel.beans";
    private static final String SCOPE = "tzatzikiLane";
    static final boolean QUARTZ = ClassUtils.isPresent("org.quartz.Scheduler", LaneBeans.class.getClassLoader())
            && ClassUtils.isPresent("org.springframework.scheduling.quartz.SchedulerFactoryBean", LaneBeans.class.getClassLoader());

    private List<String> schedulers = List.of();
    private ConfigurableListableBeanFactory beanFactory;

    @Override
    public void postProcessBeanDefinitionRegistry(BeanDefinitionRegistry registry) {
        if (QUARTZ) {
            schedulers = LaneQuartz.schedulersOf((ConfigurableListableBeanFactory) registry);
        }
        Stream.concat(schedulers.stream(), Arrays.stream(Lane.configuration(PROPERTY, "").split(",")))
                .map(String::trim)
                .filter(name -> !name.isEmpty())
                .distinct()
                .forEach(name -> {
                    if (!registry.containsBeanDefinition(name)) {
                        // not a failure, since the property is shared by all the applications started by the tests
                        log.warn("there is no bean named '{}' in this application, check {}", name, PROPERTY);
                        return;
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
        this.beanFactory = beanFactory;
        beanFactory.registerScope(SCOPE, new LaneScope());
    }

    /**
     * The jobs declared by the application have to be executed even if the scenario doesn't use the scheduler itself.
     */
    public void startSchedulers() {
        if (Lane.isBound()) {
            schedulers.forEach(name -> beanFactory.getBean(ScopedProxyUtils.getTargetBeanName(name)));
        }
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
                    // Spring only starts the singletons
                    if (Lane.isBound() && bean instanceof SmartLifecycle lifecycle && lifecycle.isAutoStartup()) {
                        lifecycle.start();
                    }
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
