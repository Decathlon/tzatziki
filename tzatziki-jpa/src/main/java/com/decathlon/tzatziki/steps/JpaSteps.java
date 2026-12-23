package com.decathlon.tzatziki.steps;

import com.decathlon.tzatziki.utils.*;
import io.cucumber.java.en.Given;
import io.cucumber.java.en.Then;

import java.lang.reflect.Type;
import java.util.List;
import java.util.Map;

import static com.decathlon.tzatziki.utils.Comparison.COMPARING_WITH;
import static com.decathlon.tzatziki.utils.Guard.GUARD;
import static com.decathlon.tzatziki.utils.InsertionMode.INSERTION_MODE;
import static com.decathlon.tzatziki.utils.Patterns.*;
import static org.assertj.core.api.Assertions.assertThat;

/**
 * Pure JPA Cucumber step definitions for entity-typed CRUD operations.
 * <p>
 * Table-level steps (by table name) are in {@link DatabaseSteps}, which uses the registered
 * {@link JpaBackend} as its {@link DbBackend}.
 * <p>
 * No Spring dependency. Requires Hibernate ORM 6 as JPA provider.
 */
@SuppressWarnings("java:S100")
public class JpaSteps {

    private static final LaneLocal<JpaBackend> BACKEND = new LaneLocal<>(() -> null);

    static {
        DynamicTransformers.register(Type.class, TypeParser::parse);
        if (Mapper.isJackson3()) {
            Jackson3Mapper.with(objectMapper -> objectMapper.rebuild().addModule(Jackson3PersistenceUtil.getMapperModule()).build());
        } else {
            JacksonMapper.with(objectMapper -> objectMapper.registerModule(PersistenceUtil.getMapperModule()));
        }
    }

    private final ObjectSteps objects;
    private final DatabaseSteps databaseSteps;

    public JpaSteps(ObjectSteps objects, DatabaseSteps databaseSteps) {
        this.objects = objects;
        this.databaseSteps = databaseSteps;
    }

    /**
     * Register the JpaBackend, also used by DatabaseSteps for the table-level steps.
     * Called by upper layers (e.g., SpringJPASteps @Before hook) or directly in standalone JPA tests.
     */
    public static void registerBackend(JpaBackend jpaBackend) {
        BACKEND.set(jpaBackend);
        DatabaseSteps.registerBackend(jpaBackend, jpaBackend.getAllDataSources());
    }

    public static JpaBackend getBackend() {
        return BACKEND.get();
    }

    private static JpaBackend requireBackend() {
        JpaBackend backend = getBackend();
        if (backend == null) {
            throw new IllegalStateException("No JpaBackend registered. Call JpaSteps.registerBackend(...) first.");
        }
        return backend;
    }

    // ---- Entity-typed step definitions (require JPA class resolution) ----

    @Given(THAT + GUARD + "the " + TYPE + " entities will contain" + INSERTION_MODE + ":$")
    public void the_entities_will_contain(Guard guard, Type type, InsertionMode insertionMode, Object content) {
        guard.in(objects, () -> insertEntitiesByType(type, insertionMode, objects.resolve(content)));
    }

    @Then(THAT + GUARD + "the " + TYPE + " entities (?:still )?contain" + COMPARING_WITH + ":$")
    public void the_entities_contain(Guard guard, Type type, Comparison comparison, Object content) {
        guard.in(objects, () -> {
            Class<?> entityClass = (Class<?>) type;
            List<Map> expectedEntities = Mapper.readAsAListOf(objects.resolve(content), Map.class);
            List<?> actualEntities = requireBackend().findAll(entityClass, expectedEntities);
            comparison.compare(actualEntities, expectedEntities);
        });
    }

    @Then(THAT + GUARD + "the " + TYPE + " entities (?:still )?contain nothing$")
    public void the_entities_contain_nothing(Guard guard, Type type) {
        guard.in(objects, () -> assertThat(requireBackend().count((Class<?>) type)).isZero());
    }

    @Then(THAT + GUARD + VARIABLE + " is the " + TYPE + " entities$")
    public void add_entities_to_variable(Guard guard, String name, Type type) {
        guard.in(objects, () -> objects.add(name, requireBackend().findAll((Class<?>) type)));
    }

    // ---- internal methods ----

    @SuppressWarnings("unchecked")
    private <E> void insertEntitiesByType(Type type, InsertionMode insertionMode, String entities) {
        if (!(type instanceof Class<?>)) return;
        Class<E> entityClass = (Class<E>) type;
        doInsert(entityClass, insertionMode, entities);
    }

    private <E> void doInsert(Class<E> entityClass, InsertionMode insertionMode, String entities) {
        JpaBackend activeBackend = requireBackend();
        List<E> parsedEntities = Mapper.readAsAListOf(entities, entityClass);
        databaseSteps.withTriggersDisabledIfNeeded(() -> {
            if (insertionMode == InsertionMode.ONLY) {
                activeBackend.truncate(entityClass);
            }
            activeBackend.saveAll(entityClass, parsedEntities);
        });
    }
}
