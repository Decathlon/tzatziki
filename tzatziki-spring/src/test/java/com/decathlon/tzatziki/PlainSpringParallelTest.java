package com.decathlon.tzatziki;

import com.decathlon.tzatziki.app.ParallelConfiguration.Visitor;
import com.decathlon.tzatziki.utils.Lane;
import org.junit.jupiter.api.Test;
import org.springframework.aop.support.AopUtils;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.context.junit.jupiter.SpringJUnitConfig;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * A test that isn't a scenario, in a project where the lanes are enabled: its application isn't modified.
 */
@SpringJUnitConfig(Visitor.class)
class PlainSpringParallelTest {

    @Autowired
    private Visitor visitor;

    @Test
    void theBeansAreNotSplitPerLane() {
        assertThat(Lane.isParallel()).isTrue();
        assertThat(AopUtils.isAopProxy(visitor)).isFalse();
    }
}
