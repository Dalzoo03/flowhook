package dev.flowhook.deliveries;

import com.sun.net.httpserver.HttpServer;
import java.net.InetSocketAddress;
import java.io.IOException;
import java.time.Duration;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.*;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;

import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

@SpringBootTest
@org.springframework.context.annotation.Import(dev.flowhook.test.TestAuthConfiguration.class)
@AutoConfigureMockMvc
@ActiveProfiles("local")
@Testcontainers
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
class DeliveryWorkerTest {
    static final AtomicInteger hits = new AtomicInteger();
    static final java.util.concurrent.atomic.AtomicBoolean isolatedFailureMode = new java.util.concurrent.atomic.AtomicBoolean();
    static final java.util.List<Received> received = new java.util.concurrent.CopyOnWriteArrayList<>();
    static final AtomicInteger failuresLeft = new AtomicInteger();
    static final AtomicReference<CountDownLatch> blockedSend = new AtomicReference<>();
    static final AtomicReference<CountDownLatch> entered = new AtomicReference<>(new CountDownLatch(1));
    static final HttpServer receiver = receiver();
    @Container static final PostgreSQLContainer postgres = new PostgreSQLContainer("postgres:17-bookworm");

    private static HttpServer receiver() {
        try {
            var server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
            server.createContext("/webhooks", exchange -> {
                try {
                    exchange.getRequestBody().readAllBytes();
                    hits.incrementAndGet();
                    String arrived=java.time.Instant.now().toString();
                    var gate = blockedSend.get();
                    if ("mode=delay".equals(exchange.getRequestURI().getRawQuery()) && gate != null) {
                        entered.get().countDown();
                        try { gate.await(15, TimeUnit.SECONDS); }
                        catch (InterruptedException interrupted) { Thread.currentThread().interrupt(); return; }
                    }
                    boolean canFail=!isolatedFailureMode.get() || "mode=failure".equals(exchange.getRequestURI().getRawQuery());
                    int code = canFail && failuresLeft.getAndUpdate(n -> Math.max(0, n - 1)) > 0 ? 500 : 200;
                    received.add(new Received(exchange.getRequestHeaders().getFirst("X-FlowHook-Delivery-Id"),
                            exchange.getRequestURI().getRawQuery(),code,arrived,java.time.Instant.now().toString()));
                    exchange.sendResponseHeaders(code, -1);
                } finally { exchange.close(); }
            });
            server.start();
            return server;
        } catch (IOException exception) { throw new ExceptionInInitializerError(exception); }
    }

    @AfterAll static void stop() { receiver.stop(0); }

    @DynamicPropertySource static void properties(DynamicPropertyRegistry registry) {
        registry.add("flowhook.delivery.signing-key", () -> dev.flowhook.signing.SigningTestSupport.KEY);
        registry.add("spring.datasource.url", postgres::getJdbcUrl);
        registry.add("spring.datasource.username", postgres::getUsername);
        registry.add("spring.datasource.password", postgres::getPassword);
        registry.add("flowhook.delivery.local-receiver-port", () -> receiver.getAddress().getPort());
    }

    @Autowired JdbcClient jdbc;
    @Autowired tools.jackson.databind.json.JsonMapper json;
    @org.springframework.test.context.bean.override.mockito.MockitoSpyBean RetryPolicy retryPolicy;
    private final java.util.List<PolicyObserved> policies=new java.util.concurrent.CopyOnWriteArrayList<>();
    @Autowired MockMvc mvc;
    @Autowired PlatformTransactionManager transactionManager;

    @BeforeEach void reset() {
        jdbc.sql("TRUNCATE public.events, public.endpoints RESTART IDENTITY CASCADE").update();
        hits.set(0);
        received.clear();policies.clear();isolatedFailureMode.set(false);
        failuresLeft.set(0);
        blockedSend.set(null);
        entered.set(new CountDownLatch(1));
    }

    private String target() { return "http://127.0.0.1:" + receiver.getAddress().getPort() + "/webhooks"; }

    private long delivery(String url, long project, boolean active) {
        long endpoint = jdbc.sql("INSERT INTO public.endpoints (project_id,name,url,event_type,active) VALUES (:project,'worker',:url,'demo.worker',:active) RETURNING id")
                .param("project", project).param("url", url).param("active", active).query(Long.class).single();
        long event = jdbc.sql("INSERT INTO public.events (project_id,event_id,type,data) VALUES (:project,:key,'demo.worker','{}') RETURNING id")
                .param("project", project).param("key", "event-" + endpoint).query(Long.class).single();
        return jdbc.sql("INSERT INTO public.deliveries(event_id,endpoint_id,target_url,payload) VALUES (:event,:endpoint,:url,'{}') RETURNING id")
                .param("event", event).param("endpoint", endpoint).param("url", url).query(Long.class).single();
    }

    private String deliveryStatus(long id) {
        return jdbc.sql("SELECT status FROM public.deliveries WHERE id=:id").param("id", id).query(String.class).single();
    }

    private int attempts(long id) {
        return jdbc.sql("SELECT attempt_count FROM public.deliveries WHERE id=:id").param("id", id).query(Integer.class).single();
    }

    private void await(java.util.function.BooleanSupplier condition) throws InterruptedException {
        await(condition, Duration.ofSeconds(12));
    }

    private void await(java.util.function.BooleanSupplier condition, Duration timeout) throws InterruptedException {
        long deadline = System.nanoTime() + timeout.toNanos();
        while (!condition.getAsBoolean()) {
            if (System.nanoTime() >= deadline) fail("Worker did not reach expected persisted state");
            Thread.sleep(25);
        }
    }

    private <T> T seed(java.util.function.Supplier<T> fixture) {
        return new TransactionTemplate(transactionManager).execute(transaction -> fixture.get());
    }

    private void reserve(long id, int count) {
        jdbc.sql("INSERT INTO public.delivery_attempts (delivery_id,attempt_no,finished_at,outcome,http_status) SELECT :id,g,clock_timestamp(),'HTTP_ERROR',500 FROM generate_series(1,:count) g")
                .param("id", id).param("count", count).update();
        jdbc.sql("UPDATE public.deliveries SET status='RETRY_WAIT',attempt_count=:count,next_attempt_at=clock_timestamp()+interval '1 hour' WHERE id=:id")
                .param("id", id).param("count", count).update();
    }

    private void makeDue(long id) {
        jdbc.sql("UPDATE public.deliveries SET next_attempt_at=clock_timestamp()-interval '1 second' WHERE id=:id AND status='RETRY_WAIT'")
                .param("id", id).update();
    }

    private void observeRealPolicy() {
        org.mockito.Mockito.doAnswer(invocation -> {
            RetryPolicy.Decision decision=(RetryPolicy.Decision)invocation.callRealMethod();
            LocalWebhookSender.SendResult result=invocation.getArgument(0);
            if("HTTP_ERROR".equals(result.outcome())) policies.add(new PolicyObserved(invocation.getArgument(1),
                    ((java.time.Instant)invocation.getArgument(2)).toString(),decision.status(),decision.delayMs()));
            return decision;
        }).when(retryPolicy).decide(org.mockito.ArgumentMatchers.any(),org.mockito.ArgumentMatchers.anyInt(),org.mockito.ArgumentMatchers.any());
    }

    private void acceptanceEvidence(String scenario,String phase) {
        var jobs=jdbc.sql("SELECT d.id,d.endpoint_id,e.event_id,d.status,d.attempt_count,d.next_attempt_at FROM deliveries d JOIN events e ON e.id=d.event_id ORDER BY d.id")
                .query((rs,n)->new JobObserved(rs.getLong(1),rs.getLong(2),rs.getString(3),rs.getString(4),rs.getInt(5),
                        rs.getTimestamp(6)==null?null:rs.getTimestamp(6).toInstant().toString())).list();
        var attempts=jdbc.sql("SELECT delivery_id,attempt_no,outcome,http_status,started_at,finished_at FROM delivery_attempts ORDER BY delivery_id,attempt_no")
                .query((rs,n)->new AttemptObserved(rs.getLong(1),rs.getInt(2),rs.getString(3),(Integer)rs.getObject(4),
                        rs.getTimestamp(5).toInstant().toString(),rs.getTimestamp(6)==null?null:rs.getTimestamp(6).toInstant().toString())).list();
        var endpoints=jdbc.sql("SELECT id,active FROM endpoints ORDER BY id")
                .query((rs,n)->java.util.Map.of("id",rs.getLong(1),"active",rs.getBoolean(2))).list();
        System.out.println("FLOWHOOK_ACCEPTANCE "+json.writeValueAsString(java.util.Map.of("scenario",scenario,"phase",phase,
                "observedAt",java.time.Instant.now().toString(),"endpoints",endpoints,"jobs",jobs,"attempts",attempts,"received",java.util.List.copyOf(received),"policy",java.util.List.copyOf(policies))));
    }

    private java.time.Instant due(long id) {
        return jdbc.sql("SELECT next_attempt_at FROM deliveries WHERE id=:id").param("id",id)
                .query((rs,n)->rs.getTimestamp(1).toInstant()).single();
    }

    private java.time.Instant started(long id,int attempt) {
        return jdbc.sql("SELECT started_at FROM delivery_attempts WHERE delivery_id=:id AND attempt_no=:attempt")
                .param("id",id).param("attempt",attempt).query((rs,n)->rs.getTimestamp(1).toInstant()).single();
    }

    @Test @Timeout(45)
    void isolatesOneFailingEndpointAndRetries500500200WithRealPolicyWaits() throws Exception {
        isolatedFailureMode.set(true);failuresLeft.set(2);observeRealPolicy();
        for(String url:java.util.List.of(target()+"?mode=success",target()+"?mode=failure")) {
            mvc.perform(post("/api/projects/1/endpoints").contentType(MediaType.APPLICATION_JSON)
                    .content(json.writeValueAsString(java.util.Map.of("name","independent","url",url,"eventType","demo.worker"))))
                    .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.status().isCreated());
        }
        mvc.perform(post("/v1/events").contentType(MediaType.APPLICATION_JSON)
                .content("{\"eventId\":\"independent\",\"type\":\"demo.worker\",\"data\":{}}"))
                .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.status().isAccepted())
                .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath("$.matchedDeliveryCount").value(2));
        long success=jdbc.sql("SELECT id FROM deliveries WHERE endpoint_id=1").query(Long.class).single();
        long retry=jdbc.sql("SELECT id FROM deliveries WHERE endpoint_id=2").query(Long.class).single();
        try {
            await(()->deliveryStatus(success).equals("SUCCEEDED") && deliveryStatus(retry).equals("RETRY_WAIT"));
            var firstDue=due(retry);acceptanceEvidence("isolated-500-500-200","first-failure");
            assertEquals(1,attempts(success));
            await(()->attempts(retry)==2 && deliveryStatus(retry).equals("RETRY_WAIT"),Duration.ofSeconds(20));
            var secondDue=due(retry);acceptanceEvidence("isolated-500-500-200","second-failure");
            assertFalse(started(retry,2).isBefore(firstDue));assertEquals(1,attempts(success));
            await(()->deliveryStatus(retry).equals("SUCCEEDED"),Duration.ofSeconds(20));
            assertFalse(started(retry,3).isBefore(secondDue));
            assertEquals(java.util.List.of(500,500,200),jdbc.sql("SELECT http_status FROM delivery_attempts WHERE delivery_id=:id ORDER BY attempt_no")
                    .param("id",retry).query(Integer.class).list());
            assertEquals(2,policies.size());
            assertTrue(policies.get(0).delayMs()>=4000 && policies.get(0).delayMs()<=6000);
            assertTrue(policies.get(1).delayMs()>=8000 && policies.get(1).delayMs()<=12000);
            assertFalse(firstDue.isBefore(java.time.Instant.parse(policies.get(0).finishedAt()).plusMillis(policies.get(0).delayMs())));
            assertFalse(secondDue.isBefore(java.time.Instant.parse(policies.get(1).finishedAt()).plusMillis(policies.get(1).delayMs())));
            assertEquals(1,received.stream().filter(r->r.deliveryId().equals(String.valueOf(success))).count());
            assertEquals(3,received.stream().filter(r->r.deliveryId().equals(String.valueOf(retry))).count());
            assertEquals(1,attempts(success));assertEquals(3,attempts(retry));
        } finally { acceptanceEvidence("isolated-500-500-200","final"); }
    }

    @Test @Timeout(30)
    void pausesWithInFlightPendingAndRetryThenResumesWithoutRetroactiveDelivery() throws Exception {
        observeRealPolicy();failuresLeft.set(1);
        String url=target()+"?mode=delay";
        mvc.perform(post("/api/projects/1/endpoints").contentType(MediaType.APPLICATION_JSON)
                .content(json.writeValueAsString(java.util.Map.of("name","pause","url",url,"eventType","demo.worker"))))
                .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.status().isCreated());
        postPauseEvent("retry",1);await(()->deliveryStatus(1).equals("RETRY_WAIT"));
        var scheduled=due(1);var gate=new CountDownLatch(1);blockedSend.set(gate);
        try {
            postPauseEvent("in-flight",1);assertTrue(entered.get().await(5,TimeUnit.SECONDS));
            postPauseEvent("pending",1);
            setPauseEndpoint(false,url);
            acceptanceEvidence("pause-resume","paused-in-flight");
            assertEquals("PROCESSING",deliveryStatus(2));assertEquals("PENDING",deliveryStatus(3));
            postPauseEvent("while-paused",0);
            gate.countDown();await(()->deliveryStatus(2).equals("SUCCEEDED"));
            long beforeDueProbe=delivery(target(),1,true);await(()->deliveryStatus(beforeDueProbe).equals("SUCCEEDED"));
            await(()->jdbc.sql("SELECT clock_timestamp() >= CAST(:due AS timestamptz)").param("due",scheduled.toString()).query(Boolean.class).single());
            // A completed probe after the due time proves a real sending pass still skips the paused retry.
            long afterDueProbe=delivery(target(),1,true);await(()->deliveryStatus(afterDueProbe).equals("SUCCEEDED"));
            assertEquals("RETRY_WAIT",deliveryStatus(1));assertEquals(scheduled,due(1));assertEquals(1,attempts(1));
            assertEquals("PENDING",deliveryStatus(3));assertEquals(0,attempts(3));
            assertEquals(1,received.stream().filter(r->r.deliveryId().equals("2")).count());
            acceptanceEvidence("pause-resume","paused-after-scheduler-passes");
            setPauseEndpoint(true,url);
            await(()->deliveryStatus(1).equals("SUCCEEDED") && deliveryStatus(3).equals("SUCCEEDED"));
            mvc.perform(post("/v1/events").contentType(MediaType.APPLICATION_JSON)
                    .content("{\"eventId\":\"while-paused\",\"type\":\"demo.worker\",\"data\":{}}"))
                    .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.status().isOk())
                    .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath("$.matchedDeliveryCount").value(0));
            assertEquals(0L,jdbc.sql("SELECT count(*) FROM deliveries d JOIN events e ON e.id=d.event_id WHERE e.event_id='while-paused'").query(Long.class).single());
            assertEquals(2,attempts(1));assertEquals(1,attempts(2));assertEquals(1,attempts(3));
            assertFalse(started(1,2).isBefore(scheduled));
        } finally {gate.countDown();acceptanceEvidence("pause-resume","final");}
    }

    private void postPauseEvent(String id,int matches) throws Exception {
        mvc.perform(post("/v1/events").contentType(MediaType.APPLICATION_JSON)
                .content("{\"eventId\":\""+id+"\",\"type\":\"demo.worker\",\"data\":{}}"))
                .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.status().isAccepted())
                .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath("$.matchedDeliveryCount").value(matches));
    }

    private void setPauseEndpoint(boolean active,String url) throws Exception {
        mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch("/api/projects/1/endpoints/1")
                .contentType(MediaType.APPLICATION_JSON).content(json.writeValueAsString(java.util.Map.of(
                        "name","pause","url",url,"eventType","demo.worker","active",active))))
                .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.status().isOk())
                .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath("$.active").value(active));
    }

    private record Received(String deliveryId,String query,int httpStatus,String arrivedAt,String respondedAt) { }
    private record PolicyObserved(int attempt,String finishedAt,String state,Long delayMs) { }
    private record JobObserved(long id,long endpointId,String eventId,String state,int attempts,String nextAttemptAt) { }
    private record AttemptObserved(long deliveryId,int attempt,String outcome,Integer httpStatus,String startedAt,String finishedAt) { }

    @Test void sendsPendingWithoutManualSendApi() throws Exception {
        mvc.perform(post("/api/projects/1/endpoints").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"name\":\"worker\",\"url\":\"" + target() + "\",\"eventType\":\"demo.worker\"}"))
                .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.status().isCreated());
        mvc.perform(post("/v1/events").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"eventId\":\"automatic-1\",\"type\":\"demo.worker\",\"data\":{\"orderId\":1}}"))
                .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.status().isAccepted());
        long id = jdbc.sql("SELECT id FROM public.deliveries").query(Long.class).single();
        await(() -> deliveryStatus(id).equals("SUCCEEDED"));
        assertEquals(1, hits.get());
        assertEquals(1, attempts(id));
        assertEquals("SUCCESS", jdbc.sql("SELECT outcome FROM public.delivery_attempts WHERE delivery_id=:id").param("id", id).query(String.class).single());
    }

    @Test void skipsFuturePausedAndTerminalJobsAndProcessesOtherProjects() throws Exception {
        long[] ids = seed(() -> {
            for (int i = 0; i < 12; i++) delivery("https://example.com/webhooks", 1, true);
            long future = delivery(target(), 1, true);
            reserve(future, 1);
            long paused = delivery(target(), 1, false);
            long foreign = delivery(target(), 2, true);
            long[] terminals = new long[3];
            String[] states = {"DEAD", "SUCCEEDED", "PROCESSING"};
            for (int i = 0; i < 3; i++) {
                terminals[i] = delivery(target(), 1, true);
                jdbc.sql("UPDATE public.deliveries SET status=:state WHERE id=:id")
                        .param("state", states[i]).param("id", terminals[i]).update();
            }
            long ready = delivery(target(), 1, true);
            return new long[]{future, paused, foreign, terminals[0], terminals[1], terminals[2], ready};
        });
        await(() -> deliveryStatus(ids[6]).equals("SUCCEEDED") && deliveryStatus(ids[2]).equals("SUCCEEDED"));
        assertEquals(2, hits.get());
        assertEquals("RETRY_WAIT", deliveryStatus(ids[0]));
        assertEquals(1, attempts(ids[0]));
        assertEquals("PENDING", deliveryStatus(ids[1]));
        assertEquals("SUCCEEDED", deliveryStatus(ids[2]));
        assertEquals("DEAD", deliveryStatus(ids[3]));
        assertEquals("SUCCEEDED", deliveryStatus(ids[4]));
        assertEquals("PROCESSING", deliveryStatus(ids[5]));
        assertEquals(12L, jdbc.sql("SELECT count(*) FROM public.deliveries WHERE target_url='https://example.com/webhooks' AND status='PENDING' AND attempt_count=0").query(Long.class).single());
    }

    @Test void automaticallyRetriesFailureOnlyWhenDueAndPreservesHistory() throws Exception {
        failuresLeft.set(1);
        long id = delivery(target() + "?mode=failure", 1, true);
        await(() -> deliveryStatus(id).equals("RETRY_WAIT"));
        assertEquals(1, attempts(id));
        // 다음 tick에서도 미래 예약을 건너뛰는지 다른 작업의 완료로 확인한다.
        jdbc.sql("UPDATE public.deliveries SET next_attempt_at=clock_timestamp()+interval '1 hour' WHERE id=:id").param("id", id).update();
        long other = delivery(target(), 1, true);
        await(() -> deliveryStatus(other).equals("SUCCEEDED"));
        assertEquals(1, attempts(id));
        makeDue(id);
        await(() -> deliveryStatus(id).equals("SUCCEEDED"));
        assertEquals(2, attempts(id));
        assertEquals(3, hits.get());
        assertEquals(java.util.List.of("HTTP_ERROR", "SUCCESS"), jdbc.sql("SELECT outcome FROM public.delivery_attempts WHERE delivery_id=:id ORDER BY attempt_no").param("id", id).query(String.class).list());
        assertTrue(jdbc.sql("SELECT next_attempt_at IS NULL FROM public.deliveries WHERE id=:id").param("id", id).query(Boolean.class).single());
    }

    @Test void resumesPersistedDueRetryWithoutResettingAttemptCount() throws Exception {
        long id = seed(() -> {
            long value = delivery(target(), 1, true);
            reserve(value, 2);
            makeDue(value);
            return value;
        });
        await(() -> deliveryStatus(id).equals("SUCCEEDED"));
        assertEquals(3, attempts(id));
        assertEquals(1, hits.get());
        assertEquals(java.util.List.of(1, 2, 3), jdbc.sql("SELECT attempt_no FROM public.delivery_attempts WHERE delivery_id=:id ORDER BY attempt_no").param("id", id).query(Integer.class).list());
    }

    @Test void stopsAutomaticallyAfterFifthFailure() throws Exception {
        failuresLeft.set(100);
        long id = delivery(target(), 1, true);
        for (int number = 1; number <= 4; number++) {
            int expected = number;
            await(() -> attempts(id) == expected && deliveryStatus(id).equals("RETRY_WAIT"));
            makeDue(id);
        }
        await(() -> deliveryStatus(id).equals("DEAD"));
        assertEquals(5, attempts(id));
        assertEquals(5, hits.get());
        failuresLeft.set(0);
        long other = delivery(target(), 1, true);
        await(() -> deliveryStatus(other).equals("SUCCEEDED"));
        assertEquals(5, attempts(id));
        assertEquals(6, hits.get());
    }

    @Test void resultStorageFailureKeepsUnknownAndDoesNotStopNextJob() throws Exception {
        long[] ids = seed(() -> {
            long first = delivery(target(), 1, true);
            long second = delivery(target(), 1, true);
            jdbc.sql("ALTER TABLE public.delivery_attempts ADD CONSTRAINT test_worker_failure CHECK (delivery_id <> " + first + " OR finished_at IS NULL) NOT VALID").update();
            return new long[]{first, second};
        });
        try {
            await(() -> deliveryStatus(ids[1]).equals("SUCCEEDED"));
            assertEquals("PROCESSING", deliveryStatus(ids[0]));
            assertEquals(1, attempts(ids[0]));
            assertEquals("UNKNOWN", jdbc.sql("SELECT outcome FROM public.delivery_attempts WHERE delivery_id=:id").param("id", ids[0]).query(String.class).single());
            assertEquals(2, hits.get());
        } finally {
            jdbc.sql("ALTER TABLE public.delivery_attempts DROP CONSTRAINT test_worker_failure").update();
        }
    }
    @Test void schedulerRecoversExpiredUnknownAndAutomaticallyRetries() throws Exception {
        long id = seed(() -> {
            long value = delivery(target(), 1, true);
            jdbc.sql("UPDATE public.deliveries SET status='PROCESSING',attempt_count=1,lease_token=gen_random_uuid(),lease_expires_at=clock_timestamp()-interval '1 second' WHERE id=:id")
                    .param("id", value).update();
            jdbc.sql("INSERT INTO public.delivery_attempts (delivery_id,attempt_no) VALUES (:id,1)").param("id", value).update();
            return value;
        });
        await(() -> deliveryStatus(id).equals("SUCCEEDED"));
        assertEquals(2, attempts(id));
        assertEquals(1, hits.get());
        assertEquals("LEASE_EXPIRED", jdbc.sql("SELECT recovery_reason FROM public.delivery_attempts WHERE delivery_id=:id AND attempt_no=1").param("id", id).query(String.class).single());
    }

    @Test void recoveryRunsWhileSendingLaneIsBlocked() throws Exception {
        var gate = new CountDownLatch(1);
        blockedSend.set(gate);
        long slow = delivery(target() + "?mode=delay", 1, true);
        long[] expired = new long[1];
        try {
            assertTrue(entered.get().await(5, TimeUnit.SECONDS));
            expired[0] = seed(() -> {
                long value = delivery(target(), 1, true);
                jdbc.sql("UPDATE public.deliveries SET status='PROCESSING',attempt_count=1,lease_token=gen_random_uuid(),lease_expires_at=clock_timestamp()-interval '1 second' WHERE id=:id")
                        .param("id", value).update();
                jdbc.sql("INSERT INTO public.delivery_attempts (delivery_id,attempt_no) VALUES (:id,1)").param("id", value).update();
                return value;
            });
            await(() -> deliveryStatus(expired[0]).equals("RETRY_WAIT"), Duration.ofSeconds(3));
            assertEquals("PROCESSING", deliveryStatus(slow));
            assertEquals(1L, gate.getCount());
        } finally { gate.countDown(); }
        await(() -> deliveryStatus(slow).equals("SUCCEEDED"));
        await(() -> deliveryStatus(expired[0]).equals("SUCCEEDED"));
    }

}
