package com.decathlon.tzatziki.steps;

import com.decathlon.tzatziki.config.OpenSearchConfiguration;
import io.cucumber.java.en.Given;

import java.io.IOException;

import static com.decathlon.tzatziki.utils.Patterns.THAT;

public class ApplicationSteps {

    @Given(THAT + "the application creates the ([^ ]+) index$")
    public void the_application_creates_the_index(String index) throws IOException {
        OpenSearchConfiguration application = new OpenSearchConfiguration(System.getProperty("opensearch.host"));
        try {
            application.getOpenSearchClient().indices().create(request -> request.index(index));
        } finally {
            application.close();
        }
    }
}
