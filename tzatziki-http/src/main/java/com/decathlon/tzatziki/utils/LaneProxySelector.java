package com.decathlon.tzatziki.utils;

import com.decathlon.tzatziki.steps.HttpSteps;

import java.io.IOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.Proxy;
import java.net.ProxySelector;
import java.net.SocketAddress;
import java.net.URI;
import java.util.List;
import java.util.Set;

/**
 * Sends to the mocks of the lane the requests made to the default mock server by the http clients that we cannot customize,
 * typically those that a library instantiates by itself. It is effective for the clients that honor the default
 * {@link ProxySelector} from the calling thread: HttpURLConnection, the HttpClient of the JDK, OkHttp...
 * tzatziki-spring takes care of Apache HttpClient and of Reactor Netty, which don't by default.
 */
public final class LaneProxySelector extends ProxySelector {

    private static final Set<String> LOCALHOST = Set.of("localhost", "127.0.0.1");

    private final ProxySelector delegate;

    private LaneProxySelector(ProxySelector delegate) {
        this.delegate = delegate;
    }

    public static void install() {
        ProxySelector current = ProxySelector.getDefault();
        if (!(current instanceof LaneProxySelector)) {
            ProxySelector.setDefault(new LaneProxySelector(current));
        }
    }

    /**
     * @return the address of the mock server of the lane if the uri targets the default one, null otherwise
     */
    public static InetSocketAddress mocksFor(URI uri) {
        if (Lane.isBound() && "http".equalsIgnoreCase(uri.getScheme())
                && uri.getPort() == HttpSteps.localPort && LOCALHOST.contains(uri.getHost())) {
            return new InetSocketAddress(InetAddress.getLoopbackAddress(), HttpSteps.wireMockServer().port());
        }
        return null;
    }

    @Override
    public List<Proxy> select(URI uri) {
        InetSocketAddress mocks = mocksFor(uri);
        if (mocks != null) {
            // the mock server of the lane accepts the absolute urls sent to a proxy, and matches them on their path
            return List.of(new Proxy(Proxy.Type.HTTP, mocks));
        }
        return delegate == null ? List.of(Proxy.NO_PROXY) : delegate.select(uri);
    }

    @Override
    public void connectFailed(URI uri, SocketAddress address, IOException failure) {
        if (delegate != null) {
            delegate.connectFailed(uri, address, failure);
        }
    }
}
