package com.decathlon.tzatziki.kafka;

import com.decathlon.tzatziki.utils.Lane;
import com.decathlon.tzatziki.utils.LaneLocal;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

import static java.util.Optional.ofNullable;

@Slf4j
@Service
public class CountService {
    private final LaneLocal<Map<String, Integer>> messageCountsPerTopic = new LaneLocal<>(ConcurrentHashMap::new);
    private final LaneLocal<Integer> lastLane = new LaneLocal<>(() -> -1);

    public Map<String, Integer> messageCountsPerTopic() {
        return messageCountsPerTopic.get();
    }

    public int lastLane() {
        return lastLane.get();
    }

    public void countMessage(String t) {
        lastLane.set(Lane.current());
        messageCountsPerTopic.get().compute(t, (topic, count) -> ofNullable(count).orElse(0) + 1);
    }
}
