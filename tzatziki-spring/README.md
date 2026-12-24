Tzatziki Spring Library
======

## Description

This module provides the base dependencies to start testing your Spring App

## Get started with this module

You need to add this dependency to your project:

```xml
<dependency>
    <groupId>com.decathlon.tzatziki</groupId>
    <artifactId>tzatziki-spring</artifactId>
    <version>2.2.x</version>
    <scope>test</scope>
</dependency>
```

If you need to test microservices with REST endpoints or mock calls to external REST APIs, you'll need to add this dependency to your project. This is required if you want to follow the tutorial below.

```xml
<dependency>
    <groupId>com.decathlon.tzatziki</groupId>
    <artifactId>tzatziki-http</artifactId>
    <version>2.2.x</version>
    <scope>test</scope>
</dependency>
```

## SpringBoot bootstrap

This module will mostly bring all the depedencies you will need to test your Spring microservice using Cucumber.

For this example you will need an empty SpringBoot project, ideally extending a version 2.5.7+.

Add this `HelloApplication` class to your project:

```java
package com.yourcompany.app;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;

@SpringBootApplication
public class HelloApplication {

    public static void main(String[] args) {
        SpringApplication.run(HelloApplication.class, args);
    }
}
```

Then create a new file to initialize the SpringBootTest context for your application:

```java
package com.decathlon.tzatziki.steps;

import com.yourcompany.app.HelloApplication;
import io.cucumber.spring.CucumberContextConfiguration;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.ApplicationContextInitializer;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.test.context.ContextConfiguration;

import static org.springframework.boot.test.context.SpringBootTest.WebEnvironment.RANDOM_PORT;

@CucumberContextConfiguration
@SpringBootTest(webEnvironment = RANDOM_PORT, classes = HelloApplication.class)
@ContextConfiguration(initializers = HelloApplicationSteps.Initializer.class)
public class HelloApplicationSteps {

    static class Initializer implements ApplicationContextInitializer<ConfigurableApplicationContext> {

        public void initialize(ConfigurableApplicationContext configurableApplicationContext) {
            // here you can initialize the context with the properties needed by your application.
        }
    }
}
```

Add the following content in a file located in `src/test/resources/com/yourcompany/app/`:
```gherkin
Feature: a polite spring boot service 

  Scenario: our service can greet us
    When we call "/hello"
    Then we receive "Hello world!"
```

Right now, if you run this test by right-clicking on the `Feature` or `Scenario` line, it will fail.

But if you add this file to your project:
```java
package com.yourcompany.app.api;

import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
public class HelloController {

    @GetMapping("/hello")
    public ResponseEntity<String> hello() {
        return ResponseEntity.ok("Hello world!");
    }
}
```

and that you run your test again, it should now pass!

## A few words about URL remapping

Since we don't really want to have to specify the port of our local spring instance, the SpringSteps will actually use the `HttpSteps.setRelativeUrlRewriter` method
so that when you call `/hello`, it actually calls `http://localhost:<spring.port>/hello`. 

This module will also intercept all the calls made by your WebClient and RestTemplate and dynamically remap the URL for the mocked ones.

This means that if in your code you have:
```java
restTemplate.getForObject(new URI("http://www.google.com"), String.class);
//or
webClient.get().uri(new URI("http://www.google.com")).retrieve().toEntity(String.class);
```

but that you have defined this mock:
```gherkin
  # we define a mock that will be remapped as http://localhost:{{wiremock.port}}/http/www.google.com
  Given that calling "http://www.google.com" will return a status FORBIDDEN_403
```

Then the url that will actually be called during your test is `http://localhost:{{wiremock.port}}/http/www.google.com`.

This behaviour can be disabled dynamically by using:
```java
HttpInterceptor.disable();
```

If you wish to intercept requests for another client than the supported ones, 
you can have a look at the `com.decathlon.tzatziki.spring.HttpInterceptor` code and write your own interceptor.

## JacksonMapper's property naming strategy override

By default, JacksonMapper will use the Spring context's ObjectMapper naming strategy.
If you want to disable it and override it with another:

Disable the Spring property naming strategy copy behaviour and override with the wanted one in your runner (HelloApplicationSteps):
```java
static {
    SpringSteps.copyNamingStrategyFromSpringMapper = false;
    JacksonMapper.with(objectMapper -> objectMapper.setPropertyNamingStrategy(PropertyNamingStrategies.WANTED_STRATEGY));
}
```

## Spring task executor context clean

By default, the thread pool task executor queue is not cleaned between tests. 

If you want to enable the clean between tests:

```java
static {
    SpringSteps.clearThreadPoolExecutor = true;
}
```

## Running the scenarios in parallel (experimental)

Scenarios can run in parallel on the same Spring application. Each one runs in a *lane*, which has its own mocks, time,
logs, caches, database and Kafka broker, so two scenarios can mock the same url or use the same ids without seeing each other.

It is disabled by default. To enable it for the whole project, set the number of lanes in
`src/test/resources/junit-platform.properties`:

```properties
tzatziki.parallel.lanes=4
```

or with a system property of the test JVM, which wins over the file:

```xml
<plugin>
    <groupId>org.apache.maven.plugins</groupId>
    <artifactId>maven-surefire-plugin</artifactId>
    <configuration>
        <systemPropertyVariables>
            <tzatziki.parallel.lanes>4</tzatziki.parallel.lanes>
        </systemPropertyVariables>
    </configuration>
</plugin>
```

Set it to `1`, or remove it, to go back to a serial execution. Nothing else is needed with JUnit: the parallel execution of
Cucumber is configured for you, unless your project sets `cucumber.execution.parallel.enabled=false`: remove it, otherwise the
scenarios still run one by one. With TestNG, also use `@DataProvider(parallel = true)`.

It needs JUnit 6.1 and Cucumber 8.1 or later: check that your project, or its BOM, doesn't force older versions. More lanes
isn't always faster: they share the CPU with the containers of your tests, so start with 4 and measure.

Only the application of your scenarios, the one annotated with `@CucumberContextConfiguration`, is concerned: the other Spring
tests of the project run as before.

### What can't run in parallel

A scenario tagged `@isolated` runs alone. With JUnit, it waits for a moment when no other one is running, usually at the end,
instead of holding the others back. Use it for whatever is shared by the whole JVM: environment variables and system
properties, `HttpInterceptor.enabled`, pausing a Kafka listener, and the static fields of your own steps (or hold them in a
`LaneLocal`). Metrics are also shared: a scenario that checks the absolute value of a counter has to reset it as well.

If a class of steps uses a resource that can't be split per lane, annotate it with `@SharedResource`: the scenarios using
its steps run one after the other, while the others keep running in parallel. The MCP steps, and by default the OpenSearch
ones, work that way. A scenario reaching such a resource only through the application, without any of these steps, has to be
tagged `@isolated`.

### Beans with a state

A bean that keeps a state in its fields shares it between the lanes. List such beans to get one instance per lane:

```properties
tzatziki.parallel.beans=jobsManager,featuresConfiguration
```

- A name unknown to the application is ignored with a warning, since several applications can share the list. The name of a `@ConfigurationProperties` is `<prefix>-<fully qualified class name>`.
- The injected bean is then a proxy, whose fields are empty: use `AopTestUtils.getTargetObject(bean)` before
  `ReflectionTestUtils.setField(...)` or reading a public field.
- Each instance keeps its state from one scenario to the next: reset it in a `@Before`, as you would in a serial execution.
- Don't list a bean with `@Scheduled` methods. The `destroyMethod` of the instances is not called.

### What each lane gets

| | |
|---|---|
| HTTP mocks | its own |
| `@MockitoBean`, `@MockitoSpyBean` | its own stubs and invocations; the state of the object behind a spy is still shared |
| Quartz | its own scheduler, for the ones created by a `SchedulerFactoryBean` |
| Redis | its own database, with a standalone server and Lettuce, even for the connection factories that are not beans; Redis has 16 by default, which allows 15 lanes |
| PostgreSQL | [its own database](../tzatziki-spring-jpa/README.md#running-the-scenarios-in-parallel-experimental) |
| MongoDB | [its own database](../tzatziki-spring-mongodb/README.md#running-the-scenarios-in-parallel-experimental) |
| Kafka with Spring | [its own broker](../tzatziki-spring-kafka/README.md#running-the-scenarios-in-parallel-experimental) |
| Kafka without Spring | [its own broker if you provide them](../tzatziki-kafka/README.md#running-the-scenarios-in-parallel-experimental), otherwise one scenario at a time |
| OpenSearch | one scenario at a time, or [its own indexes](../tzatziki-opensearch/README.md#running-the-scenarios-in-parallel-experimental) |
| MCP | one scenario at a time |

### Threads

The lane follows the calls to the application (with the `X-Tzatziki-Lane` header), `@Async`, `CompletableFuture`, the tasks
submitted to a thread pool, the virtual threads and the Reactor threads. For any other thread, carry it
yourself:

```java
executor.submit(Lane.wrap(() -> doSomething()));
```

A thread without a lane that calls a mocked url or the database gets an error, rather than the data of another scenario. It
is accepted during an `@isolated` scenario, as there is no other one running.

### Scheduled methods

The `@Scheduled` methods are executed once for each running scenario, in all the lanes at the same time, so that a lane never
waits for the jobs of the others. Within a lane:

- they have as many threads as your scheduler (`spring.task.scheduling.pool.size`), and a method never overlaps with itself
- an exception goes to the `ErrorHandler` of your scheduler. By default it is logged, by a thread named `lane-<n>-scheduling-<n>`
- the delay of a `fixedDelay` starts when the executions are launched, not when they end

A bean whose `@Scheduled` methods keep a state in a field, static or not, therefore has to be thread-safe.

### Limits

- the `TaskDecorator` of a scheduler isn't applied to the threads that execute the `@Scheduled` methods in the lanes

- The calls to the mocks are supported from Spring clients, Apache HttpClient 4 and 5, OkHttp, the JDK client and
  `HttpURLConnection`, and need `byte-buddy-agent`, which comes with Mockito. Reactor Netty is only supported through Spring
- `new Thread(...)`, `parallelStream()`, `ScheduledThreadPoolExecutor.execute(...)`, the pools with a `PriorityBlockingQueue`
  and `com.sun.net.httpserver.HttpServer` don't carry the lane
- the `@Scheduled` methods and the listeners of a Spring context that your steps create themselves don't carry the lane:
  decorate their executors with `Lane::wrap`
- the default log level of the scenarios (`ERROR`) also applies to the appenders of your own steps: raise it with
  `LoggerSteps.setDefaultLevel(...)` if you read them
- before starting, a scenario waits up to 5 seconds for the asynchronous tasks (`@Async`, or submitted to an executor bean) left
  by the previous one of its lane. Beyond that, a warning is logged and they are no longer waited for
- `SpringSteps.clearThreadPoolExecutor` only applies to the `@isolated` scenarios
- `@DirtiesContext`, several Spring contexts and `spring.main.lazy-initialization=true` are not supported
- `CacheManager` can't be injected by its concrete type

## Steps local to this library

This library doesn't come with a lot of steps, but it will start your Spring automatically 
as well as clearing all the caches between tests, if you have any.

If you want to clear the caches within a test, you can call the following step:
```gherkin
When we clear all the caches
```

or just a given cache:
```gherkin
When we clear the users cache
```

To add values in the cache:
```gherkin
Given that the cache nameOfTheCache will contain:
  """
  key: value
  """
```

And to check if the cache contains or not certain values:
```gherkin
Then the cache nameOfTheCache contains:
  """
  key: value
  """

And it is not true that the cache nameOfTheCache contains:
  """
  key: value1
  """
```

## Retrieving a bean from Spring Context
Thanks to the usage of a method call and a special ObjectSteps' context variable, we can retrieve a bean of a specific type or by name. However it will be a clone of the bean with the same attributes but won't use the original bean.
Due to this, Spies for example won't work as expected (maybe a future update will allow to call the real instance instead ?)
A simple `getBean(Class)` call of `AbstractApplicationContext` (through `_application` context variable) specifying the class through qualified name or class name surrounded by brackets:
```gherkin
Given that helloController is a HelloController "{{{[_application.getBean({{{HelloController}}})]}}}" # or Given that helloController is a HelloController "{{{[_application.getBean(com.decathlon.tzatziki.app.api.HelloController)]}}}"
And that helloResponse is "{{{[helloController.hello()]}}}"
Then helloResponse.body is equal to "Hello world!"
```
Please note that you must specify the type (qualified or not if there is no conflict) of the bean in order to keep its type within the context during assignation
