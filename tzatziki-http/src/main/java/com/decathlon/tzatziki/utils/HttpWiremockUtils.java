package com.decathlon.tzatziki.utils;

import com.decathlon.tzatziki.steps.HttpSteps;
import com.github.tomakehurst.wiremock.http.HttpHeader;
import com.github.tomakehurst.wiremock.http.MultiValue;
import com.google.common.base.Splitter;
import org.apache.commons.lang3.StringUtils;
import org.apache.commons.lang3.tuple.Pair;
import org.jetbrains.annotations.NotNull;
import org.junit.jupiter.api.Assertions;

import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static java.util.stream.Collectors.toMap;

@SuppressWarnings({
        "java:S5960",// Address Sonar warning: False positive assertion check on non-production code.
        "java:S1118" // Utility class should not have constructor
})
public class HttpWiremockUtils {

    private static final String PROTOCOL = "(?:([^:]+)://)?";
    private static final String HOST = "([^/]+)?";
    private static final Pattern URI = Pattern.compile("^" + PROTOCOL + HOST + "((/[^?]*)?(?:\\?(.+))?)?$"); // NOSONAR

    public static String mocked(String path) {
        Matcher uri = match(path);
        if (uri.group(2) != null) {
            HttpSteps.mockedPaths().add(uri.group(1) + "://" + uri.group(2));
            return remapAsMocked(uri);
        }
        return path;
    }

    public static Matcher match(String path) {
        Matcher uri = URI.matcher(path);
        if (!uri.matches()) {
            Assertions.fail("invalid uri: " + path);
        }
        return uri;
    }

    @NotNull
    private static String remapAsMocked(Matcher uri) {
        return "/_mocked/" + uri.group(1) + "/" + uri.group(2) + uri.group(3);
    }

    public static String target(String path) {
        Matcher uri = match(path);
        if (uri.group(2) == null) {
            return path;
        }
        String host = uri.group(1) + "://" + uri.group(2);
        if (HttpSteps.mockedPaths().contains(host)) {
            return url() + remapAsMocked(uri);
        }
        if (Lane.isParallel()) {
            if (Lane.isBound() && host.equals("http://localhost:" + HttpSteps.localPort)) {
                // configured once for all the lanes, typically with HttpUtils.url() when the application started
                return url() + uri.group(3);
            }
            if (!Lane.isBound() && HttpSteps.isMockedInAnyLane(host)) {
                throw new IllegalStateException("%s is mocked but was called from the thread '%s' which belongs to no scenario: the call can't be routed to the right mocks. Propagate the lane with Lane.wrap(...) or tag the scenario as @isolated and run it serially"
                        .formatted(host, Thread.currentThread().getName()));
            }
        }
        return path;
    }

    public static String url() {
        return "http://localhost:" + HttpUtils.localPort();
    }

    public static Map<String, String> asMap(Collection<HttpHeader> headers) {
        return headers.stream().collect(toMap(
                MultiValue::getKey,
                header -> header.getValues().get(0)));
    }


    static List<Pair<String, String>> parseQueryParams(String queryParams) {
        if (StringUtils.isNotBlank(queryParams)) {
            return Splitter.on('&').splitToList(queryParams).stream()
                    .map(param -> {
                        List<String> splitted = Splitter.on('=').splitToList(param);
                        return Pair.of(splitted.get(0), splitted.get(1));
                    })
                    .toList();
        }
        return new ArrayList<>();
    }
}
