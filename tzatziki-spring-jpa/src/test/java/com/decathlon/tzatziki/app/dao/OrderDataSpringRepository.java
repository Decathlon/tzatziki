package com.decathlon.tzatziki.app.dao;

import com.decathlon.tzatziki.app.model.Order;
import org.springframework.data.repository.CrudRepository;

public interface OrderDataSpringRepository extends CrudRepository<Order, Long> {
}
