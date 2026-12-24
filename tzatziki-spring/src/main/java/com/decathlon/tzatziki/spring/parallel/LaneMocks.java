package com.decathlon.tzatziki.spring.parallel;

import lombok.AccessLevel;
import lombok.NoArgsConstructor;
import net.bytebuddy.agent.ByteBuddyAgent;
import net.bytebuddy.agent.builder.AgentBuilder;
import net.bytebuddy.asm.Advice;
import net.bytebuddy.matcher.ElementMatchers;
import org.mockito.internal.handler.MockHandlerFactory;
import org.mockito.internal.util.MockUtil;
import org.mockito.invocation.MockHandler;
import org.springframework.context.ApplicationListener;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.context.event.ContextRefreshedEvent;

/**
 * Isolates per lane the stubs and the invocations of the Mockito mocks, which are otherwise shared like the beans they replace.
 */
@NoArgsConstructor(access = AccessLevel.PRIVATE)
final class LaneMocks {

    private static boolean installed = false;

    static synchronized void install(ConfigurableApplicationContext context) {
        LaneMockHandler.starting = true;
        context.addApplicationListener((ApplicationListener<ContextRefreshedEvent>) event -> {
            if (event.getApplicationContext() == context) {
                LaneMockHandler.starting = false;
            }
        });
        if (installed) {
            return;
        }
        new AgentBuilder.Default()
                .disableClassFormatChanges()
                .with(AgentBuilder.RedefinitionStrategy.RETRANSFORMATION)
                .with(AgentBuilder.RedefinitionStrategy.Listener.ErrorEscalating.FAIL_FAST)
                .ignore(ElementMatchers.none())
                .type(ElementMatchers.is(MockHandlerFactory.class))
                .transform((builder, type, classLoader, module, domain) -> builder.visit(Advice.to(CreateAdvice.class)
                        .on(ElementMatchers.named("createMockHandler"))))
                .type(ElementMatchers.is(MockUtil.class))
                .transform((builder, type, classLoader, module, domain) -> builder.visit(Advice.to(ResetAdvice.class)
                        .on(ElementMatchers.named("resetMock"))))
                .installOn(ByteBuddyAgent.install());
        installed = true;
    }

    static class CreateAdvice {
        @Advice.OnMethodExit
        static void createMockHandler(@Advice.Return(readOnly = false) MockHandler<?> handler) {
            handler = LaneMockHandler.perLane(handler);
        }
    }

    static class ResetAdvice {
        @Advice.OnMethodEnter(skipOn = Advice.OnNonDefaultValue.class)
        static boolean resetMock(@Advice.Argument(0) Object mock) {
            return LaneMockHandler.reset(MockUtil.getMockHandler(mock));
        }
    }
}
