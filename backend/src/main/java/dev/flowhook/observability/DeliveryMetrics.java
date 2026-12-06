package dev.flowhook.observability;

import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.Gauge;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.Timer;
import java.util.HashMap;
import java.util.Map;
import java.util.concurrent.TimeUnit;
import javax.sql.DataSource;
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

@Component
public class DeliveryMetrics {
    private final Map<String, Counter> attempts = new HashMap<>();
    private final Map<String, Timer> durations = new HashMap<>();
    private final JdbcTemplate jdbc;

    public DeliveryMetrics(MeterRegistry registry, DataSource dataSource) {
        jdbc = new JdbcTemplate(dataSource);
        jdbc.setQueryTimeout(2);
        for (String outcome : new String[]{"SUCCESS", "HTTP_ERROR", "TIMEOUT", "NETWORK_ERROR", "URL_BLOCKED", "KEY_UNAVAILABLE", "UNKNOWN"}) {
            attempts.put(outcome, Counter.builder("flowhook.delivery.attempts")
                    .description("Observed send results before durable completion")
                    .tag("outcome", outcome).register(registry));
            durations.put(outcome, Timer.builder("flowhook.delivery.duration")
                    .description("Observed sender duration before durable completion")
                    .tag("outcome", outcome).register(registry));
        }
        for (String status : new String[]{"PENDING", "PROCESSING", "RETRY_WAIT", "SUCCEEDED", "DEAD"}) {
            Gauge.builder("flowhook.deliveries", this, value -> value.depth(status))
                    .description("Durable delivery rows by status; NaN when DB unavailable")
                    .tag("status", status).register(registry);
        }
    }

    public void record(String outcome, long durationMs) {
        String tag = attempts.containsKey(outcome) ? outcome : "UNKNOWN";
        attempts.get(tag).increment();
        durations.get(tag).record(Math.max(0, durationMs), TimeUnit.MILLISECONDS);
    }

    private double depth(String status) {
        try {
            Long count = jdbc.queryForObject("SELECT count(*) FROM public.deliveries WHERE status = ?", Long.class, status);
            return count == null ? Double.NaN : count.doubleValue();
        } catch (DataAccessException unavailable) {
            return Double.NaN;
        }
    }
}
