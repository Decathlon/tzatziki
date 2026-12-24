package com.decathlon.tzatziki.utils;

import com.decathlon.tzatziki.User;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

public class JacksonMapperTest {

    @Test
    public void defaultsToJackson2WhenJackson3IsAbsent() {
        Assertions.assertTrue(Mapper.isJackson2());
    }

    @Test
    public void testDefaultMappingSpecifyType() {
        User user = Mapper.read("""
                id: 1
                name: DVador
                score: 100
                """, User.class);

        Assertions.assertEquals(User.builder().id(1).name("DVador").score(100).build(), user);
    }

    @Test
    public void testDefaultMappingAsMap() {
        Map<String, Object> userAsMap = Mapper.read("""
                id: 1
                name: DVador
                score: 100
                """);

        Assertions.assertEquals(1, userAsMap.get("id"));
        Assertions.assertEquals("DVador", userAsMap.get("name"));
        Assertions.assertEquals(100, userAsMap.get("score"));
    }

    @Test
    public void testListMapping() {
        List<User> users = Mapper.readAsAListOf("""
                -   id: 1
                    name: DVador
                    score: 100
                -   id: 2
                    name: Anakin
                    score: 200
                """, User.class);

        Assertions.assertEquals(2, users.size());
        Assertions.assertTrue(users.contains(User.builder().id(1).name("DVador").score(100).build()));
        Assertions.assertTrue(users.contains(User.builder().id(2).name("Anakin").score(200).build()));
    }

    @Test
    public void testInlineListMapping() {
        List<Integer> inlineIntegerList = Mapper.readAsAListOf("1, 2, 5", Integer.class);

        Assertions.assertEquals(3, inlineIntegerList.size());
        Assertions.assertTrue(inlineIntegerList.containsAll(List.of(
                1,
                2,
                5
        )));
    }

    @Test
    public void testAutoWrappingListMapping() {
        List<User> users = Mapper.readAsAListOf("""
                id: 1
                name: DVador
                score: 100
                """, User.class);

        Assertions.assertEquals(1, users.size());
        Assertions.assertTrue(users.contains(User.builder().id(1).name("DVador").score(100).build()));
    }

    @Test
    public void theDotNotationIsExpandedWhereverItIsInTheJson() {
        Assertions.assertEquals(Map.of("user", Map.of("name", "bob")), Mapper.read("{\"user.name\": \"bob\"}", Map.class));
        Assertions.assertEquals(Map.of("users", List.of(Map.of("user", Map.of("name", "bob")))),
                Mapper.read("{\"users\": [{\"user.name\": \"bob\"}]}", Map.class));
        Assertions.assertEquals(List.of(Map.of("user", Map.of("name", "bob"))), Mapper.readAsAListOf("- user.name: bob", Map.class));
        Assertions.assertEquals(Map.of("url", "http://a.b:80"), Mapper.read("{\"url\": \"http://a.b:80\"}", Map.class));
    }
}
