package com.decathlon.tzatziki.utils;

import lombok.AccessLevel;
import lombok.NoArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.awaitility.core.ThrowingRunnable;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.function.Executable;

import java.time.Duration;
import java.time.Instant;
import java.util.*;
import java.util.concurrent.Callable;
import java.util.function.BiConsumer;
import java.util.function.Supplier;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

import static java.lang.Double.parseDouble;
import static java.nio.charset.StandardCharsets.UTF_8;
import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

@Slf4j
@NoArgsConstructor(access = AccessLevel.PRIVATE)
@SuppressWarnings("unchecked")
public class Asserts {
    public static Duration defaultTimeOut = Duration.ofSeconds(10);
    public static Duration defaultPollInterval = Duration.ofMillis(10);
    private static final LaneLocal<Duration> LANE_TIME_OUT = new LaneLocal<>(() -> null);
    private static final Pattern FLAG = Pattern.compile("\\?([\\S]+)(?:[\\s\\n]([\\S\\s]*))?");
    private static final Map<String, BiConsumer<String, String>> CONSUMER_BY_FLAG = Collections.synchronizedMap(new LinkedHashMap<>());

    @FunctionalInterface
    private interface ListItemComparator {
        void compare(Object actual, Object expected, boolean inOrder, Path path, Collection<String> errors);
    }

    // ↓ Equals ↓

    public static void equals(Object actual, Object expected) {
        equalsInAnyOrder(actual, expected);
    }

    public static void equalsInOrder(Object actual, Object expected) {
        equals(actual, expected, true);
    }

    public static void equalsInAnyOrder(Object actual, Object expected) {
        equals(actual, expected, false);
    }

    public static void equals(Object actual, Object expected, boolean inOrder) {
        List<String> errors = new ArrayList<>();
        equals(actual, expected, inOrder, Path.start(), errors);
        if (!errors.isEmpty()) {
            Assertions.fail(String.join("\n", errors));
        }
    }

    @SuppressWarnings("java:S3740") // Suppress Sonar raw types warnings for Map and List
    private static void equals(Object actual, Object expected, boolean inOrder, Path path, Collection<String> errors) {
        if (nullBooleanAndNumberCheckIsOkay(actual, expected, path, errors)) {
            if (actual instanceof String actualString && expected instanceof String expectedString) {
                try {
                    if (FLAG.matcher(expectedString).matches()) {
                        withTryCatch(() -> equals(actualString, expectedString), path, errors);
                    } else if (actualString.startsWith("{")) {
                        equals(Mapper.read(actualString, Map.class), Mapper.read(expectedString, Map.class), inOrder, path, errors);
                    } else if (actualString.startsWith("[")) {
                        equals(Mapper.read(actualString, List.class), Mapper.read(expectedString, List.class), inOrder, path, errors);
                    } else {
                        withTryCatch(() -> equals(actualString, expectedString), path, errors);
                    }
                } catch (Exception e) {
                    // our guess about the Lists and Maps were wrong, lets fallback to plain text
                    withTryCatch(() -> equals(actualString, expectedString), path, errors);
                }
            } else if (actual instanceof Map actualMap && expected instanceof Map expectedMap) {
                equals(actualMap, expectedMap, inOrder, path, errors);
            } else if (expected instanceof Map expectedMap) {
                equalsExpectedMap(actual, expectedMap, inOrder, path, errors);
            } else if (actual instanceof List actualList) {
                if (expected instanceof List expectedList) {
                    equals(actualList, expectedList, inOrder, path, errors);
                } else {
                    if (expected instanceof String expectedString && Mapper.isList(expectedString)) {
                        equals(actualList, Mapper.read(expectedString, List.class), inOrder, path, errors);
                    } else {
                        equals(actualList, List.of(expected), inOrder, path, errors);
                    }
                }
            } else {
                equals(Mapper.toJson(actual), Mapper.toJson(expected), inOrder, path, errors);
            }
        }
    }

    private static void equals(String actual, String expected) {
        Matcher matcher = FLAG.matcher(expected);
        if (matcher.matches()) {
            getConsumer(matcher.group(1)).accept(actual, matcher.group(2));
        } else {
            Matcher instantMatcher = Pattern.compile("^\\d{4}-\\d{2}-\\d{2}T\\d{2}:\\d{2}:\\d{2}(?:\\.\\d*)?(\\+\\d+:\\d+|Z)?$").matcher(expected);
            if (instantMatcher.matches()) {
                if (instantMatcher.group(1) == null) {
                    expected += "Z";
                    actual += "Z";
                }
                Assertions.assertEquals(Instant.parse(expected), Instant.parse(actual));
            } else {
                Assertions.assertEquals(expected, actual);
            }
        }
    }

    private static BiConsumer<String, String> getConsumer(String flag) {
        return CONSUMER_BY_FLAG.computeIfAbsent(flag, value -> switch (value) {
            case "e" -> (actual, expected) -> assertThat(actual).matches(expected);
            case "contains" -> (actual, expected) -> assertThat(actual).contains(expected);
            case "doesNotContain" -> (actual, expected) -> assertThat(actual).doesNotContain(expected);
            case "eq", "==" -> (actual, expected) -> assertThat(actual).isEqualTo(expected);
            case "w" -> (actual, expected) -> assertThat(actual).isEqualToIgnoringWhitespace(expected);
            case "gt", ">" -> (actual, expected) -> assertThat(parseDouble(actual)).isGreaterThan(parseDouble(expected));
            case "ge", ">=" -> (actual, expected) -> assertThat(parseDouble(actual)).isGreaterThanOrEqualTo(parseDouble(expected));
            case "lt", "<" -> (actual, expected) -> assertThat(parseDouble(actual)).isLessThan(parseDouble(expected));
            case "le", "<=" -> (actual, expected) -> assertThat(parseDouble(actual)).isLessThanOrEqualTo(parseDouble(expected));
            case "not", "ne", "!=" -> (actual, expected) -> assertThat(actual).isNotEqualTo(expected);
            case "in" -> (actual, expected) -> assertThat(Mapper.read(expected, List.class)).contains(actual);
            case "notIn" -> (actual, expected) -> assertThat(Mapper.read(expected, List.class)).doesNotContain(actual);
            case "isNull" -> (actual, expected) -> assertThat(actual).isNull();
            case "notNull" -> (actual, expected) -> assertThat(actual).isNotNull();
            case "base64" -> (actual, expected) -> assertThat(new String(Base64.getEncoder().encode(actual.getBytes(UTF_8)), UTF_8)).isEqualTo(expected);
            case "isUUID" -> (actual, expected) -> assertThat(actual).matches("\\b[0-9a-f]{8}\\b-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-\\b[0-9a-f]{12}\\b");
            case "before" -> (actual, expected) -> assertThat(Instant.parse(actual)).isBefore(Instant.parse(expected)); // assuming Instant
            case "after" -> (actual, expected) -> assertThat(Instant.parse(actual)).isAfter(Instant.parse(expected)); // assuming Instant
            case "is" -> (actual, expected) -> Mapper.read(actual, TypeParser.parse(expected));
            case "ignore" -> (actual, expected) -> {}; // ignore the value
            default -> (actual, expected) -> Assertions.fail("invalid flag: " + flag);
        });
    }

    private static void equals(Map<String, Object> actual, Map<String, Object> expected, boolean inOrder, Path path, Collection<String> errors) {
        withFailMessage(() -> assertThat(actual.size()).isEqualTo(expected.size()), () -> """
                %s
                doesn't have the same size than:
                %s
                """.formatted(Mapper.toYaml(actual), Mapper.toYaml(expected)));
        expected.forEach((key, expectedValue) -> equals(actual.get(key), expectedValue, inOrder, path.append("." + key), errors));
    }

    private static void equals(List<Object> actual, List<Object> expected, boolean inOrder, Path path, Collection<String> errors) {
        withFailMessage(() -> assertThat(actual.size()).isEqualTo(expected.size()), () -> """
                %s
                doesn't have the same size than:
                %s
                """.formatted(Mapper.toYaml(actual), Mapper.toYaml(expected)));

        compareLists(actual, expected, inOrder, path, errors,
                Asserts::equals,
                "is not equal to expected:");
    }

    private static void equalsExpectedMap(Object actual, Map expected, boolean inOrder, Path path, Collection<String> errors) {
        tryReadAsMap(actual)
                .ifPresentOrElse(
                        actualMap -> equals(actualMap, expected, inOrder, path, errors),
                        () -> addNotAMapError(actual, path, errors)
                );
    }

    // ↓ Contains ↓

    public static void containsOnly(Object actual, Object expected) {
        contains(actual, expected, true, false);
    }

    public static void containsOnlyInOrder(Object actual, Object expected) {
        contains(actual, expected, true, true);
    }

    public static void contains(Object actual, Object expected) {
        contains(actual, expected, false, false);
    }

    public static void containsInOrder(Object actual, Object expected) {
        contains(actual, expected, false, true);
    }

    public static void contains(Object actual, Object expected, boolean strictListSize, boolean inOrder) {
        List<String> errors = new ArrayList<>();
        contains(actual, expected, strictListSize, inOrder, Path.start(), errors);
        if (!errors.isEmpty()) {
            Assertions.fail(String.join("\n", errors));
        }
    }

    @SuppressWarnings("java:S3740") // Suppress Sonar raw types warnings for Map and List
    private static void contains(Object actual, Object expected, boolean strictListSize, boolean inOrder, Path path, Collection<String> errors) {
        if (nullBooleanAndNumberCheckIsOkay(actual, expected, path, errors)) {
            if (actual instanceof String actualString && expected instanceof String expectedString) {
                try {
                    if (actualString.startsWith("{")) {
                        contains(Mapper.read(actualString, Map.class), Mapper.read(expectedString, Map.class), strictListSize, inOrder, path, errors);
                    } else if (actualString.startsWith("[")) {
                        contains(Mapper.read(actualString, List.class), Mapper.readAsAListOf(expectedString, Object.class), strictListSize, inOrder, path, errors);
                    } else {
                        withTryCatch(() -> equals(actualString, expectedString), path, errors);
                    }
                } catch (Exception e) {
                    // our guess about the Lists and Maps were wrong, lets fallback to plain text
                    withTryCatch(() -> equals(actualString, expectedString), path, errors);
                }
            } else if (expected instanceof String) {
                contains(Mapper.toJson(actual), expected, strictListSize, inOrder, path, errors);
            } else if (actual instanceof Map actualMap && expected instanceof Map expectedMap) {
                Map actualMapWithExpectedFieldsOnly = ((Map<Object, Object>) expectedMap).entrySet().stream().collect(
                        HashMap::new,
                        (map, entryToAdd) -> map.put(entryToAdd.getKey(), actualMap.get(entryToAdd.getKey())),
                        Map::putAll
                );
                contains(actualMapWithExpectedFieldsOnly, expectedMap, strictListSize, inOrder, path, errors);
            } else if (expected instanceof Map expectedMap) {
                containsExpectedMap(actual, expectedMap, strictListSize, inOrder, path, errors);
            } else if (actual instanceof List actualList) {
                if (expected instanceof List expecteList) {
                    contains(actualList, expecteList, strictListSize, inOrder, path, errors);
                } else {
                    if (expected instanceof String expectedString && Mapper.isList(expectedString)) {
                        contains(actualList, Mapper.read(expectedString, List.class), strictListSize, inOrder, path, errors);
                    } else {
                        contains(actualList, List.of(expected), strictListSize, inOrder, path, errors);
                    }
                }
            } else {
                contains(Mapper.toJson(actual), Mapper.toJson(expected), strictListSize, inOrder, path, errors);
            }
        }
    }

    private static void contains(Map<String, Object> actual, Map<String, Object> expected, boolean strictListSize, boolean inOrder, Path path, Collection<String> errors) {
        expected.forEach((key, expectedValue) -> contains(actual.get(key), expectedValue, strictListSize, inOrder, path.append("." + key), errors));
    }

    private static void contains(List<Object> actual, List<Object> expected, boolean strictListSize, boolean inOrder, Path path, Collection<String> errors) {
        if (strictListSize) {
            withTryCatch(() -> assertThat(actual).hasSameSizeAs(expected), path, errors);
        } else {
            withTryCatch(() -> assertThat(actual).size().isGreaterThanOrEqualTo(expected.size()), path, errors);
        }

        compareLists(actual, expected, inOrder, path, errors,
                (actualItem, expectedItem, itemInOrder, itemPath, itemErrors) ->
                        contains(actualItem, expectedItem, strictListSize, itemInOrder, itemPath, itemErrors),
                "comparison error:");
    }

    private static void compareLists(List<Object> actual, List<Object> expected, boolean inOrder,
                                     Path path, Collection<String> errors, ListItemComparator comparator,
                                     String errorMessageSuffix) {
        List<String> listErrors = new ArrayList<>();
        Set<Integer> matchedIndices = new LinkedHashSet<>();
        int lastMatchedIndex = -1;

        for (int expectedIndex = 0; expectedIndex < expected.size(); expectedIndex++) {
            Object expectedItem = expected.get(expectedIndex);
            int startIndex = inOrder ? lastMatchedIndex + 1 : 0;
            MatchResult matchResult = findBestMatch(actual, expectedItem, expectedIndex, startIndex, matchedIndices,
                    inOrder, path, comparator);

            if (matchResult.found()) {
                matchedIndices.add(matchResult.actualIndex());
                lastMatchedIndex = matchResult.actualIndex();
            } else {
                listErrors.add(formatMatchError(matchResult.bestErrors()));
            }
        }

        if (!listErrors.isEmpty()) {
            errors.add(formatListError(actual, errorMessageSuffix, listErrors));
        }
    }

    private record MatchResult(boolean found, int actualIndex, Set<String> bestErrors) {
    }

    private static MatchResult findBestMatch(List<Object> actual, Object expectedItem, int expectedIndex,
                                             int startIndex, Set<Integer> matchedIndices, boolean inOrder, Path path,
                                             ListItemComparator comparator) {
        Set<String> bestErrors = null;

        for (int actualIndex = startIndex; actualIndex < actual.size(); actualIndex++) {
            if (matchedIndices.contains(actualIndex)) {
                continue;
            }

            Set<String> currentErrors = new LinkedHashSet<>();
            Path elementPath = path.append("[" + expectedIndex + "]!=[" + actualIndex + "]");
            comparator.compare(actual.get(actualIndex), expectedItem, inOrder, elementPath, currentErrors);

            if (currentErrors.isEmpty()) {
                return new MatchResult(true, actualIndex, Set.of());
            }

            if (bestErrors == null || currentErrors.size() < bestErrors.size()) {
                bestErrors = Set.copyOf(currentErrors);
            }
        }

        return new MatchResult(false, -1, bestErrors != null ? bestErrors : Set.of());
    }

    private static String formatMatchError(Set<String> errors) {
        if (errors.isEmpty()) {
            return "The actual list is not in the order expected";
        }
        return errors.stream()
                .map(e -> e.replace("\n", " "))
                .collect(Collectors.joining("\n\t"));
    }

    private static String formatListError(List<Object> actual, String errorMessageSuffix, List<String> listErrors) {
        return """
                %s
                %s
                \t%s
                """.formatted(Mapper.toYaml(actual), errorMessageSuffix, String.join("\n\t", listErrors));
    }

    private static void containsExpectedMap(Object actual, Map expected, boolean strictListSize, boolean inOrder, Path path, Collection<String> errors) {
        tryReadAsMap(actual)
                .ifPresentOrElse(
                        actualMap -> contains(actualMap, expected, strictListSize, inOrder, path, errors),
                        () -> addNotAMapError(actual, path, errors)
                );
    }

    // ↓ Utils ↓

    public static void awaitUntilAsserted(ThrowingRunnable runnable) {
        awaitUntilAsserted(runnable, timeOut());
    }

    public static void awaitUntilAsserted(ThrowingRunnable runnable, Duration timeOut) {
        await().pollDelay(Duration.ZERO).pollInterval(defaultPollInterval).atMost(timeOut).untilAsserted(Lane.wrapThrowing(runnable));
    }

    public static void awaitDuring(ThrowingRunnable runnable, Duration timeOut) {
        await().pollDelay(Duration.ZERO).pollInterval(defaultPollInterval).during(timeOut).atMost(timeOut.plusMillis(500)).untilAsserted(Lane.wrapThrowing(runnable));
    }

    public static void awaitUntil(Callable<Boolean> callable) {
        awaitUntil(callable, timeOut());
    }

    public static void awaitUntil(Callable<Boolean> callable, Duration timeOut) {
        await().pollDelay(Duration.ZERO).pollInterval(defaultPollInterval).atMost(timeOut).until(Lane.wrapCallable(callable));
    }

    /**
     * Runs with another default timeout, without affecting the scenarios running in the other lanes.
     */
    public static void withDefaultTimeOut(Duration timeOut, Runnable runnable) {
        if (Lane.isParallel()) {
            Duration previous = LANE_TIME_OUT.get();
            LANE_TIME_OUT.set(timeOut);
            try {
                runnable.run();
            } finally {
                LANE_TIME_OUT.set(previous);
            }
        } else {
            Duration previous = defaultTimeOut;
            defaultTimeOut = timeOut;
            try {
                runnable.run();
            } finally {
                defaultTimeOut = previous;
            }
        }
    }

    private static Duration timeOut() {
        Duration laneTimeOut = LANE_TIME_OUT.get();
        return laneTimeOut != null ? laneTimeOut : defaultTimeOut;
    }

    public static <T extends Throwable> void threwException(Executable runnable, Class<T> expectedException) {
        Assertions.assertThrows(expectedException, runnable);
    }

    private static boolean nullBooleanAndNumberCheckIsOkay(Object actual, Object expected, Path path, Collection<String> errors) {
        if (actual != null || expected != null) {
            if (actual == null) {
                if (!"?isNull".equals(expected) && !"?ignore".equals(expected)) {
                    errors.add(path.failedWith("actual was null, was expecting: %s".formatted(expected)));
                }
            } else if (expected == null) {
                errors.add(path.failedWith("expecting null, but was: %s".formatted(actual)));
            } else if (actual instanceof Number && expected instanceof Number) {
                withTryCatch(() -> equals(actual.toString(), expected.toString()), path, errors);
            } else if (actual instanceof Boolean && expected instanceof Boolean) {
                withTryCatch(() -> equals(actual.toString(), expected.toString()), path, errors);
            } else {
                return true;
            }
        }
        return false;
    }

    private static void withTryCatch(Runnable runnable, Path path, Collection<String> errors) {
        try {
            runnable.run();
        } catch (Throwable throwable) {
            errors.add(path.failedWith(throwable.getMessage()));
        }
    }

    public static void withFailMessage(Runnable runnable, Supplier<String> withError) {
        try {
            runnable.run();
        } catch (Throwable throwable) {
            throw new AssertionError(withError.get());
        }
    }

    private static Optional<Map<String, Object>> tryReadAsMap(Object actual) {
        if ("".equals(actual)) {
            return Optional.of(Collections.emptyMap());
        }
        try {
            String content = actual instanceof String s ? s : Mapper.toYaml(actual);
            return Optional.of(Mapper.read(content, Map.class));
        } catch (Exception e) {
            return Optional.empty();
        }
    }

    private static void addNotAMapError(Object actual, Path path, Collection<String> errors) {
        errors.add(path.failedWith("expected an object but was: %s".formatted(renderValue(actual))));
    }

    private static String renderValue(Object actual) {
        String rendered = Mapper.toYaml(actual).strip();
        return rendered.isEmpty() ? "\"\"" : rendered.replace("\n", "\\n");
    }

    /**
     * Can be used to provide additional flags to be interpreted along with the consumer to execute for the flag.
     * The consumer is a {@link BiConsumer} which takes ({@code actual}, {@code flagArgs[]})<br/><br/>
     * Usage:
     * <pre>
     * Asserts.addFlag("isEvenAndInBounds", (input, expected) -&gt; {
     *   String[] bounds = expected.split("\\|")
     *   int inputInt = Integer.parseInt(input);
     *   int min = Integer.parseInt(bounds[0].trim());
     *   int max = Integer.parseInt(bounds[1].trim());
     *   org.junit.jupiter.api.Assertions.assertTrue(() -&gt; inputInt &gt;= min &amp;&amp; inputInt &lt;= max &amp;&amp; inputInt % 2 == 0);
     * })
     *
     * Asserts.equals("2", "?isEvenAndInBounds 2 | 4");
     * </pre>
     *
     * @param flagName  the name to use in assertion to invoke the created flag. It should not contain the '?' ahead but should be used with it in assertions
     * @param assertion the consumer to invoke in case the flag is invoked.
     *                  The consumer takes ({@code actual}, {@code expected})
     */
    public static void addFlag(String flagName, BiConsumer<String, String> assertion) {
        CONSUMER_BY_FLAG.put(flagName, assertion);
    }

    private static class Path {

        protected final String path;

        private Path(String path) {
            this.path = path;
        }

        private Path append(String next) {
            return new Path(path + next);
        }

        private String failedWith(String message) {
            return path + "' -> " + message;
        }

        private static Path start() {
            return new Path("");
        }

        @Override
        public String toString() {
            return path;
        }
    }
}
