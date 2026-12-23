package com.decathlon.tzatziki.app;

import com.decathlon.tzatziki.utils.HttpUtils;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.web.server.context.WebServerApplicationContext;
import org.springframework.cache.Cache;
import org.springframework.cache.CacheManager;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestTemplate;
import org.springframework.web.reactive.function.client.WebClient;
import reactor.core.publisher.Mono;

import java.time.Duration;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * The parts of the application only needed by SpringParallelTest
 */
@Configuration
@EnableScheduling
@ConditionalOnProperty("tzatziki.parallel.lanes")
public class ParallelConfiguration {

    @Bean
    public RestClient restClient() {
        return RestClient.create(HttpUtils.url());
    }

    // not a default candidate, otherwise Spring Boot doesn't create the applicationTaskExecutor
    @Bean(defaultCandidate = false)
    public ExecutorService jdkExecutor() {
        return Executors.newFixedThreadPool(2);
    }

    @RestController
    @ConditionalOnProperty("tzatziki.parallel.lanes")
    public static class ParallelController {

        private static final String BACKEND = "http://backend/greeting";

        @Autowired
        private RestClient restClient;
        @Autowired
        private RestTemplate restTemplate;
        @Autowired
        @Qualifier("webClient")
        private WebClient webClient;
        @Autowired
        @Qualifier("jdkExecutor")
        private ExecutorService jdkExecutor;
        @Autowired
        private CacheManager cacheManager;

        @Autowired
        private WebServerApplicationContext applicationContext;

        @GetMapping("/parallel/server")
        public String server() {
            return applicationContext.getWebServer().getClass().getSimpleName();
        }

        @GetMapping("/parallel/rest-client")
        public String restClient() {
            return restClient.get().uri("/greeting").retrieve().body(String.class);
        }

        @GetMapping("/parallel/executor-service")
        public String executorService() throws Exception {
            return jdkExecutor.submit(() -> restTemplate.getForObject(BACKEND, String.class)).get();
        }

        @GetMapping("/parallel/reactor")
        public Mono<String> reactor() {
            return remoteGreeting()
                    .delayElement(Duration.ofMillis(10))
                    .flatMap(first -> remoteGreeting().filter(first::equals));
        }

        private Mono<String> remoteGreeting() {
            return webClient.get().uri(BACKEND).retrieve().bodyToMono(String.class);
        }

        @GetMapping("/parallel/scheduled")
        public String scheduled() {
            Cache cache = cacheManager.getCache("scheduled");
            String greeting = cache.get("greeting", String.class);
            if (greeting == null) {
                cache.put("requested", true);
            }
            return greeting;
        }

        // only calls the backend when the scenario asked for it, since most of them don't mock it
        @Scheduled(fixedDelay = 50)
        public void refresh() {
            Cache cache = cacheManager.getCache("scheduled");
            if (cache.evictIfPresent("requested")) {
                cache.put("greeting", restTemplate.getForObject(BACKEND, String.class));
            }
        }
    }
}
