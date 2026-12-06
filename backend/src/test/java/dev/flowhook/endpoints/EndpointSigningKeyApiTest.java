package dev.flowhook.endpoints;

import dev.flowhook.deliveries.DeliverySigningKeys;
import dev.flowhook.signing.SigningKeyCipher;
import java.nio.file.*;
import java.nio.file.attribute.PosixFilePermissions;
import java.security.MessageDigest;
import java.util.Base64;
import java.util.UUID;
import org.junit.jupiter.api.*;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.test.web.servlet.MockMvc;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;
import tools.jackson.databind.json.JsonMapper;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.*;

@SpringBootTest
@AutoConfigureMockMvc
@org.springframework.context.annotation.Import(dev.flowhook.test.TestAuthConfiguration.class)
@org.springframework.test.annotation.DirtiesContext(classMode=org.springframework.test.annotation.DirtiesContext.ClassMode.AFTER_CLASS)
@Testcontainers
class EndpointSigningKeyApiTest {
    @Container static final PostgreSQLContainer postgres=new PostgreSQLContainer("postgres:17-bookworm");
    static final Path directory=directory();
    static Path directory() {
        try { return Files.createTempDirectory("flowhook-b1-"); }
        catch(java.io.IOException e) { throw new ExceptionInInitializerError(e); }
    }
    @DynamicPropertySource static void properties(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url",postgres::getJdbcUrl);
        registry.add("spring.datasource.username",postgres::getUsername);
        registry.add("spring.datasource.password",postgres::getPassword);
        registry.add("flowhook.delivery.protection-key-directory",directory::toString);
    }
    @Autowired JdbcClient jdbc;
    @Autowired MockMvc mvc;
    @Autowired JsonMapper json;
    @MockitoSpyBean DeliverySigningKeys signingKeys;
    static final String PATH="/api/projects/1/endpoints";
    static final String BODY="{\"name\":\"secure\",\"url\":\"https://partner.example.com/webhooks\",\"eventType\":\"demo\"}";

    @BeforeEach void reset() throws Exception {
        jdbc.sql("TRUNCATE public.events,public.endpoints,public.signing_protection_keys RESTART IDENTITY CASCADE").update();
        jdbc.sql("INSERT INTO signing_protection_keys VALUES('master',:fp)").param("fp",MessageDigest.getInstance("SHA-256").digest(new byte[32])).update();
        jdbc.sql("INSERT INTO endpoint_signing_configuration(singleton,enabled,protection_key_id,cutover_enabled) VALUES(true,true,'master',true)").update();
        Files.writeString(directory.resolve("master.key"),Base64.getEncoder().encodeToString(new byte[32]));
        Files.setPosixFilePermissions(directory.resolve("master.key"),PosixFilePermissions.fromString("rw-------"));
    }
    @AfterAll static void close() throws Exception {
        Files.deleteIfExists(directory.resolve("master.key"));Files.deleteIfExists(directory);
    }
    String create() throws Exception {
        return mvc.perform(post(PATH).contentType(MediaType.APPLICATION_JSON).content(BODY))
                .andExpect(status().isCreated()).andExpect(header().string("Cache-Control","no-store"))
                .andExpect(jsonPath("$.active").value(false)).andReturn().getResponse().getContentAsString();
    }
    @Test void issuesOnceEncryptsPerEndpointAndNeverListsRawKey() throws Exception {
        var first=json.readTree(create());var second=json.readTree(create());
        String secret=first.get("signingKey").asString(); UUID keyId=UUID.fromString(first.get("signingKeyId").asString());
        assertEquals(32,Base64.getDecoder().decode(secret).length);
        assertFalse(new EndpointCreated(new Endpoint(1,1,"secure","https://partner.example.com/webhooks","demo",false,keyId,null),secret).toString().contains(secret));
        assertNotEquals(secret,second.get("signingKey").asString());
        var stored=jdbc.sql("SELECT nonce,ciphertext FROM endpoint_signing_keys WHERE id=:id").param("id",keyId)
                .query((rs,row)->new SigningKeyCipher.EncryptedKey(rs.getBytes(1),rs.getBytes(2))).single();
        assertArrayEquals(Base64.getDecoder().decode(secret),new SigningKeyCipher(new byte[32]).decrypt(stored,
                "flowhook:endpoint-key:v1:1:1:"+keyId+":master"));
        String list=mvc.perform(get(PATH)).andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        assertFalse(list.contains(secret));assertFalse(list.contains("\"signingKey\""));assertTrue(list.contains(keyId.toString()));
        String updated=mvc.perform(patch(PATH+"/1").contentType(MediaType.APPLICATION_JSON)
                .content(BODY.substring(0,BODY.length()-1)+",\"active\":false}"))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        assertFalse(updated.contains(secret));assertFalse(updated.contains("\"signingKey\""));
    }
    @Test void inactiveExcludesEventsUntilExplicitActivation() throws Exception {
        var created=json.readTree(create());String keyId=created.get("signingKeyId").asString();
        mvc.perform(post("/v1/events").contentType(MediaType.APPLICATION_JSON)
                .content("{\"eventId\":\"before\",\"type\":\"demo\",\"data\":{}}"))
                .andExpect(status().isAccepted()).andExpect(jsonPath("$.matchedDeliveryCount").value(0));
        mvc.perform(patch(PATH+"/1").contentType(MediaType.APPLICATION_JSON)
                .content(BODY.substring(0,BODY.length()-1)+",\"active\":true}"))
                .andExpect(status().isOk());
        mvc.perform(post("/v1/events").contentType(MediaType.APPLICATION_JSON)
                .content("{\"eventId\":\"after\",\"type\":\"demo\",\"data\":{}}"))
                .andExpect(status().isAccepted()).andExpect(jsonPath("$.matchedDeliveryCount").value(1));
        assertEquals(keyId,jdbc.sql("SELECT signing_key_id::text FROM deliveries").query(String.class).single());
    }
    @Test void badOrMissingProtectionRollsBackEndpointAndKey() throws Exception {
        Files.delete(directory.resolve("master.key"));
        mvc.perform(post(PATH).contentType(MediaType.APPLICATION_JSON).content(BODY)).andExpect(status().isServiceUnavailable());
        byte[] wrong=new byte[32];wrong[0]=1;
        Files.writeString(directory.resolve("master.key"),Base64.getEncoder().encodeToString(wrong));
        mvc.perform(post(PATH).contentType(MediaType.APPLICATION_JSON).content(BODY)).andExpect(status().isServiceUnavailable());
        assertEquals(0L,jdbc.sql("SELECT count(*) FROM endpoints").query(Long.class).single());
        assertEquals(0L,jdbc.sql("SELECT count(*) FROM endpoint_signing_keys").query(Long.class).single());
        mvc.perform(get("/actuator/health/readiness")).andExpect(status().isServiceUnavailable());
    }
    @Test void nonceCollisionsRetryWithoutAbortingTransaction() throws Exception {
        collisionFixture();
        doReturn(new SigningKeyCipher.EncryptedKey(new byte[12],new byte[48])).doCallRealMethod()
                .when(signingKeys).encrypt(anyString(),any(byte[].class),anyString());
        create();
        verify(signingKeys,times(2)).encrypt(anyString(),any(byte[].class),anyString());
        assertEquals(2L,jdbc.sql("SELECT count(*) FROM endpoint_signing_keys").query(Long.class).single());
    }
    @Test void repeatedNonceCollisionRollsBackNewEndpoint() throws Exception {
        collisionFixture();
        doReturn(new SigningKeyCipher.EncryptedKey(new byte[12],new byte[48]))
                .when(signingKeys).encrypt(anyString(),any(byte[].class),anyString());
        mvc.perform(post(PATH).contentType(MediaType.APPLICATION_JSON).content(BODY)).andExpect(status().isServiceUnavailable());
        verify(signingKeys,times(3)).encrypt(anyString(),any(byte[].class),anyString());
        assertEquals(1L,jdbc.sql("SELECT count(*) FROM endpoints").query(Long.class).single());
        assertEquals(1L,jdbc.sql("SELECT count(*) FROM endpoint_signing_keys").query(Long.class).single());
    }
    void collisionFixture() {
        jdbc.sql("INSERT INTO endpoints(project_id,name,url,event_type) VALUES(1,'old','https://old.example.com','old')").update();
        jdbc.sql("INSERT INTO endpoint_signing_keys VALUES(:id,1,'master',:nonce,:cipher,clock_timestamp())")
                .param("id",UUID.randomUUID()).param("nonce",new byte[12]).param("cipher",new byte[48]).update();
    }
    @Test void sameProtectionKeyCannotBeRegisteredUnderAnotherId() {
        assertThrows(org.springframework.dao.DataIntegrityViolationException.class,() -> jdbc.sql(
                "INSERT INTO signing_protection_keys SELECT 'alias',fingerprint FROM signing_protection_keys WHERE id='master'").update());
        assertEquals(1L,jdbc.sql("SELECT count(*) FROM signing_protection_keys").query(Long.class).single());
    }

    @Test void missingTransitionStateNeverFallsBackToLegacy() throws Exception {
        jdbc.sql("DELETE FROM endpoint_signing_configuration").update();
        mvc.perform(post(PATH).contentType(MediaType.APPLICATION_JSON).content(BODY)).andExpect(status().isServiceUnavailable());
        mvc.perform(get("/actuator/health/readiness")).andExpect(status().isServiceUnavailable());
        assertEquals(0L,jdbc.sql("SELECT count(*) FROM endpoints").query(Long.class).single());
    }

    @Test void preparedKeyWithMissingProtectionKeyBlocksReadiness() throws Exception {
        create();
        mvc.perform(get("/actuator/health/readiness")).andExpect(status().isOk());
        var key=UUID.randomUUID();
        jdbc.sql("INSERT INTO signing_protection_keys VALUES('p1',:fp)").param("fp",MessageDigest.getInstance("SHA-256").digest(new byte[]{1})).update();
        jdbc.sql("INSERT INTO endpoint_signing_keys VALUES(:id,1,'p1',:nonce,:cipher,clock_timestamp())")
                .param("id",key).param("nonce",new byte[12]).param("cipher",new byte[48]).update();
        jdbc.sql("UPDATE endpoints SET prepared_signing_key_id=:id WHERE id=1").param("id",key).update();
        jdbc.sql("UPDATE endpoint_signing_configuration SET protection_key_id='master'").update();
        mvc.perform(get("/actuator/health/readiness")).andExpect(status().isServiceUnavailable());
    }

    String prepare(long id) throws Exception {
        return mvc.perform(post(PATH+"/"+id+"/signing-keys"))
                .andExpect(status().isCreated()).andExpect(header().string("Cache-Control","no-store"))
                .andReturn().getResponse().getContentAsString();
    }
    String activationBody(tools.jackson.databind.JsonNode prepared,boolean ready) {
        var body=new java.util.LinkedHashMap<String,Object>();
        body.put("signingKeyId",prepared.get("signingKeyId").asString());
        var previous=prepared.get("expectedCurrentKeyId");
        body.put("expectedCurrentKeyId",previous.isNull()?null:previous.asString());
        body.put("expectedUrl",prepared.get("expectedUrl").asString());body.put("receiverReady",ready);
        return json.writeValueAsString(body);
    }
    void event(String id) throws Exception {
        mvc.perform(post("/v1/events").contentType(MediaType.APPLICATION_JSON)
                .content("{\"eventId\":\""+id+"\",\"type\":\"demo\",\"data\":{}}"))
                .andExpect(status().isAccepted());
    }
    @Test void legacyPreparationAndCutoverKeepOldDeliveriesAndActiveState() throws Exception {
        jdbc.sql("INSERT INTO endpoints(project_id,name,url,event_type) VALUES(1,'legacy','https://partner.example.com/webhooks','demo')").update();
        event("before");
        var prepared=json.readTree(prepare(1));
        assertTrue(prepared.get("expectedCurrentKeyId").isNull());
        String secret=prepared.get("signingKey").asString(),key=prepared.get("signingKeyId").asString();
        assertFalse(new PreparedSigningKey(UUID.fromString(key),null,"https://partner.example.com/webhooks",secret).toString().contains(secret));
        assertEquals(32,Base64.getDecoder().decode(secret).length);
        event("prepared");
        assertEquals(2L,jdbc.sql("SELECT count(*) FROM deliveries WHERE signing_key_id IS NULL").query(Long.class).single());
        String listing=mvc.perform(get(PATH)).andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        assertFalse(listing.contains(secret));assertTrue(listing.contains(key));
        mvc.perform(post(PATH+"/1/signing-keys/activate").contentType(MediaType.APPLICATION_JSON).content(activationBody(prepared,true)))
                .andExpect(status().isOk()).andExpect(jsonPath("$.active").value(true))
                .andExpect(jsonPath("$.signingKeyId").value(key)).andExpect(jsonPath("$.preparedSigningKeyId").doesNotExist());
        event("after");
        assertEquals(key,jdbc.sql("SELECT d.signing_key_id::text FROM deliveries d JOIN events e ON e.id=d.event_id WHERE e.event_id='after'").query(String.class).single());
        assertEquals(2L,jdbc.sql("SELECT count(*) FROM deliveries WHERE signing_key_id IS NULL").query(Long.class).single());
        mvc.perform(post(PATH+"/1/signing-keys/activate").contentType(MediaType.APPLICATION_JSON).content(activationBody(prepared,true))).andExpect(status().isOk());
    }
    @Test void lostKeyCanBeRepreparedButStaleCandidateCannotActivate() throws Exception {
        var original=json.readTree(create());String current=original.get("signingKeyId").asString();
        var lost=json.readTree(prepare(1));var replacement=json.readTree(prepare(1));
        mvc.perform(post(PATH+"/1/signing-keys/activate").contentType(MediaType.APPLICATION_JSON).content(activationBody(lost,true))).andExpect(status().isConflict());
        mvc.perform(post(PATH+"/1/signing-keys/activate").contentType(MediaType.APPLICATION_JSON).content(activationBody(replacement,false))).andExpect(status().isBadRequest());
        assertEquals(current,jdbc.sql("SELECT current_signing_key_id::text FROM endpoints").query(String.class).single());
        mvc.perform(post(PATH+"/1/signing-keys/activate").contentType(MediaType.APPLICATION_JSON).content(activationBody(replacement,true)))
                .andExpect(status().isOk()).andExpect(jsonPath("$.active").value(false));
        assertEquals(3L,jdbc.sql("SELECT count(*) FROM endpoint_signing_keys").query(Long.class).single());
        var next=json.readTree(prepare(1));
        mvc.perform(post(PATH+"/1/signing-keys/activate").contentType(MediaType.APPLICATION_JSON).content(activationBody(replacement,true))).andExpect(status().isOk());
        assertEquals(next.get("signingKeyId").asString(),jdbc.sql("SELECT prepared_signing_key_id::text FROM endpoints").query(String.class).single());
    }
    @Test void changedUrlOrInvalidCandidateNeverSwitchesCurrentKey() throws Exception {
        var created=json.readTree(create());String current=created.get("signingKeyId").asString();var prepared=json.readTree(prepare(1));
        jdbc.sql("UPDATE endpoints SET url='https://changed.example.com/hooks'").update();
        mvc.perform(post(PATH+"/1/signing-keys/activate").contentType(MediaType.APPLICATION_JSON).content(activationBody(prepared,true))).andExpect(status().isConflict());
        jdbc.sql("UPDATE endpoints SET url='https://partner.example.com/webhooks'").update();
        Files.delete(directory.resolve("master.key"));
        mvc.perform(post(PATH+"/1/signing-keys/activate").contentType(MediaType.APPLICATION_JSON).content(activationBody(prepared,true))).andExpect(status().isServiceUnavailable());
        Files.writeString(directory.resolve("master.key"),Base64.getEncoder().encodeToString(new byte[32]));
        Files.setPosixFilePermissions(directory.resolve("master.key"),PosixFilePermissions.fromString("rw-------"));
        jdbc.sql("UPDATE endpoint_signing_keys SET ciphertext=set_byte(ciphertext,0,get_byte(ciphertext,0)#1) WHERE id=CAST(:id AS uuid)")
                .param("id",prepared.get("signingKeyId").asString()).update();
        mvc.perform(post(PATH+"/1/signing-keys/activate").contentType(MediaType.APPLICATION_JSON).content(activationBody(prepared,true))).andExpect(status().isConflict());
        assertEquals(current,jdbc.sql("SELECT current_signing_key_id::text FROM endpoints").query(String.class).single());
    }
    @Test void preparationAndActivationKeepOwnerCsrfAndModeGuards() throws Exception {
        create();var prepared=json.readTree(prepare(1));
        mvc.perform(post(PATH+"/1/signing-keys").with(user("other"))).andExpect(status().isNotFound());
        mvc.perform(post(PATH+"/1/signing-keys").with(csrf().useInvalidToken())).andExpect(status().isForbidden());
        mvc.perform(post(PATH+"/1/signing-keys/activate").with(user("other")).contentType(MediaType.APPLICATION_JSON).content(activationBody(prepared,true))).andExpect(status().isNotFound());
        mvc.perform(post(PATH+"/1/signing-keys/activate").with(csrf().useInvalidToken()).contentType(MediaType.APPLICATION_JSON).content(activationBody(prepared,true))).andExpect(status().isForbidden());
        jdbc.sql("UPDATE endpoint_signing_configuration SET enabled=false,cutover_enabled=false").update();
        mvc.perform(post(PATH+"/1/signing-keys")).andExpect(status().isConflict());
        mvc.perform(post(PATH+"/1/signing-keys/activate").contentType(MediaType.APPLICATION_JSON).content(activationBody(prepared,true))).andExpect(status().isConflict());
    }

    @Test void cutoverGateRemainsClosedWhileNewIssuanceCanStayOpen() throws Exception {
        var created=json.readTree(create());
        jdbc.sql("UPDATE endpoint_signing_configuration SET cutover_enabled=false").update();
        mvc.perform(post(PATH+"/1/signing-keys")).andExpect(status().isConflict());
        var request=new ActivateSigningKeyRequest(UUID.fromString(created.get("signingKeyId").asString()),null,
                "https://partner.example.com/webhooks",true);
        mvc.perform(post(PATH+"/1/signing-keys/activate").contentType(MediaType.APPLICATION_JSON).content(json.writeValueAsString(request)))
                .andExpect(status().isConflict());
        assertEquals(1L,jdbc.sql("SELECT count(*) FROM endpoint_signing_keys").query(Long.class).single());
    }

    @Test void foreignCandidateAndStaleExpectedKeyAreRejected() throws Exception {
        var first=json.readTree(create());create();
        var own=json.readTree(prepare(1));var other=json.readTree(prepare(2));
        var foreign=new ActivateSigningKeyRequest(UUID.fromString(other.get("signingKeyId").asString()),
                UUID.fromString(first.get("signingKeyId").asString()),own.get("expectedUrl").asString(),true);
        mvc.perform(post(PATH+"/1/signing-keys/activate").contentType(MediaType.APPLICATION_JSON).content(json.writeValueAsString(foreign)))
                .andExpect(status().isConflict());
        var stale=new ActivateSigningKeyRequest(UUID.fromString(own.get("signingKeyId").asString()),UUID.randomUUID(),own.get("expectedUrl").asString(),true);
        mvc.perform(post(PATH+"/1/signing-keys/activate").contentType(MediaType.APPLICATION_JSON).content(json.writeValueAsString(stale)))
                .andExpect(status().isConflict());
        assertThrows(org.springframework.dao.DataIntegrityViolationException.class,()->jdbc.sql("UPDATE endpoints SET prepared_signing_key_id=CAST(:id AS uuid) WHERE id=1")
                .param("id",other.get("signingKeyId").asString()).update());
        assertEquals(first.get("signingKeyId").asString(),jdbc.sql("SELECT current_signing_key_id::text FROM endpoints WHERE id=1").query(String.class).single());
    }

    @Test void settingsUpdateWaitsForCutoverAndCannotRestoreOldKey() throws Exception {
        create();var newKey=UUID.randomUUID();
        var encrypted=signingKeys.encrypt("master",new byte[32],"flowhook:endpoint-key:v1:1:1:"+newKey+":master");
        jdbc.sql("INSERT INTO endpoint_signing_keys VALUES(:id,1,'master',:nonce,:cipher,clock_timestamp())")
                .param("id",newKey).param("nonce",encrypted.nonce()).param("cipher",encrypted.ciphertext()).update();
        try(var executor=java.util.concurrent.Executors.newSingleThreadExecutor();
            var connection=java.sql.DriverManager.getConnection(postgres.getJdbcUrl(),postgres.getUsername(),postgres.getPassword())) {
            connection.setAutoCommit(false);
            try(var sql=connection.createStatement()) {sql.execute("SELECT pg_advisory_xact_lock(1)");}
            var update=executor.submit(()->mvc.perform(patch(PATH+"/1").contentType(MediaType.APPLICATION_JSON)
                    .content(BODY.substring(0,BODY.length()-1)+",\"active\":false}")).andReturn().getResponse().getStatus());
            long deadline=System.nanoTime()+java.time.Duration.ofSeconds(5).toNanos();
            boolean waiting=false;
            while(!update.isDone() && System.nanoTime()<deadline) {
                waiting=jdbc.sql("SELECT EXISTS(SELECT 1 FROM pg_locks WHERE locktype='advisory' AND NOT granted)").query(Boolean.class).single();
                if(waiting) break;
                Thread.sleep(10);
            }
            assertTrue(waiting,"Endpoint update must serialize with an in-progress project key cutover");
            try(var sql=connection.prepareStatement("UPDATE endpoints SET current_signing_key_id=? WHERE id=1")) {sql.setObject(1,newKey);sql.executeUpdate();}
            connection.commit();
            assertEquals(200,update.get(5,java.util.concurrent.TimeUnit.SECONDS));
        }
        assertEquals(newKey,jdbc.sql("SELECT current_signing_key_id FROM endpoints").query(UUID.class).single());
    }

    @Test void ownershipAndCsrfStillGuardIssuance() throws Exception {
        mvc.perform(post(PATH).with(user("other")).contentType(MediaType.APPLICATION_JSON).content(BODY)).andExpect(status().isNotFound());
        mvc.perform(post(PATH).with(csrf().useInvalidToken()).contentType(MediaType.APPLICATION_JSON).content(BODY)).andExpect(status().isForbidden());
        assertEquals(0L,jdbc.sql("SELECT count(*) FROM endpoints").query(Long.class).single());
        assertEquals(0L,jdbc.sql("SELECT count(*) FROM endpoint_signing_keys").query(Long.class).single());
    }
}
