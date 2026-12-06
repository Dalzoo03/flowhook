import dev.flowhook.FlowhookApplication;
import dev.flowhook.deliveries.DeliveryService;
import dev.flowhook.signing.SigningTestSupport;
import dev.flowhook.signing.WebhookSignature;
import java.io.OutputStream;
import java.io.PrintStream;
import java.nio.file.*;
import java.nio.file.attribute.PosixFilePermissions;
import java.security.MessageDigest;
import java.time.Clock;
import java.util.Base64;
import java.util.Map;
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
import tools.jackson.databind.json.JsonMapper;
import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@SpringBootTest(classes=FlowhookApplication.class,properties={"flowhook.delivery.local-receiver-enabled=true","flowhook.delivery.worker-enabled=false"})
@AutoConfigureMockMvc
@org.springframework.context.annotation.Import(dev.flowhook.test.TestAuthConfiguration.class)
@org.springframework.test.annotation.DirtiesContext(classMode=org.springframework.test.annotation.DirtiesContext.ClassMode.AFTER_CLASS)
@Testcontainers
class SigningKeyCutoverIntegrationTest {
    @Container static final PostgreSQLContainer postgres=new PostgreSQLContainer("postgres:17-bookworm");
    static Receiver receiver;
    static Path directory;
    static ReceiverStore store;
    @DynamicPropertySource static void properties(DynamicPropertyRegistry registry) throws Exception {
        directory=Files.createTempDirectory("flowhook-cutover-");
        var file=directory.resolve("master.key");Files.writeString(file,SigningTestSupport.KEY);
        Files.setPosixFilePermissions(file,PosixFilePermissions.fromString("rw-------"));
        store=new ReceiverStore(postgres.getJdbcUrl(),postgres.getUsername(),postgres.getPassword());store.migrate();
        receiver=Receiver.start(0,0,new PrintStream(OutputStream.nullOutputStream()),store,SigningTestSupport.SIGNER);
        registry.add("spring.datasource.url",postgres::getJdbcUrl);
        registry.add("spring.datasource.username",postgres::getUsername);
        registry.add("spring.datasource.password",postgres::getPassword);
        registry.add("flowhook.delivery.signing-key",()->SigningTestSupport.KEY);
        registry.add("flowhook.delivery.protection-key-directory",directory::toString);
        registry.add("flowhook.delivery.local-receiver-port",receiver::port);
    }
    @AfterAll static void close() throws Exception {
        if(receiver!=null) receiver.close();
        if(directory!=null) {Files.deleteIfExists(directory.resolve("master.key"));Files.deleteIfExists(directory);}
    }
    @Autowired JdbcClient jdbc;
    @Autowired MockMvc mvc;
    @Autowired JsonMapper json;
    @Autowired DeliveryService service;
    void event(String id) throws Exception {
        mvc.perform(post("/v1/events").contentType(MediaType.APPLICATION_JSON)
                .content("{\"eventId\":\""+id+"\",\"type\":\"demo\",\"data\":{}}"))
                .andExpect(status().isAccepted());
    }
    @Test void oldQueuedDeliveryAndNewDeliveryBothReachReceiverAfterOwnerCutover() throws Exception {
        String path="/api/projects/1/endpoints/1/signing-keys";
        String url="http://127.0.0.1:"+receiver.port()+"/webhooks";
        mvc.perform(post("/api/projects/1/endpoints").contentType(MediaType.APPLICATION_JSON)
                .content(json.writeValueAsString(Map.of("name","legacy","url",url,"eventType","demo"))))
                .andExpect(status().isCreated()).andExpect(jsonPath("$.active").value(true));
        event("before-prepare");
        jdbc.sql("INSERT INTO signing_protection_keys VALUES('master',:fp)")
                .param("fp",MessageDigest.getInstance("SHA-256").digest(new byte[32])).update();
        jdbc.sql("UPDATE endpoint_signing_configuration SET enabled=true,cutover_enabled=true,protection_key_id='master'").update();
        var prepared=json.readTree(mvc.perform(post(path)).andExpect(status().isCreated()).andReturn().getResponse().getContentAsString());
        assertEquals("SUCCEEDED",service.sendOnce(1,1).status());
        event("old-queued");
        int port=receiver.port();receiver.close();
        var newId=prepared.get("signingKeyId").asString();
        var signer=new WebhookSignature(Base64.getDecoder().decode(prepared.get("signingKey").asString()),Clock.systemUTC());
        receiver=Receiver.start(port,0,new PrintStream(OutputStream.nullOutputStream()),store,
                new ReceiverKeys(SigningTestSupport.SIGNER,Map.of(newId,signer)));
        var activate=new dev.flowhook.endpoints.ActivateSigningKeyRequest(java.util.UUID.fromString(newId),null,url,true);
        mvc.perform(post(path+"/activate").contentType(MediaType.APPLICATION_JSON).content(json.writeValueAsString(activate)))
                .andExpect(status().isOk()).andExpect(jsonPath("$.active").value(true));
        event("new-queued");
        assertEquals("SUCCEEDED",service.sendOnce(1,2).status());
        assertEquals("SUCCEEDED",service.sendOnce(1,3).status());
        assertEquals(2L,jdbc.sql("SELECT count(*) FROM deliveries WHERE signing_key_id IS NULL AND status='SUCCEEDED'").query(Long.class).single());
        assertEquals(newId,jdbc.sql("SELECT signing_key_id::text FROM deliveries WHERE id=3").query(String.class).single());
        assertEquals(3L,jdbc.sql("SELECT count(*) FROM demo_receiver.business_effects").query(Long.class).single());
        assertEquals(3L,jdbc.sql("SELECT count(*) FROM demo_receiver.receipts WHERE receipt_count=1").query(Long.class).single());
    }
}
