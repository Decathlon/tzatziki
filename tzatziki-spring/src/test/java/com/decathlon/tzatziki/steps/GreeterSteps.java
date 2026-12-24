package com.decathlon.tzatziki.steps;

import com.decathlon.tzatziki.app.ParallelConfiguration.Greeter;
import io.cucumber.java.en.Given;
import io.cucumber.java.en.Then;
import io.cucumber.java.en.When;
import org.mockito.Mockito;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.ApplicationContext;

public class GreeterSteps {

    @Autowired
    private ApplicationContext applicationContext;

    @Given("the {word} greets {string} with {string}")
    public void greets(String greeter, String name, String greeting) {
        Mockito.doReturn(greeting).when(greeter(greeter)).greet(name);
    }

    @When("the {word} is reset")
    public void reset(String greeter) {
        Mockito.reset(greeter(greeter));
    }

    @Then("the {word} has greeted {string} once")
    public void hasGreetedOnce(String greeter, String name) {
        Mockito.verify(greeter(greeter)).greet(name);
    }

    @Then("the {word} has never greeted {string}")
    public void hasNeverGreeted(String greeter, String name) {
        Mockito.verify(greeter(greeter), Mockito.never()).greet(name);
    }

    private Greeter greeter(String name) {
        return applicationContext.getBean(name, Greeter.class);
    }
}
