package com.decathlon.tzatziki.utils;

import lombok.AccessLevel;
import lombok.NoArgsConstructor;

import java.lang.reflect.Type;
import java.util.List;
import java.util.Map;
import java.util.ServiceLoader;
import java.util.Set;
import java.util.stream.Collectors;

@NoArgsConstructor(access = AccessLevel.PRIVATE)
public class Mapper {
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

    public static <E> E read(String content) {
        content = toYaml(content);
        return delegate.read(content);
    }

    public static <E> List<E> readAsAListOf(String content, Class<E> clazz) {
        content = toYaml(content);
        if (clazz == Type.class) clazz = (Class<E>) Class.class;
        return delegate.readAsAListOf(content, clazz);
    }

    public static <E> E read(String content, Class<E> clazz) {
        if (clazz == Type.class) clazz = (Class<E>) Class.class;
        if (clazz == String.class) return (E) content;
        return read(content, (Type) clazz);
    }

    public static <E> E read(String content, Type type) {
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

    private static String dotNotationToYamlObject(String content) {
        List<String> lines = content.lines().collect(Collectors.toList());

        for (int idx = 0; idx < lines.size(); idx++) {
            String line;
            String matchOnlyIfNonRegexFlag = "(?![ \"']*\\?e)";
            // a quoted scalar is not a key, and in YAML a key ends at the first colon followed by a space or the end of the line
            String captureDotNotation = "(?>([ \\-]*))" + matchOnlyIfNonRegexFlag + "(?![\"'])([^.:]+)\\.([^:]++(?::(?=\\S)[^:]*+)*+:" + matchOnlyIfNonRegexFlag + ".*)";
            while ((line = lines.get(idx)).matches(captureDotNotation)) {
                String rootObjectIndent = line.replaceAll(captureDotNotation, "$1").replace("-", " ");
                String subObjectIndent = "  " + rootObjectIndent;
                lines.set(idx, line.replaceAll(captureDotNotation, "$1$2:"));
                // We don't need Sonar to check this line as the input data is trusted (it's coming from the feature file itself)
                lines.add(idx + 1, line.replaceAll(captureDotNotation, subObjectIndent + "$3")); // NOSONAR
                for (int subIdx = idx + 2; subIdx < lines.size() && (lines.get(subIdx).startsWith(subObjectIndent) || lines.get(subIdx).startsWith(rootObjectIndent + "-")); subIdx++) {
                    lines.set(subIdx, "  " + lines.get(subIdx));
                }
            }
        }

        return lines.stream().collect(Collectors.joining("\n"));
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
