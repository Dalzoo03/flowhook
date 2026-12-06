package dev.flowhook.deliveries;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpHandler;
import com.sun.net.httpserver.HttpServer;
import java.net.InetSocketAddress;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.*;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;

import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@org.springframework.test.annotation.DirtiesContext(classMode=org.springframework.test.annotation.DirtiesContext.ClassMode.AFTER_CLASS)
@SpringBootTest(properties = "flowhook.delivery.local-receiver-enabled=true")
@org.springframework.context.annotation.Import(dev.flowhook.test.TestAuthConfiguration.class)
@AutoConfigureMockMvc
@Testcontainers
class DeliveryApiTest {
    static final AtomicReference<HttpHandler> handler = new AtomicReference<>();
    static final AtomicInteger hits = new AtomicInteger();
    static final java.util.concurrent.ExecutorService httpThreads = Executors.newVirtualThreadPerTaskExecutor();
    static final HttpServer receiver = receiver();
    @Container static final PostgreSQLContainer postgres = new PostgreSQLContainer("postgres:17-bookworm");

    private static HttpServer receiver() {
        try {
            var server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
            server.setExecutor(httpThreads);
            server.createContext("/", exchange -> {
                hits.incrementAndGet();
                try { handler.get().handle(exchange); } finally { exchange.close(); }
            });
            server.start();
            return server;
        } catch (IOException exception) { throw new ExceptionInInitializerError(exception); }
    }

    @AfterAll static void closeReceiver() throws IOException {
        receiver.stop(0); httpThreads.shutdownNow();
        try (var files=java.nio.file.Files.list(protectionDirectory)) {
            for (var file:files.toList()) java.nio.file.Files.deleteIfExists(file);
        }
        java.nio.file.Files.deleteIfExists(protectionDirectory);
    }

    @DynamicPropertySource static void properties(DynamicPropertyRegistry registry) {
        registry.add("flowhook.delivery.protection-key-directory", () -> protectionDirectory.toString());
        registry.add("flowhook.delivery.signing-key", () -> dev.flowhook.signing.SigningTestSupport.KEY);
        registry.add("spring.datasource.url", postgres::getJdbcUrl);
        registry.add("spring.datasource.username", postgres::getUsername);
        registry.add("spring.datasource.password", postgres::getPassword);
        registry.add("flowhook.delivery.local-receiver-port", () -> receiver.getAddress().getPort());
    }

    @Autowired MockMvc mvc;
    @Autowired JdbcClient jdbc;
    @Autowired DeliveryService service;
    @Autowired DeliveryTransactions transactions;
    @Autowired LocalReceiverPolicy receiverPolicy;
    @Autowired DeliverySigningKeys signingKeys;
    @Autowired org.springframework.transaction.PlatformTransactionManager transactionManager;

    @BeforeEach void reset() {
        jdbc.sql("TRUNCATE public.events, public.endpoints, public.signing_protection_keys RESTART IDENTITY CASCADE").update();
        jdbc.sql("INSERT INTO endpoint_signing_configuration(singleton,enabled) VALUES(true,false)").update();
        hits.set(0);
        handler.set(exchange -> reply(exchange, 200, "ok".getBytes(StandardCharsets.UTF_8)));
    }

    private String target() { return "http://127.0.0.1:" + receiver.getAddress().getPort() + "/webhooks"; }
    private static void reply(HttpExchange exchange, int code, byte[] body) throws IOException {
        exchange.sendResponseHeaders(code, body.length);
        exchange.getResponseBody().write(body);
    }
    private String send(long id) { return "/api/projects/1/deliveries/" + id + "/send"; }

    private long delivery(String url) {
        long endpointId = jdbc.sql("INSERT INTO public.endpoints (project_id,name,url,event_type) VALUES (1,'demo',:url,'order.created') RETURNING id")
                .param("url", url).query(Long.class).single();
        long eventId = jdbc.sql("INSERT INTO public.events (project_id,event_id,type,data) VALUES (1,'test','order.created','{}') RETURNING id")
                .query(Long.class).single();
        return jdbc.sql("INSERT INTO public.deliveries (event_id,endpoint_id,target_url,payload) VALUES (:event,:endpoint,:url,'{\"eventId\":\"test\",\"type\":\"order.created\",\"data\":{}}') RETURNING id")
                .param("event", eventId).param("endpoint", endpointId).param("url", url).query(Long.class).single();
    }

    static final java.nio.file.Path protectionDirectory = protectionDirectory();
    private static java.nio.file.Path protectionDirectory() {
        try { return java.nio.file.Files.createTempDirectory("flowhook-a2-"); }
        catch (IOException e) { throw new ExceptionInInitializerError(e); }
    }

    private java.util.UUID installKey(long id, byte value) throws Exception {
        long endpoint = jdbc.sql("SELECT endpoint_id FROM deliveries WHERE id=:id").param("id", id).query(Long.class).single();
        jdbc.sql("INSERT INTO signing_protection_keys(id,fingerprint) VALUES('master',:fp) ON CONFLICT(id) DO NOTHING")
                .param("fp",java.security.MessageDigest.getInstance("SHA-256").digest(new byte[32])).update();
        var keyId = java.util.UUID.randomUUID();
        byte[] plain = new byte[32]; java.util.Arrays.fill(plain, value);
        var encrypted = new dev.flowhook.signing.SigningKeyCipher(new byte[32]).encrypt(plain,
                "flowhook:endpoint-key:v1:1:" + endpoint + ":" + keyId + ":master");
        jdbc.sql("INSERT INTO endpoint_signing_keys(id,endpoint_id,protection_key_id,nonce,ciphertext) VALUES(:key,:ep,'master',:nonce,:cipher)")
                .param("key",keyId).param("ep",endpoint).param("nonce",encrypted.nonce()).param("cipher",encrypted.ciphertext()).update();
        jdbc.sql("UPDATE deliveries SET signing_key_id=:key WHERE id=:id").param("key",keyId).param("id",id).update();
        var file = protectionDirectory.resolve("master.key");
        java.nio.file.Files.writeString(file, java.util.Base64.getEncoder().encodeToString(new byte[32]));
        java.nio.file.Files.setPosixFilePermissions(file, java.nio.file.attribute.PosixFilePermissions.fromString("rw-------"));
        return keyId;
    }

    @Test void sendsPinnedKeyAfterEndpointChangesAndAnotherSenderCanUseIt() throws Exception {
        long id = delivery(target());
        var keyId = installKey(id, (byte)7);
        jdbc.sql("UPDATE endpoints SET current_signing_key_id=NULL").update();
        handler.set(exchange -> {
            assertEquals(keyId.toString(), exchange.getRequestHeaders().getFirst("X-FlowHook-Key-Id"));
            byte[] plain = new byte[32]; java.util.Arrays.fill(plain,(byte)7);
            assertTrue(new dev.flowhook.signing.WebhookSignature(plain,java.time.Clock.systemUTC()).verify(
                    String.valueOf(id),exchange.getRequestHeaders().getFirst("X-FlowHook-Timestamp"),
                    exchange.getRequestHeaders().getFirst("X-FlowHook-Signature"),exchange.getRequestBody().readAllBytes()));
            reply(exchange,hits.get()==1 ? 500 : 200,new byte[0]);
        });
        assertEquals("RETRY_WAIT",service.sendOnce(1,id).status());
        jdbc.sql("UPDATE deliveries SET next_attempt_at=clock_timestamp()-interval '1 second' WHERE id=:id").param("id",id).update();
        var otherKeys = new DeliverySigningKeys(jdbc,protectionDirectory.toString());
        otherKeys.requireReady();
        var other = new LocalWebhookSender(receiverPolicy,dev.flowhook.signing.SigningTestSupport.KEY,otherKeys);
        try {
            var claim=transactions.claim(1,id);
            assertEquals(keyId,claim.signingKeyId());
            assertEquals("SUCCEEDED",transactions.finish(claim,other.send(claim)).status());
            assertEquals(2,hits.get());
        } finally { other.close(); }
    }

    @Test void missingProtectionKeyBlocksBeforeClaimAndReportsNotReady() throws Exception {
        long id = delivery(target()); installKey(id,(byte)7);
        java.nio.file.Files.delete(protectionDirectory.resolve("master.key"));
        mvc.perform(post(send(id))).andExpect(status().isServiceUnavailable());
        assertEquals("PENDING",jdbc.sql("SELECT status FROM deliveries WHERE id=:id").param("id",id).query(String.class).single());
        assertEquals(0L,jdbc.sql("SELECT count(*) FROM delivery_attempts").query(Long.class).single());
        assertEquals(0,hits.get());
        mvc.perform(get("/actuator/health/readiness")).andExpect(status().isServiceUnavailable());
    }

    @Test void eachEndpointUsesOnlyItsOwnKey() throws Exception {
        long first=delivery(target()); var firstKey=installKey(first,(byte)7);
        long endpoint=jdbc.sql("INSERT INTO endpoints(project_id,name,url,event_type) VALUES(1,'second',:url,'order.created') RETURNING id").param("url",target()).query(Long.class).single();
        long second=jdbc.sql("INSERT INTO deliveries(event_id,endpoint_id,target_url,payload) VALUES(1,:ep,:url,'{}') RETURNING id")
                .param("ep",endpoint).param("url",target()).query(Long.class).single();
        var secondKey=installKey(second,(byte)9);
        handler.set(exchange -> {
            String deliveryId=exchange.getRequestHeaders().getFirst("X-FlowHook-Delivery-Id");
            boolean isFirst=String.valueOf(first).equals(deliveryId);
            assertEquals((isFirst?firstKey:secondKey).toString(),exchange.getRequestHeaders().getFirst("X-FlowHook-Key-Id"));
            byte[] own=new byte[32],other=new byte[32];
            java.util.Arrays.fill(own,isFirst?(byte)7:(byte)9); java.util.Arrays.fill(other,isFirst?(byte)9:(byte)7);
            byte[] body=exchange.getRequestBody().readAllBytes();
            String time=exchange.getRequestHeaders().getFirst("X-FlowHook-Timestamp"), signature=exchange.getRequestHeaders().getFirst("X-FlowHook-Signature");
            assertTrue(new dev.flowhook.signing.WebhookSignature(own,java.time.Clock.systemUTC()).verify(deliveryId,time,signature,body));
            assertFalse(new dev.flowhook.signing.WebhookSignature(other,java.time.Clock.systemUTC()).verify(deliveryId,time,signature,body));
            reply(exchange,200,new byte[0]);
        });
        assertEquals("SUCCEEDED",service.sendOnce(1,first).status());
        assertEquals("SUCCEEDED",service.sendOnce(1,second).status());
    }

    @Test void wrongButWellFormedProtectionKeyBlocksBeforeClaim() throws Exception {
        long id=delivery(target()); installKey(id,(byte)7);
        byte[] wrong=new byte[32]; wrong[0]=1;
        java.nio.file.Files.writeString(protectionDirectory.resolve("master.key"),java.util.Base64.getEncoder().encodeToString(wrong));
        mvc.perform(post(send(id))).andExpect(status().isServiceUnavailable());
        mvc.perform(get("/actuator/health/readiness")).andExpect(status().isServiceUnavailable());
        assertEquals("PENDING",jdbc.sql("SELECT status FROM deliveries WHERE id=:id").param("id",id).query(String.class).single());
        assertEquals(0L,jdbc.sql("SELECT count(*) FROM delivery_attempts").query(Long.class).single());
        assertEquals(0,hits.get());
        java.nio.file.Files.writeString(protectionDirectory.resolve("master.key"),java.util.Base64.getEncoder().encodeToString(new byte[32]));
        jdbc.sql("DELETE FROM signing_protection_keys").update();
        mvc.perform(post(send(id))).andExpect(status().isServiceUnavailable());
        assertEquals(0L,jdbc.sql("SELECT count(*) FROM delivery_attempts").query(Long.class).single());
        assertEquals("PENDING",jdbc.sql("SELECT status FROM deliveries WHERE id=:id").param("id",id).query(String.class).single());
    }

    @Test void unsafeProtectionFilesBlockWithoutClaim() throws Exception {
        long id=delivery(target()); installKey(id,(byte)7);
        assertThrows(org.springframework.web.server.ResponseStatusException.class,() -> new DeliverySigningKeys(jdbc,"").requireReady());
        var file=protectionDirectory.resolve("master.key");
        java.nio.file.Files.setPosixFilePermissions(file,java.nio.file.attribute.PosixFilePermissions.fromString("rw-r--r--"));
        assertThrows(org.springframework.web.server.ResponseStatusException.class,() -> service.sendOnce(1,id));
        java.nio.file.Files.setPosixFilePermissions(file,java.nio.file.attribute.PosixFilePermissions.fromString("rw-------"));
        java.nio.file.Files.writeString(file,"invalid-base64");
        assertThrows(org.springframework.web.server.ResponseStatusException.class,() -> service.sendOnce(1,id));
        installKey(id,(byte)8);
        var saved=protectionDirectory.resolve("saved.key");
        java.nio.file.Files.move(file,saved);
        try {
            java.nio.file.Files.createSymbolicLink(file,saved);
            assertThrows(org.springframework.web.server.ResponseStatusException.class,() -> service.sendOnce(1,id));
        } finally { java.nio.file.Files.deleteIfExists(file); java.nio.file.Files.move(saved,file); }
        jdbc.sql("UPDATE endpoint_signing_keys SET protection_key_id='../escape'").update();
        assertThrows(org.springframework.web.server.ResponseStatusException.class,() -> service.sendOnce(1,id));
        assertEquals(0L,jdbc.sql("SELECT count(*) FROM delivery_attempts").query(Long.class).single());
        assertEquals(0,hits.get());
    }

    @Test void manualReplayKeepsPinnedKey() throws Exception {
        long id=delivery(target()); var keyId=installKey(id,(byte)7);
        handler.set(exchange -> reply(exchange,400,new byte[0]));
        assertEquals("DEAD",service.sendOnce(1,id).status());
        long version=jdbc.sql("SELECT version FROM deliveries WHERE id=:id").param("id",id).query(Long.class).single();
        jdbc.sql("UPDATE endpoints SET current_signing_key_id=NULL").update();
        mvc.perform(post("/api/projects/1/deliveries/"+id+"/replays").header("Idempotency-Key","a2-replay")
                .contentType(MediaType.APPLICATION_JSON).content("{\"expectedVersion\":"+version+",\"reason\":\"retry\"}"))
                .andExpect(status().isAccepted());
        handler.set(exchange -> {
            assertEquals(keyId.toString(),exchange.getRequestHeaders().getFirst("X-FlowHook-Key-Id"));
            reply(exchange,200,new byte[0]);
        });
        assertEquals("SUCCEEDED",service.sendOnce(1,id).status());
        assertEquals(keyId,jdbc.sql("SELECT signing_key_id FROM deliveries WHERE id=:id").param("id",id).query(java.util.UUID.class).single());
    }

    @Test void corruptCiphertextDiesWithoutHttpButLegacyStillWorks() throws Exception {
        long id = delivery(target()); installKey(id,(byte)7);
        jdbc.sql("UPDATE endpoint_signing_keys SET ciphertext=set_byte(ciphertext,0,get_byte(ciphertext,0)#1)").update();
        var result=service.sendOnce(1,id);
        assertEquals("DEAD",result.status()); assertEquals("KEY_UNAVAILABLE",result.outcome());
        assertEquals(0,hits.get());
        jdbc.sql("UPDATE deliveries SET status='PENDING',attempt_count=0,signing_key_id=NULL WHERE id=:id").param("id",id).update();
        jdbc.sql("DELETE FROM delivery_attempts").update();
        handler.set(exchange -> {
            assertNull(exchange.getRequestHeaders().getFirst("X-FlowHook-Key-Id"));
            reply(exchange,200,new byte[0]);
        });
        assertEquals("SUCCEEDED",service.sendOnce(1,id).status());
    }

    @Test void sendsFrozenPayloadAfterClaimCommitAndRecordsSuccess() throws Exception {
        long id = delivery(target());
        var received = new AtomicReference<String>();
        handler.set(exchange -> {
            assertEquals("POST", exchange.getRequestMethod());
            assertEquals(String.valueOf(id), exchange.getRequestHeaders().getFirst("X-FlowHook-Delivery-Id"));
            assertEquals("application/json", exchange.getRequestHeaders().getFirst("Content-Type"));
            assertEquals("PROCESSING", jdbc.sql("SELECT status FROM public.deliveries WHERE id=:id").param("id", id).query(String.class).single());
            received.set(new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8));
            reply(exchange, 200, "ok".getBytes(StandardCharsets.UTF_8));
        });
        jdbc.sql("UPDATE public.endpoints SET url='https://changed.example.com'").update();
        mvc.perform(post(send(id))).andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("SUCCEEDED"))
                .andExpect(jsonPath("$.httpStatus").value(200)).andExpect(jsonPath("$.outcome").value("SUCCESS"));
        assertTrue(received.get().contains("order.created"));
        assertEquals(1, hits.get());
        assertEquals(1L, jdbc.sql("SELECT count(*) FROM public.delivery_attempts WHERE outcome='SUCCESS' AND finished_at IS NOT NULL").query(Long.class).single());
        mvc.perform(post(send(id))).andExpect(status().isConflict());
        assertEquals(1, hits.get());
    }

    @Test void listsJobsAndAcceptsLocalUrlThroughRealApi() throws Exception {
        mvc.perform(post("/api/projects/1/endpoints").contentType(MediaType.APPLICATION_JSON)
                .content("{\"name\":\"demo\",\"url\":\"" + target() + "\",\"eventType\":\"order.created\"}"))
                .andExpect(status().isCreated());
        mvc.perform(post("/v1/events").contentType(MediaType.APPLICATION_JSON)
                .content("{\"eventId\":\"api\",\"type\":\"order.created\",\"data\":{}}"))
                .andExpect(status().isAccepted());
        mvc.perform(get("/api/projects/1/deliveries")).andExpect(status().isOk())
                .andExpect(jsonPath("$.content[0].id").value(1)).andExpect(jsonPath("$.content[0].status").value("PENDING"));
        mvc.perform(post(send(1))).andExpect(status().isOk()).andExpect(jsonPath("$.status").value("SUCCEEDED"));
    }

    @Test void revokedApiKeyRejectsNewEventsButExistingPendingDeliveryStillSucceeds() throws Exception {
        mvc.perform(post("/api/projects/1/endpoints").contentType(MediaType.APPLICATION_JSON)
                .content("{\"name\":\"demo\",\"url\":\"" + target() + "\",\"eventType\":\"order.created\"}"))
                .andExpect(status().isCreated());
        var issued = tools.jackson.databind.json.JsonMapper.builder().build().readTree(mvc.perform(post("/api/projects/1/api-keys").contentType(MediaType.APPLICATION_JSON)
                .content("{\"name\":\"revoked\"}")).andExpect(status().isCreated()).andReturn().getResponse().getContentAsString());
        String key = issued.get("key").asString();
        mvc.perform(post("/v1/events").header("Authorization", "Bearer " + key).contentType(MediaType.APPLICATION_JSON)
                .content("{\"eventId\":\"before-revoke\",\"type\":\"order.created\",\"data\":{}}")).andExpect(status().isAccepted());
        long id = jdbc.sql("SELECT id FROM public.deliveries WHERE status='PENDING'").query(Long.class).single();
        mvc.perform(delete("/api/projects/1/api-keys/" + issued.get("id").asLong())).andExpect(status().isNoContent());
        mvc.perform(post("/v1/events").header("Authorization", "Bearer " + key).contentType(MediaType.APPLICATION_JSON)
                .content("{\"eventId\":\"after-revoke\",\"type\":\"order.created\",\"data\":{}}")).andExpect(status().isUnauthorized());
        assertEquals(1L, jdbc.sql("SELECT count(*) FROM public.events").query(Long.class).single());
        assertEquals("SUCCEEDED", service.sendOnce(1, id).status());
        assertEquals(1, hits.get());
    }

    @Test void reservesHttpFailureWithoutAutomaticWorker() throws Exception {
        handler.set(exchange -> reply(exchange, 500, "failure".getBytes(StandardCharsets.UTF_8)));
        mvc.perform(post(send(delivery(target() + "?mode=failure")))).andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("RETRY_WAIT")).andExpect(jsonPath("$.httpStatus").value(500))
                .andExpect(jsonPath("$.attemptCount").value(1)).andExpect(jsonPath("$.nextAttemptAt").isNotEmpty())
                .andExpect(jsonPath("$.outcome").value("HTTP_ERROR"));
        assertEquals(1, hits.get());
    }

    @Test void refusesDisabledEndpointAndOtherProject() throws Exception {
        long id = delivery(target());
        jdbc.sql("UPDATE public.endpoints SET active=false").update();
        mvc.perform(post(send(id))).andExpect(status().isConflict());
        mvc.perform(post("/api/projects/2/deliveries/" + id + "/send")).andExpect(status().isNotFound());
        mvc.perform(post(send(999))).andExpect(status().isNotFound());
        assertEquals(0, hits.get());
        assertEquals(0L, jdbc.sql("SELECT count(*) FROM public.delivery_attempts").query(Long.class).single());
    }

    @Test void blockedUrlsNeverReachReceiver() throws Exception {
        for (String bad : new String[]{"http://localhost:" + receiver.getAddress().getPort() + "/webhooks", target() + "/other", target() + "?redirect=http://example.com", "https://example.com"}) {
            long id = delivery(bad);
            mvc.perform(post(send(id))).andExpect(status().isOk()).andExpect(jsonPath("$.outcome").value("URL_BLOCKED"));
            jdbc.sql("TRUNCATE public.events, public.endpoints, public.signing_protection_keys RESTART IDENTITY CASCADE").update();
        jdbc.sql("INSERT INTO endpoint_signing_configuration(singleton,enabled) VALUES(true,false)").update();
        }
        assertEquals(0, hits.get());
    }

    @Test void redirectIsNotFollowed() throws Exception {
        handler.set(exchange -> {
            exchange.getResponseHeaders().set("Location", target());
            exchange.sendResponseHeaders(302, -1);
        });
        mvc.perform(post(send(delivery(target())))).andExpect(status().isOk())
                .andExpect(jsonPath("$.httpStatus").value(302)).andExpect(jsonPath("$.outcome").value("HTTP_ERROR"));
        assertEquals(1, hits.get());
    }

    @Test void storesOnly4096ResponseBytesIncludingBinaryData() throws Exception {
        handler.set(exchange -> reply(exchange, 200, new byte[10000]));
        mvc.perform(post(send(delivery(target())))).andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("SUCCEEDED"));
        assertEquals(4096, jdbc.sql("SELECT octet_length(response_body) FROM public.delivery_attempts").query(Integer.class).single());
        assertTrue(jdbc.sql("SELECT response_truncated FROM public.delivery_attempts").query(Boolean.class).single());
    }

    @Test void timesOutDelayedHeaders() throws Exception {
        handler.set(exchange -> {
            try { Thread.sleep(8000); } catch (InterruptedException exception) { Thread.currentThread().interrupt(); }
            reply(exchange, 200, new byte[]{1});
        });
        long start = System.nanoTime();
        mvc.perform(post(send(delivery(target())))).andExpect(status().isOk())
                .andExpect(jsonPath("$.outcome").value("TIMEOUT")).andExpect(jsonPath("$.status").value("RETRY_WAIT"));
        assertTrue(Duration.ofNanos(System.nanoTime() - start).toMillis() < 8000);
    }

    @Test void wholeTimeoutAlsoBoundsStalledResponseBody() throws Exception {
        handler.set(exchange -> {
            exchange.sendResponseHeaders(200, 10);
            exchange.getResponseBody().write(1);
            exchange.getResponseBody().flush();
            try { Thread.sleep(15000); } catch (InterruptedException exception) { Thread.currentThread().interrupt(); }
        });
        long start = System.nanoTime();
        mvc.perform(post(send(delivery(target())))).andExpect(status().isOk())
                .andExpect(jsonPath("$.outcome").value("TIMEOUT"));
        assertTrue(Duration.ofNanos(System.nanoTime() - start).toMillis() < 14000);
    }

    @Test void sameDeliveryConcurrentRequestsCauseOneHttpCall() throws Exception {
        long id = delivery(target());
        var entered = new CountDownLatch(1);
        var release = new CountDownLatch(1);
        handler.set(exchange -> {
            entered.countDown();
            try { release.await(3, TimeUnit.SECONDS); } catch (InterruptedException exception) { Thread.currentThread().interrupt(); }
            reply(exchange, 200, new byte[]{1});
        });
        try (var executor = Executors.newFixedThreadPool(2)) {
            var first = executor.submit(() -> mvc.perform(post(send(id))).andReturn().getResponse().getStatus());
            try {
                assertTrue(entered.await(3, TimeUnit.SECONDS));
                mvc.perform(post(send(id))).andExpect(status().isConflict());
            } finally { release.countDown(); }
            assertEquals(200, first.get());
        }
        assertEquals(1, hits.get());
    }

    @Test void storageFailureAfterHttpKeepsUnknownAttemptAndProcessingJob() throws Exception {
        long id = delivery(target());
        jdbc.sql("ALTER TABLE public.delivery_attempts ADD CONSTRAINT test_reject_result CHECK (finished_at IS NULL) NOT VALID").update();
        try {
            mvc.perform(post(send(id))).andExpect(status().isServiceUnavailable());
            assertEquals("PROCESSING", jdbc.sql("SELECT status FROM public.deliveries").query(String.class).single());
            assertEquals("UNKNOWN", jdbc.sql("SELECT outcome FROM public.delivery_attempts").query(String.class).single());
            assertEquals(1, hits.get());
        } finally { jdbc.sql("ALTER TABLE public.delivery_attempts DROP CONSTRAINT test_reject_result").update(); }
    }

    @Test void refusesCallerTransactionBeforeAnyClaimOrHttp() {
        long id = delivery(target());
        var transaction = new org.springframework.transaction.support.TransactionTemplate(transactionManager);
        assertThrows(org.springframework.transaction.IllegalTransactionStateException.class,
                () -> transaction.execute(status -> service.sendOnce(1, id)));
        assertEquals(0, hits.get());
        assertEquals(0L, jdbc.sql("SELECT count(*) FROM public.delivery_attempts").query(Long.class).single());
    }

    @Test void reservesAbruptConnectionFailure() throws Exception {
        handler.set(HttpExchange::close);
        mvc.perform(post(send(delivery(target())))).andExpect(status().isOk())
                .andExpect(jsonPath("$.outcome").value("NETWORK_ERROR")).andExpect(jsonPath("$.status").value("RETRY_WAIT"));
        assertEquals(1, hits.get());
    }

    @Test void reservesRetryRejectsEarlySendAndPreservesEveryAttempt() throws Exception {
        long id = delivery(target());
        handler.set(exchange -> reply(exchange, hits.get() < 3 ? 500 : 200, new byte[]{1}));
        mvc.perform(post(send(id))).andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("RETRY_WAIT"))
                .andExpect(jsonPath("$.attemptCount").value(1))
                .andExpect(jsonPath("$.nextAttemptAt").isNotEmpty());
        mvc.perform(post(send(id))).andExpect(status().isConflict());
        assertEquals(1, hits.get());
        for (int number = 2; number <= 3; number++) {
            jdbc.sql("UPDATE public.deliveries SET next_attempt_at=clock_timestamp()-interval '1 millisecond' WHERE id=:id").param("id", id).update();
            mvc.perform(post(send(id))).andExpect(status().isOk())
                    .andExpect(jsonPath("$.status").value(number == 3 ? "SUCCEEDED" : "RETRY_WAIT"))
                    .andExpect(jsonPath("$.attemptCount").value(number));
        }
        assertEquals(3L, jdbc.sql("SELECT count(*) FROM public.delivery_attempts").query(Long.class).single());
        mvc.perform(get("/api/projects/1/deliveries")).andExpect(status().isOk())
                .andExpect(jsonPath("$.content.length()").value(1)).andExpect(jsonPath("$.content[0].outcome").value("SUCCESS"));
        assertTrue(jdbc.sql("SELECT next_attempt_at IS NULL FROM public.deliveries").query(Boolean.class).single());
    }

    @Test void fiveFailuresExhaustBudgetAndNeverCreateSixthAttempt() throws Exception {
        long id = delivery(target());
        handler.set(exchange -> reply(exchange, 500, new byte[]{1}));
        for (int number = 1; number <= 5; number++) {
            if (number > 1) due(id);
            mvc.perform(post(send(id))).andExpect(status().isOk())
                    .andExpect(jsonPath("$.attemptCount").value(number))
                    .andExpect(jsonPath("$.status").value(number == 5 ? "DEAD" : "RETRY_WAIT"));
        }
        mvc.perform(post(send(id))).andExpect(status().isConflict());
        assertEquals(5, hits.get());
        assertEquals(5L, jdbc.sql("SELECT count(*) FROM public.delivery_attempts").query(Long.class).single());
        assertEquals(5L, jdbc.sql("SELECT count(DISTINCT attempt_no) FROM public.delivery_attempts").query(Long.class).single());
        assertTrue(jdbc.sql("SELECT next_attempt_at IS NULL FROM public.deliveries").query(Boolean.class).single());
    }

    private void due(long id) {
        jdbc.sql("UPDATE public.deliveries SET next_attempt_at=clock_timestamp()-interval '1 millisecond' WHERE id=:id").param("id", id).update();
    }

    @Test void dueRetryIsClaimedOnceWhenRequestsRace() throws Exception {
        long id = delivery(target());
        handler.set(exchange -> reply(exchange, 500, new byte[]{1}));
        mvc.perform(post(send(id))).andExpect(jsonPath("$.status").value("RETRY_WAIT"));
        due(id);
        var entered = new CountDownLatch(1);
        var release = new CountDownLatch(1);
        handler.set(exchange -> {
            entered.countDown();
            try { release.await(3, TimeUnit.SECONDS); } catch (InterruptedException exception) { Thread.currentThread().interrupt(); }
            reply(exchange, 200, new byte[]{1});
        });
        try (var executor = Executors.newSingleThreadExecutor()) {
            var first = executor.submit(() -> mvc.perform(post(send(id))).andReturn().getResponse().getStatus());
            try {
                assertTrue(entered.await(3, TimeUnit.SECONDS));
                mvc.perform(post(send(id))).andExpect(status().isConflict());
            } finally { release.countDown(); }
            assertEquals(200, first.get());
        }
        assertEquals(2, hits.get());
        assertEquals(2L, jdbc.sql("SELECT count(*) FROM public.delivery_attempts").query(Long.class).single());
    }

    @Test void pausedRetryKeepsScheduleAndAttemptCount() throws Exception {
        long id = delivery(target());
        handler.set(exchange -> reply(exchange, 500, new byte[]{1}));
        mvc.perform(post(send(id))).andExpect(status().isOk());
        due(id);
        jdbc.sql("UPDATE public.endpoints SET active=false").update();
        mvc.perform(post(send(id))).andExpect(status().isConflict());
        assertEquals(1, hits.get());
        assertEquals(1, jdbc.sql("SELECT attempt_count FROM public.deliveries").query(Integer.class).single());
        assertFalse(jdbc.sql("SELECT next_attempt_at IS NULL FROM public.deliveries").query(Boolean.class).single());
    }

    @Test void retryAfterHeaderIsReflectedInDatabaseSchedule() throws Exception {
        handler.set(exchange -> {
            exchange.getResponseHeaders().set("Retry-After", "120");
            reply(exchange, 429, new byte[]{1});
        });
        mvc.perform(post(send(delivery(target())))).andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("RETRY_WAIT"));
        double seconds = jdbc.sql("SELECT extract(epoch FROM (d.next_attempt_at-a.finished_at))::double precision FROM public.deliveries d JOIN public.delivery_attempts a ON a.delivery_id=d.id")
                .query(Double.class).single();
        assertTrue(seconds >= 120 && seconds < 122);
    }

    @Test void earlierAttemptCannotOverwriteLaterInFlightAttempt() {
        long id = delivery(target());
        var first = transactions.claim(1, id);
        transactions.finish(first, new LocalWebhookSender.SendResult("HTTP_ERROR", 500, 1, new byte[0], false, null));
        due(id);
        var second = transactions.claim(1, id);
        assertThrows(org.springframework.web.server.ResponseStatusException.class,
                () -> transactions.finish(first, new LocalWebhookSender.SendResult("SUCCESS", 200, 1, new byte[0], false, null)));
        assertEquals("PROCESSING", jdbc.sql("SELECT status FROM public.deliveries").query(String.class).single());
        assertEquals("UNKNOWN", jdbc.sql("SELECT outcome FROM public.delivery_attempts WHERE attempt_no=2").query(String.class).single());
        assertEquals(2, jdbc.sql("SELECT attempt_count FROM public.deliveries").query(Integer.class).single());
        transactions.finish(second, new LocalWebhookSender.SendResult("SUCCESS", 200, 1, new byte[0], false, null));
        assertEquals("HTTP_ERROR", jdbc.sql("SELECT outcome FROM public.delivery_attempts WHERE attempt_no=1").query(String.class).single());
    }

    @Test void retryAfterSurvivesBrokenResponseBody() throws Exception {
        handler.set(exchange -> {
            exchange.getResponseHeaders().set("Retry-After", "120");
            exchange.sendResponseHeaders(429, 100);
            exchange.getResponseBody().write(1);
            exchange.getResponseBody().flush();
        });
        mvc.perform(post(send(delivery(target())))).andExpect(status().isOk())
                .andExpect(jsonPath("$.outcome").value("NETWORK_ERROR"))
                .andExpect(jsonPath("$.httpStatus").value(429))
                .andExpect(jsonPath("$.status").value("RETRY_WAIT"));
        double seconds = jdbc.sql("SELECT extract(epoch FROM (d.next_attempt_at-a.finished_at))::double precision FROM public.deliveries d JOIN public.delivery_attempts a ON a.delivery_id=d.id")
                .query(Double.class).single();
        assertTrue(seconds >= 120 && seconds < 122);
    }
    @Test void rejectsResultAfterLeaseExpiresWithoutChangingAttempt() {
        long id = delivery(target());
        var claim = transactions.claim(1, id);
        // 테스트 DB에서 처리 기한 경과를 재현한다.
        jdbc.sql("UPDATE public.deliveries SET lease_expires_at=clock_timestamp()-interval '1 second' WHERE id=:id")
                .param("id", id).update();
        var error = assertThrows(org.springframework.web.server.ResponseStatusException.class,
                () -> transactions.finish(claim, new LocalWebhookSender.SendResult("SUCCESS", 200, 1, new byte[0], false, null)));
        assertEquals(409, error.getStatusCode().value());
        assertEquals("UNKNOWN", jdbc.sql("SELECT outcome FROM public.delivery_attempts WHERE delivery_id=:id").param("id", id).query(String.class).single());
        assertEquals("PROCESSING", jdbc.sql("SELECT status FROM public.deliveries WHERE id=:id").param("id", id).query(String.class).single());
    }

    private void expire(long id) {
        jdbc.sql("UPDATE public.deliveries SET lease_expires_at=clock_timestamp()-interval '1 second' WHERE id=:id").param("id", id).update();
    }

    @Test void claimGrantsThirtySecondLeaseAndUnexpiredWorkIsNotRecovered() {
        long id = delivery(target());
        var claim = transactions.claim(1, id);
        assertNotNull(claim.leaseToken());
        assertTrue(jdbc.sql("SELECT lease_token=:token AND lease_expires_at > clock_timestamp()+interval '28 seconds' AND lease_expires_at <= clock_timestamp()+interval '30 seconds' FROM public.deliveries WHERE id=:id")
                .param("token", claim.leaseToken()).param("id", id).query(Boolean.class).single());
        assertEquals(0, transactions.recoverExpired(java.util.List.of(target())));
        assertEquals("PROCESSING", jdbc.sql("SELECT status FROM public.deliveries WHERE id=:id").param("id", id).query(String.class).single());
    }

    @Test void expiredPausedWorkIsReservedAndOldOwnerCannotOverwriteNewAttempt() {
        long id = delivery(target());
        var first = transactions.claim(1, id);
        jdbc.sql("UPDATE public.endpoints SET active=false").update();
        expire(id);
        assertEquals(1, transactions.recoverExpired(java.util.List.of(target())));
        assertEquals(0, transactions.recoverExpired(java.util.List.of(target())));
        assertTrue(jdbc.sql("SELECT status='RETRY_WAIT' AND attempt_count=1 AND lease_token IS NULL AND lease_expires_at IS NULL AND next_attempt_at > clock_timestamp() FROM public.deliveries WHERE id=:id")
                .param("id", id).query(Boolean.class).single());
        assertTrue(jdbc.sql("SELECT outcome='UNKNOWN' AND recovery_reason='LEASE_EXPIRED' AND finished_at IS NOT NULL FROM public.delivery_attempts WHERE id=:id")
                .param("id", first.attemptId()).query(Boolean.class).single());
        assertThrows(org.springframework.web.server.ResponseStatusException.class, () -> transactions.claim(1, id));
        jdbc.sql("UPDATE public.endpoints SET active=true").update();
        jdbc.sql("UPDATE public.deliveries SET next_attempt_at=clock_timestamp()-interval '1 second' WHERE id=:id").param("id", id).update();
        var second = transactions.claim(1, id);
        assertNotEquals(first.leaseToken(), second.leaseToken());
        var stale = assertThrows(org.springframework.web.server.ResponseStatusException.class,
                () -> transactions.finish(first, new LocalWebhookSender.SendResult("SUCCESS", 200, 1, new byte[0], false, null)));
        assertEquals(409, stale.getStatusCode().value());
        transactions.finish(second, new LocalWebhookSender.SendResult("SUCCESS", 200, 1, new byte[0], false, null));
        assertTrue(jdbc.sql("SELECT status='SUCCEEDED' AND attempt_count=2 AND lease_token IS NULL AND lease_expires_at IS NULL FROM public.deliveries WHERE id=:id")
                .param("id", id).query(Boolean.class).single());
        assertEquals(java.util.List.of("UNKNOWN", "SUCCESS"), jdbc.sql("SELECT outcome FROM public.delivery_attempts WHERE delivery_id=:id ORDER BY attempt_no").param("id", id).query(String.class).list());
    }

    @Test void expiredFifthAttemptEndsDeadWithoutResettingBudget() {
        long id = delivery(target());
        jdbc.sql("INSERT INTO public.delivery_attempts (delivery_id,attempt_no,outcome,http_status,finished_at) SELECT :id,g,'HTTP_ERROR',500,clock_timestamp() FROM generate_series(1,4) g").param("id", id).update();
        jdbc.sql("UPDATE public.deliveries SET attempt_count=4 WHERE id=:id").param("id", id).update();
        var claim = transactions.claim(1, id);
        assertEquals(5, claim.attemptCount());
        expire(id);
        assertEquals(1, transactions.recoverExpired(java.util.List.of(target())));
        assertTrue(jdbc.sql("SELECT status='DEAD' AND attempt_count=5 AND next_attempt_at IS NULL AND lease_token IS NULL AND lease_expires_at IS NULL FROM public.deliveries WHERE id=:id")
                .param("id", id).query(Boolean.class).single());
        assertThrows(org.springframework.web.server.ResponseStatusException.class, () -> transactions.claim(1, id));
        assertEquals(5L, jdbc.sql("SELECT count(*) FROM public.delivery_attempts WHERE delivery_id=:id").param("id", id).query(Long.class).single());
    }

    @Test void onlyOneConcurrentRecoveryClosesExpiredAttempt() throws Exception {
        long id = delivery(target());
        transactions.claim(1, id);
        expire(id);
        try (var executor = Executors.newFixedThreadPool(2)) {
            var calls = executor.invokeAll(java.util.List.of(
                    () -> transactions.recoverExpired(java.util.List.of(target())),
                    () -> transactions.recoverExpired(java.util.List.of(target()))));
            assertEquals(1, (int) calls.get(0).get() + (int) calls.get(1).get());
        }
        assertEquals(1L, jdbc.sql("SELECT count(*) FROM public.delivery_attempts WHERE delivery_id=:id AND recovery_reason='LEASE_EXPIRED'").param("id", id).query(Long.class).single());
    }

    @Test void wrongTokenCannotFinishCurrentUnexpiredAttempt() {
        long id = delivery(target());
        var claim = transactions.claim(1, id);
        var wrong = new DeliveryTransactions.Claim(claim.id(), claim.attemptId(), claim.targetUrl(), claim.payload(), claim.attemptCount(), java.util.UUID.randomUUID(), claim.endpointId(), claim.signingKeyId());
        var error = assertThrows(org.springframework.web.server.ResponseStatusException.class,
                () -> transactions.finish(wrong, new LocalWebhookSender.SendResult("SUCCESS", 200, 1, new byte[0], false, null)));
        assertEquals(409, error.getStatusCode().value());
        assertTrue(jdbc.sql("SELECT finished_at IS NULL AND outcome='UNKNOWN' FROM public.delivery_attempts WHERE id=:id").param("id", claim.attemptId()).query(Boolean.class).single());
    }

    @Test void recoveryRollsBackAttemptClosureIfReservationCannotBeSaved() {
        long id = delivery(target());
        transactions.claim(1, id);
        expire(id);
        jdbc.sql("ALTER TABLE public.deliveries ADD CONSTRAINT test_recovery_failure CHECK (status <> 'RETRY_WAIT') NOT VALID").update();
        try {
            assertThrows(org.springframework.dao.DataAccessException.class, () -> transactions.recoverExpired(java.util.List.of(target())));
            assertTrue(jdbc.sql("SELECT status='PROCESSING' AND attempt_count=1 AND lease_token IS NOT NULL FROM public.deliveries WHERE id=:id").param("id", id).query(Boolean.class).single());
            assertTrue(jdbc.sql("SELECT finished_at IS NULL AND recovery_reason IS NULL AND outcome='UNKNOWN' FROM public.delivery_attempts WHERE delivery_id=:id").param("id", id).query(Boolean.class).single());
        } finally { jdbc.sql("ALTER TABLE public.deliveries DROP CONSTRAINT test_recovery_failure").update(); }
    }

}
