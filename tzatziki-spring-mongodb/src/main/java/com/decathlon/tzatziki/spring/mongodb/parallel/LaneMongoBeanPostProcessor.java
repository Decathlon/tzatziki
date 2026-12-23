package com.decathlon.tzatziki.spring.mongodb.parallel;

import com.decathlon.tzatziki.utils.Lane;
import com.mongodb.client.MongoDatabase;
import org.aopalliance.intercept.MethodInterceptor;
import org.bson.Document;
import org.springframework.aop.framework.ProxyFactory;
import org.springframework.beans.factory.config.BeanPostProcessor;
import org.springframework.context.ApplicationListener;
import org.springframework.context.event.ContextClosedEvent;
import org.springframework.data.mongodb.MongoDatabaseFactory;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.test.util.ReflectionTestUtils;

import java.util.ArrayList;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Routes the Mongo factories and templates to the database of the current lane.
 */
public class LaneMongoBeanPostProcessor implements BeanPostProcessor, ApplicationListener<ContextClosedEvent> {

    // the factory is the key of the transactions, so the same one has to be shared by the templates and the transaction manager
    private final Map<MongoDatabaseFactory, MongoDatabaseFactory> factories = Collections.synchronizedMap(new IdentityHashMap<>());
    private final Map<String, MongoDatabase> laneDatabases = new ConcurrentHashMap<>();

    @Override
    public Object postProcessAfterInitialization(Object bean, String beanName) {
        if (bean instanceof MongoDatabaseFactory factory) {
            return laneFactory(factory);
        } else if (bean instanceof MongoTemplate template) {
            // the template creates its own factory when the application gives it a MongoClient
            ReflectionTestUtils.setField(template, MongoTemplate.class, "mongoDbFactory", laneFactory(template.getMongoDatabaseFactory()), null);
        }
        return bean;
    }

    private MongoDatabaseFactory laneFactory(MongoDatabaseFactory factory) {
        if (factories.containsValue(factory)) {
            return factory;
        }
        return factories.computeIfAbsent(factory, original -> {
            ProxyFactory proxy = new ProxyFactory(original);
            proxy.setProxyTargetClass(true);
            return routed(proxy, original, original);
        });
    }

    /**
     * @param factory  the proxied factory, which might be bound to a session
     * @param original the factory it comes from, never bound to a session
     */
    private MongoDatabaseFactory routed(ProxyFactory proxy, MongoDatabaseFactory factory, MongoDatabaseFactory original) {
        proxy.addAdvice((MethodInterceptor) invocation -> {
            Object result = invocation.proceed();
            if (result instanceof MongoDatabase database) {
                return Lane.isBound() ? databaseOfLane(database.getName(), factory, original) : databaseWithoutLane(database);
            } else if (result instanceof MongoDatabaseFactory sessionFactory) {
                return routed(new ProxyFactory(sessionFactory), sessionFactory, original);
            }
            return result;
        });
        return (MongoDatabaseFactory) proxy.getProxy(getClass().getClassLoader());
    }

    private MongoDatabase databaseOfLane(String name, MongoDatabaseFactory factory, MongoDatabaseFactory original) {
        String laneName = "%s_lane%d".formatted(name, Lane.current());
        laneDatabases.computeIfAbsent(laneName, key -> {
            MongoDatabase laneDatabase = original.getMongoDatabase(laneName);
            copy(original.getMongoDatabase(name), laneDatabase);
            return laneDatabase;
        });
        return factory.getMongoDatabase(laneName);
    }

    private MongoDatabase databaseWithoutLane(MongoDatabase database) {
        if (laneDatabases.isEmpty()) {
            // the application is starting
            return database;
        }
        throw new IllegalStateException("the mongo database was accessed from the thread '%s' which belongs to no scenario: it can't be routed to the right one. Propagate the lane with Lane.wrap(...) or run this scenario serially"
                .formatted(Thread.currentThread().getName()));
    }

    /**
     * Copies what the application has created while starting: the lanes begin with the same documents and indexes.
     */
    private static void copy(MongoDatabase source, MongoDatabase target) {
        target.drop();
        for (Document collection : source.listCollections()) {
            String name = collection.getString("name");
            if (name.startsWith("system.") || !"collection".equals(collection.get("type", "collection"))) {
                continue;
            }
            Document create = new Document("create", name);
            create.putAll(collection.get("options", new Document()));
            target.runCommand(create);
            List<Document> documents = source.getCollection(name).find().into(new ArrayList<>());
            if (!documents.isEmpty()) {
                target.getCollection(name).insertMany(documents);
            }
            List<Document> indexes = source.getCollection(name).listIndexes().into(new ArrayList<>());
            indexes.removeIf(index -> "_id_".equals(index.getString("name")));
            // the servers before 4.4 also return the namespace, that can't be used for another database
            indexes.forEach(index -> index.remove("ns"));
            if (!indexes.isEmpty()) {
                target.runCommand(new Document("createIndexes", name).append("indexes", indexes));
            }
        }
    }

    // the clients are still open, unlike when the beans are destroyed
    @Override
    public void onApplicationEvent(ContextClosedEvent event) {
        laneDatabases.values().forEach(MongoDatabase::drop);
    }
}
