package com.decathlon.tzatziki.utils;

import lombok.AccessLevel;
import lombok.NoArgsConstructor;

import java.lang.reflect.Type;
import java.util.List;
import java.util.Map;
import java.util.ServiceLoader;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

@NoArgsConstructor(access = AccessLevel.PRIVATE)
public class Mapper {
    private static final String NOT_A_REGEX_FLAG = "(?![ \"']*\\?e)";
    private static final Pattern DOT_NOTATION = Pattern.compile(
            "(?>([ \\-]*))" + NOT_A_REGEX_FLAG + "([^.:]+)\\.((?>[^:]+)(?<!\\d{4}-\\d{2}-\\d{2}T\\d{2}):" + NOT_A_REGEX_FLAG + ".*)");
    private static boolean convertDotPropertiesToObject = true;

    public static void shouldConvertDotPropertiesToObject(boolean shouldConvertDotPropertiesToObject) {
        convertDotPropertiesToObject = shouldConvertDotPropertiesToObject;
    }

    private static final MapperDelegate delegate = selectDelegate();

    public static String activeDelegateName() {
        return delegate.getClass().getSimpleName();
    }

    public static boolean isJackson3() {
        return "Jackson3Mapper".equals(activeDelegateName());
    }

    public static boolean isJackson2() {
        return "JacksonMapper".equals(activeDelegateName());
    }

    private static MapperDelegate selectDelegate() {
        List<ServiceLoader.Provider<MapperDelegate>> providers = ServiceLoader.load(MapperDelegate.class).stream()
                .toList();
        if (providers.isEmpty()) {
            throw new IllegalStateException("No " + MapperDelegate.class.getName() + " implementation found on the classpath");
        }
        if (providers.size() == 1) {
            return providers.get(0).get();
        }
        ServiceLoader.Provider<MapperDelegate> provider = providers.stream()
                .filter(p -> p.type().getName().endsWith(".Jackson3Mapper"))
                .findFirst()
                .orElseGet(() -> providers.stream()
                        .filter(p -> p.type().getName().endsWith(".JacksonMapper"))
                        .findFirst()
                        .orElseGet(() -> providers.get(0)));
        return provider.get();
    }

    @SuppressWarnings("unchecked")
    public static <E> E read(String content) {
        if (content != null && convertDotPropertiesToObject && (isList(content) || isJson(content))) {
            Object value = readUntyped(content);
            if (!hasDotNotation(value)) return (E) value;
        }
        content = toYaml(content);
        return delegate.read(content);
    }

    @SuppressWarnings("unchecked")
    public static <E> List<E> readAsAListOf(String content, Class<E> clazz) {
        if (clazz == Map.class && content != null && convertDotPropertiesToObject && isList(content)) {
            List<Object> values = delegate.read(content, List.class);
            if (values.stream().allMatch(Map.class::isInstance) && !hasDotNotation(values)) return (List<E>) values;
        }
        content = toYaml(content);
        if (clazz == Type.class) clazz = (Class<E>) Class.class;
        return delegate.readAsAListOf(content, clazz);
    }

    public static <E> E read(String content, Class<E> clazz) {
        if (clazz == Type.class) clazz = (Class<E>) Class.class;
        if (clazz == String.class) return (E) content;
        return read(content, (Type) clazz);
    }

    @SuppressWarnings("unchecked")
    public static <E> E read(String content, Type type) {
        if (type == Map.class && content != null && convertDotPropertiesToObject && !isList(content) && isJson(content)) {
            Object value = readUntyped(content);
            if (!hasDotNotation(value)) return (E) value;
        }
        content = toYaml(content);
        return delegate.read(content, type);
    }

    public static String toJson(Object object) {
        return delegate.toJson(object);
    }

    public static String toNonDefaultJson(Object object) {
        return delegate.toNonDefaultJson(object);
    }

    public static String toYaml(Object object) {
        if (object instanceof String content && convertDotPropertiesToObject) {
            if (isList(content)) content = toYaml(delegate.read(content, List.class));
            else if (isJson(content)) content = toYaml(delegate.read(content, Map.class));
            content = dotNotationToYamlObject(content);
            object = content;
        }
        return delegate.toYaml(object);
    }

    private static Object readUntyped(String content) {
        return isList(content) ? delegate.read(content, List.class) : delegate.read(content, Map.class);
    }

    /**
     * Tells if the value could be changed by {@link #dotNotationToYamlObject}, in which case it has to go through YAML.
     */
    private static boolean hasDotNotation(Object value) {
        if (value instanceof Map<?, ?> map) {
            return map.entrySet().stream()
                    .anyMatch(entry -> String.valueOf(entry.getKey()).contains(".") || hasDotNotation(entry.getValue()));
        }
        if (value instanceof List<?> list) {
            return list.stream().anyMatch(item -> item instanceof String string ? string.contains(".") : hasDotNotation(item));
        }
        return false;
    }

    private static String dotNotationToYamlObject(String content) {
        List<String> lines = content.lines().collect(Collectors.toList());

        for (int idx = 0; idx < lines.size(); idx++) {
            Matcher matcher;
            while ((matcher = DOT_NOTATION.matcher(lines.get(idx))).matches()) {
                String rootObjectIndent = matcher.group(1).replace("-", " ");
                String subObjectIndent = "  " + rootObjectIndent;
                lines.set(idx, matcher.group(1) + matcher.group(2) + ":");
                lines.add(idx + 1, subObjectIndent + matcher.group(3));
                for (int subIdx = idx + 2; subIdx < lines.size() && (lines.get(subIdx).startsWith(subObjectIndent) || lines.get(subIdx).startsWith(rootObjectIndent + "-")); subIdx++) {
                    lines.set(subIdx, "  " + lines.get(subIdx));
                }
            }
        }

        return String.join("\n", lines);
    }

    public static boolean isJson(String value) {
        return firstNonWhitespaceCharacterIs(value, '{', '[');
    }

    public static boolean isList(String content) {
        return firstNonWhitespaceCharacterIs(content, '[', '-');
    }

    public static boolean firstNonWhitespaceCharacterIs(String text, Character... c) {
        Set<Character> characters = Set.of(c);
        for (int i = 0; i < text.length(); i++) {
            char charAt = text.charAt(i);
            if (charAt != ' ' && charAt != '\n') {
                return characters.contains(charAt);
            }
        }
        return false;
    }

}
