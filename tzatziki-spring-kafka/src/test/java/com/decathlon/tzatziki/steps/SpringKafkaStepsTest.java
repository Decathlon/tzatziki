package com.decathlon.tzatziki.steps;

import org.apache.kafka.clients.admin.ConsumerGroupDescription;
import org.apache.kafka.common.errors.GroupAuthorizationException;
import org.apache.kafka.common.errors.GroupIdNotFoundException;
import org.apache.kafka.common.internals.KafkaFutureImpl;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class SpringKafkaStepsTest {

    @Test
    void a_group_removed_since_it_was_listed_is_ignored() {
        KafkaFutureImpl<ConsumerGroupDescription> group = new KafkaFutureImpl<>();
        group.completeExceptionally(new GroupIdNotFoundException("removed"));

        assertThat(SpringKafkaSteps.isAssigned(group, "users")).isFalse();
    }

    @Test
    void the_other_errors_are_reported() {
        KafkaFutureImpl<ConsumerGroupDescription> group = new KafkaFutureImpl<>();
        group.completeExceptionally(GroupAuthorizationException.forGroupId("secret"));

        assertThatThrownBy(() -> SpringKafkaSteps.isAssigned(group, "users")).hasRootCauseInstanceOf(GroupAuthorizationException.class);
    }
}
