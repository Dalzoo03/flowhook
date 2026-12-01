package dev.flowhook.observability;

import com.sun.net.httpserver.HttpServer;
import dev.flowhook.test.TestAuthConfiguration;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.net.InetSocketAddress;
import java.util.concurrent.atomic.AtomicBoolean;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.context.annotation.Primary;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@org.springframework.test.annotation.DirtiesContext(classMode=org.springframework.test.annotation.DirtiesContext.ClassMode.AFTER_CLASS)
@SpringBootTest(properties = {"flowhook.delivery.local-receiver-enabled=true", "flowhook.delivery.worker-enabled=false"})
@Import({TestAuthConfiguration.class, DeliveryMetricsTest.Registry.class})
@AutoConfigureMockMvc
@Testcontainers
class DeliveryMetricsTest {
    @Container static final org.testcontainers.postgresql.PostgreSQLContainer postgres =
            new org.testcontainers.postgresql.PostgreSQLContainer("postgres:17-bookworm");
    static HttpServer receiver;
    static {
        try {
            receiver = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
            receiver.start();
        } catch (java.io.IOException error) { throw new ExceptionInInitializerError(error); }
    }
    @AfterAll static void stop() { receiver.stop(0); }
    @DynamicPropertySource static void properties(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", postgres::getJdbcUrl);
        registry.add("spring.datasource.username", postgres::getUsername);
        registry.add("spring.datasource.password", postgres::getPassword);
        registry.add("flowhook.delivery.signing-key", () -> dev.flowhook.signing.SigningTestSupport.KEY);
        registry.add("flowhook.delivery.local-receiver-port", () -> receiver.getAddress().getPort());
    }
    @TestConfiguration(proxyBeanMethods=false)
    static class Registry {
        @Bean @Primary SimpleMeterRegistry testMeters() { return new SimpleMeterRegistry(); }
    }
    @Autowired JdbcClient jdbc;
    @Autowired MockMvc mvc;
    @Autowired MeterRegistry registry;
    @Autowired DeliveryMetrics metrics;
    final AtomicBoolean expireLease = new AtomicBoolean();

    @BeforeEach void prepare() {
        jdbc.sql("TRUNCATE public.events,public.endpoints RESTART IDENTITY CASCADE").update();
        expireLease.set(false);
        try { receiver.removeContext("/webhooks"); } catch (IllegalArgumentException ignored) { }
        receiver.createContext("/webhooks", exchange -> {
            try {
                exchange.getRequestBody().readAllBytes();
                if (expireLease.get()) jdbc.sql("UPDATE public.deliveries SET lease_expires_at=clock_timestamp()-interval '1 second'").update();
                exchange.sendResponseHeaders(200, -1);
            } finally { exchange.close(); }
        });
    }

    private void delivery() {
        String url = "http://127.0.0.1:" + receiver.getAddress().getPort() + "/webhooks";
        jdbc.sql("INSERT INTO public.endpoints(project_id,name,url,event_type) VALUES(1,'metrics',:url,'order.created')")
                .param("url",url).update();
        jdbc.sql("INSERT INTO public.events(project_id,event_id,type,data) VALUES(1,'metrics','order.created','{}')").update();
        jdbc.sql("INSERT INTO public.deliveries(event_id,endpoint_id,target_url,payload) VALUES(1,1,:url,'{}')")
                .param("url",url).update();
    }
    private double gauge(String status) { return registry.get("flowhook.deliveries").tag("status",status).gauge().value(); }
    private double successes() { return registry.get("flowhook.delivery.attempts").tag("outcome","SUCCESS").counter().count(); }

    @Test void observesRealHttpAttemptAndDurableQueueState() throws Exception {
        delivery();
        assertEquals(1, gauge("PENDING"));
        assertEquals(0, gauge("SUCCEEDED"));
        double before = successes();
        long durations = registry.get("flowhook.delivery.duration").tag("outcome","SUCCESS").timer().count();
        mvc.perform(post("/api/projects/1/deliveries/1/send")).andExpect(status().isOk());
        assertEquals(before + 1, successes());
        assertEquals(durations + 1, registry.get("flowhook.delivery.duration").tag("outcome","SUCCESS").timer().count());
        assertEquals(0, gauge("PENDING"));
        assertEquals(1, gauge("SUCCEEDED"));
        mvc.perform(get("/actuator/metrics/flowhook.delivery.attempts"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.name").value("flowhook.delivery.attempts"));
    }

    @Test void observedSuccessDoesNotClaimDurableCompletionWhenLeaseExpires() throws Exception {
        delivery();
        expireLease.set(true);
        double before = successes();
        mvc.perform(post("/api/projects/1/deliveries/1/send")).andExpect(status().isConflict());
        assertEquals(before + 1, successes());
        assertEquals(1, gauge("PROCESSING"));
        assertEquals(0, gauge("SUCCEEDED"));
        assertEquals(0L, jdbc.sql("SELECT count(*) FROM public.delivery_attempts WHERE finished_at IS NOT NULL").query(Long.class).single());
    }

    @Test void arbitraryOutcomesCannotCreateNewMetricTags() {
        int before = registry.getMeters().size();
        double unknown = registry.get("flowhook.delivery.attempts").tag("outcome","UNKNOWN").counter().count();
        metrics.record("arbitrary-private-value", -1);
        assertEquals(before, registry.getMeters().size());
        assertEquals(unknown + 1, registry.get("flowhook.delivery.attempts").tag("outcome","UNKNOWN").counter().count());
        assertTrue(registry.getMeters().stream().flatMap(meter -> meter.getId().getTags().stream())
                .noneMatch(tag -> tag.getValue().contains("arbitrary-private-value")));
    }
}
