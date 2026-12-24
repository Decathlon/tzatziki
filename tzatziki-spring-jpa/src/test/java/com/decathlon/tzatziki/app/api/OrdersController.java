package com.decathlon.tzatziki.app.api;

import com.decathlon.tzatziki.app.OrdersService;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.*;

@RestController
@RequiredArgsConstructor
public class OrdersController {

    private final OrdersService ordersService;

    @GetMapping("/prices/{item}")
    public Integer getPrice(@PathVariable String item) {
        return ordersService.getPrice(item);
    }

    @PostMapping("/users/{userId}/orders")
    @ResponseStatus(HttpStatus.ACCEPTED)
    public void order(@PathVariable int userId, @RequestParam String item, @RequestParam int quantity) {
        ordersService.order(userId, item, quantity);
    }
}
