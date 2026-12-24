package com.decathlon.tzatziki.spring.parallel;

import com.decathlon.tzatziki.utils.Lane;
import com.decathlon.tzatziki.utils.LaneLocal;
import lombok.AccessLevel;
import lombok.NoArgsConstructor;
import net.bytebuddy.agent.ByteBuddyAgent;
import net.bytebuddy.agent.builder.AgentBuilder;
import net.bytebuddy.asm.Advice;
import net.bytebuddy.implementation.bytecode.assign.Assigner;
import net.bytebuddy.matcher.ElementMatchers;
import org.springframework.data.redis.connection.lettuce.LettuceConnectionFactory;

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Routes the connections of the {@link LettuceConnectionFactory} that are not beans to the database of the lane, since the
 * applications and their libraries often create their own. The beans are routed by {@link LaneRedis}.
 */
@NoArgsConstructor(access = AccessLevel.PRIVATE)
public final class LaneRedisConnections {

    private static final Map<LettuceConnectionFactory, LaneLocal<LettuceConnectionFactory>> FACTORIES = new ConcurrentHashMap<>();
    private static boolean installed = false;

    static synchronized void install() {
        if (installed) {
            return;
        }
        new AgentBuilder.Default()
                .disableClassFormatChanges()
                .with(AgentBuilder.RedefinitionStrategy.RETRANSFORMATION)
                .with(AgentBuilder.RedefinitionStrategy.Listener.ErrorEscalating.FAIL_FAST)
                .type(ElementMatchers.named("org.springframework.data.redis.connection.lettuce.LettuceConnectionFactory"))
                .transform((builder, type, classLoader, module, domain) -> builder
                        .visit(Advice.to(ConnectionAdvice.class).on(ElementMatchers.named("getConnection").and(ElementMatchers.takesNoArguments())))
                        .visit(Advice.to(ReactiveConnectionAdvice.class).on(ElementMatchers.named("getReactiveConnection").and(ElementMatchers.takesNoArguments())))
                        .visit(Advice.to(DestroyAdvice.class).on(ElementMatchers.named("destroy").and(ElementMatchers.takesNoArguments()))))
                .installOn(ByteBuddyAgent.install());
        installed = true;
    }

    /**
     * the factory to use instead of this one, or null to keep it. Public, since it is called from the instrumented class.
     */
    public static LettuceConnectionFactory ofTheLane(LettuceConnectionFactory factory) {
        if (!Lane.isBound() || factory instanceof LaneRedis.LaneConnectionFactory || !LaneRedis.isRoutable(factory)) {
            return null;
        }
        return FACTORIES.computeIfAbsent(factory, original -> new LaneLocal<>(() -> LaneRedis.inDatabaseOfTheLane(original))).get();
    }

    public static void destroy(LettuceConnectionFactory factory) {
        LaneLocal<LettuceConnectionFactory> perLane = FACTORIES.remove(factory);
        if (perLane != null) {
            perLane.all().forEach(LettuceConnectionFactory::destroy);
        }
    }

    static class ConnectionAdvice {
        @Advice.OnMethodEnter(skipOn = Advice.OnNonDefaultValue.class)
        static LettuceConnectionFactory enter(@Advice.This LettuceConnectionFactory factory) {
            return LaneRedisConnections.ofTheLane(factory);
        }

        @Advice.OnMethodExit
        static void exit(@Advice.Enter LettuceConnectionFactory ofTheLane,
                         @Advice.Return(readOnly = false, typing = Assigner.Typing.DYNAMIC) Object connection) {
            if (ofTheLane != null) {
                connection = ofTheLane.getConnection();
            }
        }
    }

    static class ReactiveConnectionAdvice {
        @Advice.OnMethodEnter(skipOn = Advice.OnNonDefaultValue.class)
        static LettuceConnectionFactory enter(@Advice.This LettuceConnectionFactory factory) {
            return LaneRedisConnections.ofTheLane(factory);
        }

        @Advice.OnMethodExit
        static void exit(@Advice.Enter LettuceConnectionFactory ofTheLane,
                         @Advice.Return(readOnly = false, typing = Assigner.Typing.DYNAMIC) Object connection) {
            if (ofTheLane != null) {
                connection = ofTheLane.getReactiveConnection();
            }
        }
    }

    static class DestroyAdvice {
        @Advice.OnMethodEnter
        static void destroy(@Advice.This LettuceConnectionFactory factory) {
            LaneRedisConnections.destroy(factory);
        }
    }
}
