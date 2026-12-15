package com.ticketera.recomendaciones.sales;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.convert.DurationStyle;
import org.springframework.stereotype.Component;

import java.time.Duration;

@Component
public class SalesHistorySettings {
    private final Duration connectTimeout;
    private final Duration readTimeout;
    private final int maxEvents;

    @Autowired
    public SalesHistorySettings(
            @Value("${recommendations.http.sales.connect-timeout:5s}") String connectTimeout,
            @Value("${recommendations.http.sales.read-timeout:5s}") String readTimeout,
            @Value("${recommendations.sales.max-events:5}") int maxEvents) {
        this(DurationStyle.detectAndParse(connectTimeout), DurationStyle.detectAndParse(readTimeout), maxEvents);
    }

    public SalesHistorySettings(Duration connectTimeout, Duration readTimeout, int maxEvents) {
        if (connectTimeout == null || connectTimeout.toMillis() < 1
                || readTimeout == null || readTimeout.toMillis() < 1) {
            throw new IllegalArgumentException("Los timeouts de Ventas deben ser de al menos 1 ms");
        }
        if (maxEvents < 1 || maxEvents > 20) {
            throw new IllegalArgumentException("recommendations.sales.max-events debe estar entre 1 y 20");
        }
        this.connectTimeout = connectTimeout;
        this.readTimeout = readTimeout;
        this.maxEvents = maxEvents;
    }

    public Duration connectTimeout() {
        return connectTimeout;
    }

    public Duration readTimeout() {
        return readTimeout;
    }

    public int maxEvents() {
        return maxEvents;
    }
}
