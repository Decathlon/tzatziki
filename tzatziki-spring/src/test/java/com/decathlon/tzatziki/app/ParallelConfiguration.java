package com.decathlon.tzatziki.app;

import com.decathlon.tzatziki.steps.HttpSteps;
import com.decathlon.tzatziki.utils.HttpUtils;
import lombok.RequiredArgsConstructor;
import org.mockito.Mockito;
import org.quartz.JobBuilder;
import org.quartz.JobDetail;
import org.quartz.JobExecutionContext;
import org.quartz.Scheduler;
import org.quartz.SchedulerException;
import org.quartz.SimpleScheduleBuilder;
import org.quartz.Trigger;
import org.quartz.TriggerBuilder;
import org.springframework.aop.support.AopUtils;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.beans.factory.config.BeanPostProcessor;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.web.server.context.WebServerApplicationContext;
import org.springframework.cache.Cache;
import org.springframework.cache.CacheManager;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.data.redis.connection.RedisConnectionFactory;
import org.springframework.data.redis.connection.lettuce.LettuceConnectionFactory;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.http.client.HttpComponentsClientHttpRequestFactory;
import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.scheduling.quartz.QuartzJobBean;
import org.springframework.test.context.bean.override.mockito.MockReset;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestTemplate;
import org.springframework.web.reactive.function.client.WebClient;
import org.testcontainers.containers.GenericContainer;
import reactor.core.publisher.Mono;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.ForkJoinPool;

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

    @Bean(initMethod = "start")
    public GenericContainer<?> valkey() {
        return new GenericContainer<>("valkey/valkey:8.0.6").withExposedPorts(6379);
    }

    @Bean
    public LettuceConnectionFactory redisConnectionFactory(GenericContainer<?> valkey) {
        return new LettuceConnectionFactory(valkey.getHost(), valkey.getFirstMappedPort());
    }

    @Bean
    public StringRedisTemplate stringRedisTemplate(RedisConnectionFactory redisConnectionFactory) {
        return new StringRedisTemplate(redisConnectionFactory);
    }

    // like what a library would do: its connection factory is not a bean
    @Bean
    public UnmanagedRedis unmanagedRedis(GenericContainer<?> valkey) {
        LettuceConnectionFactory connectionFactory = new LettuceConnectionFactory(valkey.getHost(), valkey.getFirstMappedPort());
        connectionFactory.afterPropertiesSet();
        connectionFactory.start();
        return new UnmanagedRedis(new StringRedisTemplate(connectionFactory));
    }

    public record UnmanagedRedis(StringRedisTemplate template) {
    }

    @Bean
    public Visitor visitor() {
        return new Visitor();
    }

    @Bean
    public static BeanPostProcessor visitorPostProcessor() {
        return new BeanPostProcessor() {
            @Override
            public Object postProcessAfterInitialization(Object bean, String beanName) {
                if (bean instanceof Visitor && AopUtils.isAopProxy(bean)) {
                    throw new IllegalStateException("the fields of this proxy are empty");
                }
                return bean;
            }
        };
    }

    @Bean
    public JobDetail greetingJob() {
        return JobBuilder.newJob(GreetingJob.class).withIdentity("greeting").storeDurably().build();
    }

    @Bean
    public Trigger greetingTrigger(JobDetail greetingJob) {
        return TriggerBuilder.newTrigger().forJob(greetingJob)
                .withSchedule(SimpleScheduleBuilder.simpleSchedule().withIntervalInMilliseconds(50).repeatForever())
                .build();
    }

    @RequiredArgsConstructor
    public static class GreetingJob extends QuartzJobBean {

        private final ParallelController controller;

        @Override
        protected void executeInternal(JobExecutionContext context) {
            controller.refresh("quartz");
        }
    }

    // what @MockitoSpyBean does, without restarting the application for the other tests
    @Bean
    public Greeter spiedGreeter() {
        return Mockito.spy(new Greeter());
    }

    @Bean
    public Greeter mockedGreeter() {
        return Mockito.mock(Greeter.class);
    }

    // reset by Spring between two scenarios, like the ones declared with @MockitoBean
    @Bean
    public Greeter resetGreeter() {
        return Mockito.mock(Greeter.class, MockReset.before());
    }

    @Bean
    public Greeter stubbedGreeter() {
        Greeter greeter = Mockito.mock(Greeter.class);
        Mockito.when(greeter.greet("Vader")).thenReturn("stubbed at startup");
        return greeter;
    }

    public static class Greeter {
        public String greet(String name) {
            return "Hello " + name;
        }
    }

    public static class Visitor {
        private String name;

        public String getName() {
            return name;
        }

        public void setName(String name) {
            this.name = name;
        }
    }

    @RestController
    @ConditionalOnProperty("tzatziki.parallel.lanes")
    public static class ParallelController {

        private static final String BACKEND = "http://backend/greeting";
        private static final HttpClient JDK_CLIENT = HttpClient.newHttpClient();
        private static final HttpComponentsClientHttpRequestFactory APACHE_CLIENT = new HttpComponentsClientHttpRequestFactory();
        private static final Map<String, ExecutorService> PRIVATE_POOLS = Map.of(
                "fixed", Executors.newFixedThreadPool(2),
                "fork-join", new ForkJoinPool(2));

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
        private StringRedisTemplate redisTemplate;
        @Autowired
        private UnmanagedRedis unmanagedRedis;
        @Autowired
        private Visitor visitor;
        @Autowired
        private Map<String, Greeter> greeters;
        @Autowired
        private Scheduler scheduler;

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

        // like what a library would do, i.e. Spring Security to fetch the keys of the JWTs
        @GetMapping("/parallel/unmanaged/{client}")
        public String unmanagedClient(@PathVariable String client) throws Exception {
            String url = "http://localhost:" + HttpSteps.localPort + "/greeting";
            return switch (client) {
                case "jdk" -> JDK_CLIENT.send(HttpRequest.newBuilder(URI.create(url)).build(), HttpResponse.BodyHandlers.ofString()).body();
                case "apache" -> new RestTemplate(APACHE_CLIENT).getForObject(url, String.class);
                case "reactor" -> WebClient.create(url).get().retrieve().bodyToMono(String.class).toFuture().get();
                default -> new RestTemplate().getForObject(url, String.class);
            };
        }

        @GetMapping("/parallel/executor-service")
        public String executorService() throws Exception {
            return jdkExecutor.submit(() -> restTemplate.getForObject(BACKEND, String.class)).get();
        }

        @GetMapping("/parallel/private-pool/{pool}")
        public String privatePool(@PathVariable String pool) {
            return CompletableFuture.supplyAsync(() -> restTemplate.getForObject(BACKEND, String.class), PRIVATE_POOLS.get(pool)).join();
        }

        @PutMapping("/parallel/state/{store}")
        public void write(@PathVariable String store, @RequestBody String name) {
            if ("redis".equals(store)) {
                redisTemplate.opsForValue().set("name", name);
            } else if ("unmanaged-redis".equals(store)) {
                unmanagedRedis.template().opsForValue().set("unmanaged-name", name);
            } else {
                visitor.setName(name);
            }
        }

        @GetMapping("/parallel/state/{store}")
        public String read(@PathVariable String store) {
            return switch (store) {
                case "redis" -> redisTemplate.opsForValue().get("name");
                case "unmanaged-redis" -> unmanagedRedis.template().opsForValue().get("unmanaged-name");
                default -> visitor.getName();
            };
        }

        @GetMapping("/parallel/greeter/{greeter}/{name}")
        public String greet(@PathVariable String greeter, @PathVariable String name) {
            return greeters.get(greeter).greet(name);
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

        @PutMapping("/parallel/quartz/start")
        public void startQuartz() throws SchedulerException {
            scheduler.start();
        }

        @PutMapping("/parallel/quartz/pause")
        public void pauseQuartz() throws SchedulerException {
            scheduler.standby();
        }

        @GetMapping("/parallel/periodically/{cacheName}")
        public String periodically(@PathVariable String cacheName) {
            Cache cache = cacheManager.getCache(cacheName);
            String greeting = cache.get("greeting", String.class);
            if (greeting == null) {
                cache.put("requested", true);
            }
            return greeting;
        }

        // only calls the backend when the scenario asked for it, since most of them don't mock it
        @Scheduled(fixedDelay = 50)
        public void refresh() {
            refresh("scheduled");
        }

        void refresh(String cacheName) {
            Cache cache = cacheManager.getCache(cacheName);
            if (cache.evictIfPresent("requested")) {
                cache.put("greeting", restTemplate.getForObject(BACKEND, String.class));
            }
        }
    }
}
