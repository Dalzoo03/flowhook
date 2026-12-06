import java.io.OutputStream;
import java.io.PrintStream;
import java.time.Duration;
import dev.flowhook.FlowhookApplication;
import org.junit.jupiter.api.*;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;

import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest(classes = FlowhookApplication.class)
@ActiveProfiles("local")
@AutoConfigureMockMvc
@org.springframework.context.annotation.Import(dev.flowhook.test.TestAuthConfiguration.class)
@Testcontainers
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
class FlowHookReceiverIntegrationTest {
    @Container static final PostgreSQLContainer postgres = new PostgreSQLContainer("postgres:17-bookworm");
    static Receiver receiver;
    static final String KEY_ID="00000000-0000-0000-0000-000000000007";
    static final byte[] ENDPOINT_KEY=endpointKey();
    static final java.nio.file.Path PROTECTION_DIRECTORY=protectionDirectory();
    static byte[] endpointKey() { byte[] bytes=new byte[32]; java.util.Arrays.fill(bytes,(byte)7); return bytes; }
    static java.nio.file.Path protectionDirectory() {
        try {
            var directory=java.nio.file.Files.createTempDirectory("flowhook-receiver-integration-");
            var file=directory.resolve("master.key");
            java.nio.file.Files.writeString(file,dev.flowhook.signing.SigningTestSupport.KEY);
            java.nio.file.Files.setPosixFilePermissions(file,java.nio.file.attribute.PosixFilePermissions.fromString("rw-------"));
            return directory;
        } catch(java.io.IOException error) { throw new ExceptionInInitializerError(error); }
    }
    static ReceiverKeys keys() {
        return new ReceiverKeys(dev.flowhook.signing.SigningTestSupport.SIGNER,java.util.Map.of(KEY_ID,
                new dev.flowhook.signing.WebhookSignature(ENDPOINT_KEY,java.time.Clock.systemUTC())));
    }

    @DynamicPropertySource static void properties(DynamicPropertyRegistry registry) throws Exception {
        var store = new ReceiverStore(postgres.getJdbcUrl(), postgres.getUsername(), postgres.getPassword());
        store.migrate();
        receiver = Receiver.start(0, 8000, new PrintStream(OutputStream.nullOutputStream()), store, keys());
        registry.add("flowhook.delivery.protection-key-directory",PROTECTION_DIRECTORY::toString);
        registry.add("flowhook.delivery.signing-key", () -> dev.flowhook.signing.SigningTestSupport.KEY);
        registry.add("spring.datasource.url", postgres::getJdbcUrl);
        registry.add("spring.datasource.username", postgres::getUsername);
        registry.add("spring.datasource.password", postgres::getPassword);
        registry.add("flowhook.delivery.local-receiver-port", receiver::port);
    }

    @AfterAll static void close() throws Exception {
        if(receiver!=null) receiver.close();
        java.nio.file.Files.deleteIfExists(PROTECTION_DIRECTORY.resolve("master.key"));
        java.nio.file.Files.deleteIfExists(PROTECTION_DIRECTORY);
    }
    @Autowired MockMvc mvc;
    @Autowired JdbcClient jdbc;

    @BeforeEach void reset() {
        jdbc.sql("TRUNCATE public.events,public.endpoints,public.signing_protection_keys RESTART IDENTITY CASCADE").update();
        jdbc.sql("INSERT INTO endpoint_signing_configuration(singleton,enabled) VALUES(true,false)").update();
        jdbc.sql("TRUNCATE demo_receiver.receipts,demo_receiver.business_effects CASCADE").update();
    }

    @Test void pinnedKeyReachesRealReceiverAndSurvivesReceiverRestart() throws Exception {
        String url="http://127.0.0.1:"+receiver.port()+"/webhooks";
        mvc.perform(post("/api/projects/1/endpoints").contentType(MediaType.APPLICATION_JSON)
                .content("{\"name\":\"keyed\",\"url\":\""+url+"\",\"eventType\":\"demo.keyed\"}"))
                .andExpect(status().isCreated());
        var encrypted=new dev.flowhook.signing.SigningKeyCipher(new byte[32]).encrypt(ENDPOINT_KEY,
                "flowhook:endpoint-key:v1:1:1:"+KEY_ID+":master");
        jdbc.sql("INSERT INTO signing_protection_keys VALUES('master',:fp)").param("fp",java.security.MessageDigest.getInstance("SHA-256").digest(new byte[32])).update();
        jdbc.sql("INSERT INTO endpoint_signing_keys(id,endpoint_id,protection_key_id,nonce,ciphertext) VALUES(CAST(:id AS uuid),1,'master',:nonce,:cipher)")
                .param("id",KEY_ID).param("nonce",encrypted.nonce()).param("cipher",encrypted.ciphertext()).update();
        jdbc.sql("UPDATE endpoints SET current_signing_key_id=CAST(:id AS uuid)").param("id",KEY_ID).update();
        mvc.perform(post("/v1/events").contentType(MediaType.APPLICATION_JSON)
                .content("{\"eventId\":\"keyed-001\",\"type\":\"demo.keyed\",\"data\":{}}"))
                .andExpect(status().isAccepted());
        long deadline=System.nanoTime()+Duration.ofSeconds(10).toNanos();
        while(!jdbc.sql("SELECT status='SUCCEEDED' FROM deliveries").query(Boolean.class).single()) {
            if(System.nanoTime()>=deadline) fail("Keyed delivery failed");
            Thread.sleep(50);
        }
        String payload=jdbc.sql("SELECT payload::text FROM deliveries").query(String.class).single();
        int port=receiver.port(); receiver.close();
        var store=new ReceiverStore(postgres.getJdbcUrl(),postgres.getUsername(),postgres.getPassword());
        receiver=Receiver.start(port,8000,new PrintStream(OutputStream.nullOutputStream()),store,keys());
        var signer=new dev.flowhook.signing.WebhookSignature(ENDPOINT_KEY,java.time.Clock.systemUTC());
        var signed=signer.sign("1",payload.getBytes(java.nio.charset.StandardCharsets.UTF_8));
        var request=java.net.http.HttpRequest.newBuilder(java.net.URI.create(url)).header("Content-Type","application/json")
                .header("X-FlowHook-Delivery-Id","1").header("X-FlowHook-Key-Id",KEY_ID)
                .header("X-FlowHook-Timestamp",signed.timestamp()).header("X-FlowHook-Signature",signed.signature())
                .POST(java.net.http.HttpRequest.BodyPublishers.ofString(payload)).build();
        try(var client=java.net.http.HttpClient.newHttpClient()) {
            assertEquals(200,client.send(request,java.net.http.HttpResponse.BodyHandlers.ofString()).statusCode());
        }
        assertEquals(2,jdbc.sql("SELECT receipt_count FROM demo_receiver.receipts").query(Integer.class).single());
        assertEquals(1L,jdbc.sql("SELECT count(*) FROM demo_receiver.business_effects").query(Long.class).single());
    }

    @Test void timeoutThenAutomaticRetryReceivesTwiceButAppliesBusinessOnce() throws Exception {
        String url = "http://127.0.0.1:" + receiver.port() + "/webhooks?mode=delay";
        mvc.perform(post("/api/projects/1/endpoints").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"name\":\"idempotent receiver\",\"url\":\"" + url + "\",\"eventType\":\"demo.idempotent\"}"))
                .andExpect(status().isCreated());
        mvc.perform(post("/v1/events").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"eventId\":\"idempotent-001\",\"type\":\"demo.idempotent\",\"data\":{\"orderId\":7001}}"))
                .andExpect(status().isAccepted());
        long deadline = System.nanoTime() + Duration.ofSeconds(25).toNanos();
        while (!jdbc.sql("SELECT status='SUCCEEDED' FROM public.deliveries").query(Boolean.class).single()) {
            if (System.nanoTime() >= deadline) fail("Automatic retry did not succeed");
            Thread.sleep(50);
        }
        assertEquals(2, jdbc.sql("SELECT attempt_count FROM public.deliveries").query(Integer.class).single());
        assertEquals(java.util.List.of("TIMEOUT", "SUCCESS"), jdbc.sql("SELECT outcome FROM public.delivery_attempts ORDER BY attempt_no").query(String.class).list());
        assertEquals(1L, jdbc.sql("SELECT count(*) FROM demo_receiver.receipts").query(Long.class).single());
        assertEquals(2, jdbc.sql("SELECT receipt_count FROM demo_receiver.receipts").query(Integer.class).single());
        assertEquals(1L, jdbc.sql("SELECT count(*) FROM demo_receiver.business_effects").query(Long.class).single());
        assertTrue(jdbc.sql("SELECT r.delivery_id=d.id::text FROM demo_receiver.receipts r CROSS JOIN public.deliveries d").query(Boolean.class).single());
    }
}
