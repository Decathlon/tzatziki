package com.decathlon.tzatziki.spring.parallel;

import com.decathlon.tzatziki.utils.Lane;
import org.mockito.internal.handler.MockHandlerFactory;
import org.mockito.internal.stubbing.InvocationContainerImpl;
import org.mockito.internal.stubbing.StubbedInvocationMatcher;
import org.mockito.invocation.Invocation;
import org.mockito.invocation.InvocationContainer;
import org.mockito.invocation.MockHandler;
import org.mockito.mock.MockCreationSettings;

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Gives to each lane its own stubs and its own invocations of a mock shared by all of them. Each lane starts with the stubs
 * defined while the application was starting.
 */
public final class LaneMockHandler<T> implements MockHandler<T> {

    static volatile boolean starting = false;

    private final MockHandler<T> original;
    private final int owner;
    private final transient Map<Integer, MockHandler<T>> handlers = new ConcurrentHashMap<>();

    private LaneMockHandler(MockHandler<T> original) {
        this.original = original;
        this.owner = starting ? Lane.NONE : Lane.current();
    }

    public static <T> MockHandler<T> perLane(MockHandler<T> handler) {
        return new LaneMockHandler<>(handler);
    }

    /**
     * @return false if the handler isn't one of ours, in which case Mockito has to reset it
     */
    public static boolean reset(MockHandler<?> handler) {
        if (handler instanceof LaneMockHandler<?> laneHandler && !starting) {
            laneHandler.reset();
            return true;
        }
        return false;
    }

    private void reset() {
        handlers.put(Lane.current(), newHandler());
    }

    private MockHandler<T> current() {
        if (starting) {
            return original;
        }
        return handlers.computeIfAbsent(Lane.current(), lane -> lane == owner ? original : copyOfOriginal());
    }

    private MockHandler<T> copyOfOriginal() {
        MockHandler<T> copy = newHandler();
        if (original.getInvocationContainer() instanceof InvocationContainerImpl from
                && copy.getInvocationContainer() instanceof InvocationContainerImpl to) {
            from.getStubbingsAscending().forEach(stubbing -> {
                StubbedInvocationMatcher stub = (StubbedInvocationMatcher) stubbing;
                to.setInvocationForPotentialStubbing(stub);
                to.addAnswer(stub, stub.getStrictness());
            });
        }
        return copy;
    }

    private MockHandler<T> newHandler() {
        MockHandler<T> handler = MockHandlerFactory.createMockHandler(getMockSettings());
        return handler instanceof LaneMockHandler<T> laneHandler ? laneHandler.original : handler;
    }

    @Override
    public Object handle(Invocation invocation) throws Throwable {
        return current().handle(invocation);
    }

    @Override
    public MockCreationSettings<T> getMockSettings() {
        return original.getMockSettings();
    }

    @Override
    public InvocationContainer getInvocationContainer() {
        return current().getInvocationContainer();
    }
}
