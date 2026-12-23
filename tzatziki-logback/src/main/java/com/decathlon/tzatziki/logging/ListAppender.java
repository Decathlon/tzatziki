package com.decathlon.tzatziki.logging;

import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.OutputStreamAppender;
import ch.qos.logback.core.encoder.Encoder;
import com.decathlon.tzatziki.utils.LaneLocal;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * Credits: https://github.com/mimfgg/semla
 */
public class ListAppender extends OutputStreamAppender<ILoggingEvent> {

    private final LaneLocal<List<String>> logLines = new LaneLocal<>(() -> Collections.synchronizedList(new ArrayList<>()));

    private final LaneLocal<Encoder<ILoggingEvent>> laneEncoder = new LaneLocal<>(() -> null);

    /**
     * @param encoder the encoder to use for the current lane, or null to use the one of the appender
     */
    public void setLaneEncoder(Encoder<ILoggingEvent> encoder) {
        laneEncoder.set(encoder);
    }

    public List<String> logLines() {
        return logLines.get();
    }

    @Override
    protected void append(ILoggingEvent iLoggingEvent) {
        Encoder<ILoggingEvent> currentLaneEncoder = laneEncoder.get();
        logLines().add(new String((currentLaneEncoder == null ? encoder : currentLaneEncoder).encode(iLoggingEvent)).trim());
    }
}
