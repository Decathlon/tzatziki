package com.decathlon.tzatziki.spring.parallel;

import com.decathlon.tzatziki.utils.Lane;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.web.server.ServerWebExchange;
import org.springframework.web.server.WebFilter;
import org.springframework.web.server.WebFilterChain;
import reactor.core.publisher.Mono;

/**
 * The equivalent of {@link LaneFilter} for a WebFlux server.
 */
@Order(Ordered.HIGHEST_PRECEDENCE)
public class LaneWebFilter implements WebFilter {

    static final String KEY = "tzatziki.lane";

    @Override
    public Mono<Void> filter(ServerWebExchange exchange, WebFilterChain chain) {
        String lane = exchange.getRequest().getHeaders().getFirst(Lane.HEADER);
        return lane == null
                ? chain.filter(exchange)
                : chain.filter(exchange).contextWrite(context -> context.put(KEY, Integer.parseInt(lane)));
    }
}
