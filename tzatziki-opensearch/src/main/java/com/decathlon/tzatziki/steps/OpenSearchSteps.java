package com.decathlon.tzatziki.steps;

import com.decathlon.tzatziki.config.OpenSearchConfiguration;
import com.decathlon.tzatziki.parallel.SharedResource;
import com.decathlon.tzatziki.utils.Comparison;
import com.decathlon.tzatziki.utils.Guard;
import com.decathlon.tzatziki.utils.Lane;
import com.decathlon.tzatziki.utils.Mapper;
import io.cucumber.java.After;
import io.cucumber.java.AfterAll;
import io.cucumber.java.en.Given;
import io.cucumber.java.en.Then;
import lombok.extern.slf4j.Slf4j;
import org.junit.jupiter.api.Assertions;
import org.opensearch.client.opensearch.OpenSearchClient;
import org.opensearch.client.opensearch._types.OpenSearchException;
import org.opensearch.client.opensearch._types.Refresh;
import org.opensearch.client.opensearch.core.BulkRequest;
import org.opensearch.client.opensearch.generic.Requests;

import java.io.IOException;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

import static com.decathlon.tzatziki.utils.Comparison.COMPARING_WITH;
import static com.decathlon.tzatziki.utils.Guard.GUARD;
import static com.decathlon.tzatziki.utils.Patterns.THAT;
import static org.opensearch.client.opensearch._types.HealthStatus.Yellow;

@Slf4j
@SharedResource(unless = OpenSearchSteps.INDEX_PER_LANE_PROPERTY)
@SuppressWarnings("java:S100") // Allow method names with underscores for BDD steps
public class OpenSearchSteps {

    public static final String INDEX_PER_LANE_PROPERTY = "tzatziki.parallel.opensearch.index-per-lane";
    private static final boolean INDEX_PER_LANE = Lane.isParallel()
            && Boolean.parseBoolean(Lane.configuration(INDEX_PER_LANE_PROPERTY, "false"));

    private final OpenSearchClient openSearchClient;
    private final ObjectSteps objects;

    private static final OpenSearchConfiguration openSearchConfiguration =
            new OpenSearchConfiguration(System.getProperty("opensearch.host"));

    public OpenSearchSteps(ObjectSteps objects) {
        this.objects = objects;
        this.openSearchClient = openSearchConfiguration.getOpenSearchClient();
    }

    /**
     * The application has to use this name as well when {@value #INDEX_PER_LANE_PROPERTY} is true.
     *
     * @return the name of the index for the current scenario
     */
    public static String indexOf(String index) {
        return INDEX_PER_LANE ? index + "-lane-" + Lane.current() : index;
    }

    @AfterAll
    public static void afterAll() {
        openSearchConfiguration.close();
    }

    @After
    public void after() throws IOException {
        if (!INDEX_PER_LANE && !Lane.ownsSharedResources()) {
            // these are the indexes of another scenario
            return;
        }
        List<String> indicesToDelete = openSearchClient.indices()
                .get(g -> g.index(indexOf("*")))
                .result()
                .keySet()
                .stream()
                .filter(indexName -> !indexName.startsWith("."))
                .toList();
        if (!indicesToDelete.isEmpty()) {
            openSearchClient.indices().delete(d -> d.index(indicesToDelete));
        }
    }

    @Given(THAT + GUARD + "the ([^ ]+) index will contain:$")
    public void the_index_will_contain(Guard guard, String index, Object content) {
        guard.in(objects, () -> {
            try {
                Map<Object, Map> docByIds = Mapper.readAsAListOf(objects.resolve(content), Map.class).stream()
                        .collect(Collectors.toMap(doc -> doc.get("_id"), doc -> {
                            doc.remove("_id");
                            return doc;
                        }));

                var bulk = new BulkRequest.Builder()
                        .refresh(Refresh.True);

                docByIds.forEach((id, doc) ->
                        bulk.operations(op -> op.index(i -> i
                                .index(indexOf(index))
                                .id(String.valueOf(id))
                                .document(doc))));

                openSearchClient.bulk(bulk.build());
            } catch (OpenSearchException | IOException e) {
                Assertions.fail(e.getMessage());
            }
        });
    }

    @Then(THAT + GUARD + "the ([^ ]+) index (?:still )?contains" + COMPARING_WITH + ":$")
    public void the_index_contains(Guard guard, String index, Comparison comparison, Object content) {
        guard.in(objects, () -> {
            try {
                List<Map<String, Object>> response = openSearchClient
                        .search(s -> s.index(indexOf(index)), Object.class)
                        .hits().hits().stream()
                        .map(hit -> {
                            @SuppressWarnings("unchecked")
                            Map<String, Object> doc = (Map<String, Object>) hit.source();
                            List<Map> expectedDocs = Mapper.readAsAListOf(objects.resolve(content), Map.class);
                            if (!expectedDocs.isEmpty() && expectedDocs.get(0).containsKey("_id")) {
                                doc.put("_id", hit.id());
                            }
                            return doc;
                        })
                        .toList();

                comparison.compare(response, Mapper.readAsAListOf(objects.resolve(content), Map.class));
            } catch (OpenSearchException | IOException e) {
                Assertions.fail(e.getMessage());
            }
        });
    }

    @Then(THAT + GUARD + "the ([^ ]+) index mapping is:$")
    public void the_index_mapping_is(Guard guard, String index, Object content) {
        guard.in(objects, () -> {
            try {
                String response = openSearchClient.indices()
                        .getMapping(i -> i.index(indexOf(index)))
                        .get(indexOf(index))
                        .mappings()
                        .toJsonString();

                Comparison.IS_EXACTLY.compare(Mapper.read(response), Mapper.read(objects.resolve(content)));
            } catch (OpenSearchException | IOException e) {
                Assertions.fail(e.getMessage());
            }
        });
    }

    @Given(THAT + GUARD + "the ([^ ]+) index is:$")
    public void the_index_is(Guard guard, String index, Object content) {
        guard.in(objects, () -> {
            try (var resp = openSearchClient.generic().execute(
                    Requests.builder()
                            .endpoint("/" + indexOf(index))
                            .method("PUT")
                            .json(objects.resolve(content))
                            .build())) {
                openSearchClient.cluster().health(h -> h.index(indexOf(index)).waitForStatus(Yellow));
            } catch (IOException | OpenSearchException e) {
                Assertions.fail(e.getMessage());
            }
        });
    }
}