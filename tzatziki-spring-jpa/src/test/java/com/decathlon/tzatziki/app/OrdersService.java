package com.decathlon.tzatziki.app;

import com.decathlon.tzatziki.app.dao.OrderDataSpringRepository;
import com.decathlon.tzatziki.app.dao.UserDataSpringRepository;
import com.decathlon.tzatziki.app.model.Order;
import com.decathlon.tzatziki.app.model.User;
import lombok.RequiredArgsConstructor;
import org.springframework.cache.annotation.Cacheable;
import org.springframework.scheduling.annotation.Async;
import org.springframework.stereotype.Service;
import org.springframework.web.client.RestTemplate;

@Service
@RequiredArgsConstructor
public class OrdersService {

    private final RestTemplate restTemplate;
    private final UserDataSpringRepository<User> users;
    private final OrderDataSpringRepository orders;

    @Cacheable("prices")
    public Integer getPrice(String item) {
        return restTemplate.getForObject("http://pricing/prices/" + item, Integer.class);
    }

    @Async
    public void order(int userId, String item, int quantity) {
        String buyer = users.findById(userId).orElseThrow().getFirstName();
        int price = restTemplate.getForObject("http://pricing/prices/" + item, Integer.class);
        for (int i = 0; i < quantity; i++) {
            orders.save(new Order(null, buyer, price));
        }
    }
}
