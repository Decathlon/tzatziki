package com.decathlon.tzatziki.steps;

import com.decathlon.tzatziki.config.OpenSearchConfiguration;
import com.decathlon.tzatziki.utils.Lane;
import io.cucumber.java.en.Given;
import io.cucumber.java.en.Then;

import java.io.IOException;

import static com.decathlon.tzatziki.utils.Patterns.THAT;
import static org.assertj.core.api.Assertions.assertThat;

public class ApplicationSteps {

    @Given(THAT + "the application creates the ([^ ]+) index$")
    public void the_application_creates_the_index(String index) throws IOException {
        OpenSearchConfiguration application = new OpenSearchConfiguration(System.getProperty("opensearch.host"));
        try {
            application.getOpenSearchClient().indices().create(request -> request.index(OpenSearchSteps.indexOf(index)));
        } finally {
            application.close();
        }
    }

    @Then(THAT + "the scenario doesn't hold the shared resources$")
    public void the_scenario_doesnt_hold_the_shared_resources() {
        assertThat(Lane.isBound()).isTrue();
        assertThat(Lane.ownsSharedResources()).isFalse();
    }
}
