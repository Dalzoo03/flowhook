package dev.flowhook.deliveries;

import java.util.concurrent.Callable;
import java.util.concurrent.Executors;
import org.junit.jupiter.api.*;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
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
@SpringBootTest
@AutoConfigureMockMvc
@Import(dev.flowhook.test.TestAuthConfiguration.class)
@Testcontainers
class DeliveryManagementTest {
    @Container static final PostgreSQLContainer postgres=new PostgreSQLContainer("postgres:17-bookworm");
    @DynamicPropertySource static void properties(DynamicPropertyRegistry r) {
        r.add("spring.datasource.url",postgres::getJdbcUrl);
        r.add("spring.datasource.username",postgres::getUsername);
        r.add("spring.datasource.password",postgres::getPassword);
    }
    @Autowired JdbcClient jdbc;
    @Autowired MockMvc mvc;
    @Autowired DeliveryReplays replays;
    @Autowired DeliveryTransactions transactions;
    @BeforeEach void reset() {
        jdbc.sql("TRUNCATE public.events,public.endpoints RESTART IDENTITY CASCADE").update();
    }
    private long seed(String status) {
        long ep=jdbc.sql("INSERT INTO public.endpoints(project_id,name,url,event_type) VALUES(1,'test','https://old.example.com','demo') RETURNING id").query(Long.class).single();
        long event=jdbc.sql("INSERT INTO public.events(project_id,event_id,type,data,matched_delivery_count) VALUES(1,:event,'demo','{\"x\":1}',1) RETURNING id").param("event","event-"+ep).query(Long.class).single();
        return jdbc.sql("INSERT INTO public.deliveries(event_id,endpoint_id,target_url,payload,status) VALUES(:event,:ep,'https://old.example.com','{\"x\":1}',:status) RETURNING id")
                .param("event",event).param("ep",ep).param("status",status).query(Long.class).single();
    }
    private org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder replay(long id,String key,long version,String reason) {
        return post("/api/projects/1/deliveries/"+id+"/replays").header("Idempotency-Key",key).contentType(MediaType.APPLICATION_JSON)
                .content("{\"expectedVersion\":"+version+",\"reason\":\""+reason+"\"}");
    }
    @Test void paginatesFiltersAndShowsFrozenPayloadCurrentUrlAndBinaryAttempts() throws Exception {
        long first=seed("DEAD"); seed("PENDING");
        jdbc.sql("UPDATE public.endpoints SET url='https://new.example.com'").update();
        jdbc.sql("INSERT INTO public.delivery_attempts(delivery_id,attempt_no,outcome,response_body,response_truncated) VALUES(:id,1,'HTTP_ERROR',decode('00ff80','hex'),true)").param("id",first).update();
        mvc.perform(get("/api/projects/1/deliveries?size=1")).andExpect(status().isOk()).andExpect(jsonPath("$.hasNext").value(true)).andExpect(jsonPath("$.content.length()").value(1));
        mvc.perform(get("/api/projects/1/deliveries?status=DEAD&endpointId=1&eventId=event-1")).andExpect(status().isOk()).andExpect(jsonPath("$.content[0].id").value(first)).andExpect(jsonPath("$.hasNext").value(false));
        mvc.perform(get("/api/projects/1/deliveries/"+first)).andExpect(status().isOk())
                .andExpect(jsonPath("$.delivery.targetUrl").value("https://old.example.com"))
                .andExpect(jsonPath("$.delivery.currentEndpointUrl").value("https://new.example.com"))
                .andExpect(jsonPath("$.delivery.payload.x").value(1)).andExpect(jsonPath("$.event.data.x").value(1))
                .andExpect(jsonPath("$.attempts[0].responseBodyBase64").value("AP+A")).andExpect(jsonPath("$.attempts[0].responseTruncated").value(true));
        mvc.perform(get("/api/projects/1/events?size=1")).andExpect(status().isOk()).andExpect(jsonPath("$.hasNext").value(true));
        mvc.perform(get("/api/projects/1/events/1")).andExpect(status().isOk()).andExpect(jsonPath("$.event.data.x").value(1)).andExpect(jsonPath("$.deliveries[0].id").value(first));
        mvc.perform(get("/api/projects/1/deliveries?size=101")).andExpect(status().isBadRequest());
        mvc.perform(get("/api/projects/1/deliveries?status=bogus")).andExpect(status().isBadRequest());
        mvc.perform(get("/api/projects/1/events?page=-1")).andExpect(status().isBadRequest());
        mvc.perform(get("/api/projects/2/deliveries")).andExpect(status().isNotFound());
        mvc.perform(get("/api/projects/2/events/1")).andExpect(status().isNotFound());
        mvc.perform(post("/api/projects/2/deliveries/1/replays").header("Idempotency-Key","x").contentType(MediaType.APPLICATION_JSON).content("{\"expectedVersion\":0}")).andExpect(status().isNotFound());
    }
    @Test void requiresSessionCsrfAndRejectsCrossProjectResourceIds() throws Exception {
        long id=seed("DEAD");
        mvc.perform(get("/api/projects/1/deliveries").with(org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.anonymous()))
                .andExpect(status().isUnauthorized());
        mvc.perform(replay(id,"csrf",0,"x").with(org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf().useInvalidToken()))
                .andExpect(status().isForbidden());
        jdbc.sql("UPDATE public.events SET project_id=2").update();
        jdbc.sql("UPDATE public.endpoints SET project_id=2").update();
        mvc.perform(get("/api/projects/1/deliveries/"+id)).andExpect(status().isNotFound());
        mvc.perform(get("/api/projects/1/events/1")).andExpect(status().isNotFound());
        mvc.perform(replay(id,"cross",0,"x")).andExpect(status().isNotFound());
        assertEquals(0L,jdbc.sql("SELECT count(*) FROM public.delivery_replays").query(Long.class).single());
    }
    @Test void existingDeliveryStaysReadableAndReplayableAtResourceLimits() throws Exception {
        long id=seed("DEAD");
        jdbc.sql("INSERT INTO public.endpoints(project_id,name,url,event_type) SELECT 1,'fill-'||g,'https://old.example.com','demo' FROM generate_series(2,10) g").update();
        jdbc.sql("INSERT INTO public.events(project_id,event_id,type,data) SELECT 1,'seed-'||g,'demo','{}'::jsonb FROM generate_series(2,10000) g").update();
        assertEquals(10L,jdbc.sql("SELECT count(*) FROM public.endpoints WHERE project_id=1").query(Long.class).single());
        assertEquals(10000L,jdbc.sql("SELECT count(*) FROM public.events WHERE project_id=1").query(Long.class).single());
        mvc.perform(post("/v1/events").contentType(MediaType.APPLICATION_JSON).content("{\"eventId\":\"over-limit\",\"type\":\"demo\",\"data\":{}}"))
                .andExpect(status().isConflict());
        mvc.perform(post("/api/projects/1/endpoints").contentType(MediaType.APPLICATION_JSON)
                .content("{\"name\":\"eleventh\",\"url\":\"https://partner.example.com/webhooks\",\"eventType\":\"demo\"}")).andExpect(status().isConflict());
        mvc.perform(get("/api/projects/1/deliveries")).andExpect(status().isOk()).andExpect(jsonPath("$.content[0].id").value(id));
        mvc.perform(get("/api/projects/1/deliveries/"+id)).andExpect(status().isOk()).andExpect(jsonPath("$.delivery.status").value("DEAD"));
        mvc.perform(replay(id,"at-limit",0,"limit")).andExpect(status().isAccepted());
        assertEquals("PENDING|2",jdbc.sql("SELECT status||'|'||current_round FROM public.deliveries WHERE id=:id").param("id",id).query(String.class).single());
        assertEquals(1L,jdbc.sql("SELECT count(*) FROM public.delivery_replays WHERE delivery_id=:id").param("id",id).query(Long.class).single());
        assertEquals(10L,jdbc.sql("SELECT count(*) FROM public.endpoints WHERE project_id=1").query(Long.class).single());
        assertEquals(10000L,jdbc.sql("SELECT count(*) FROM public.events WHERE project_id=1").query(Long.class).single());
    }
    @Test void sameKeyReturnsOriginalResultEvenAfterLaterStateChanges() throws Exception {
        long id=seed("DEAD");
        var created=mvc.perform(replay(id,"original",0,"retry")).andExpect(status().isAccepted()).andExpect(jsonPath("$.roundNo").value(2)).andReturn().getResponse().getContentAsString();
        jdbc.sql("UPDATE public.deliveries SET status='SUCCEEDED',version=99 WHERE id=:id").param("id",id).update();
        mvc.perform(replay(id,"original",0,"retry")).andExpect(status().isOk()).andExpect(content().json(created));
        mvc.perform(replay(id,"original",0,"changed")).andExpect(status().isConflict());
        mvc.perform(replay(id,"other",0,"retry")).andExpect(status().isConflict());
        assertEquals(1L,jdbc.sql("SELECT count(*) FROM public.delivery_replays").query(Long.class).single());
        mvc.perform(get("/api/projects/1/deliveries/"+id)).andExpect(status().isOk()).andExpect(jsonPath("$.replays[0].requestedBy").value(1)).andExpect(jsonPath("$.replays[0].reason").value("retry"));
    }
    @Test void rejectsPausedNonDeadAndMissingVersion() throws Exception {
        long id=seed("PENDING"); mvc.perform(replay(id,"a",0,"x")).andExpect(status().isConflict());
        jdbc.sql("UPDATE public.deliveries SET status='DEAD'").update();
        jdbc.sql("UPDATE public.endpoints SET active=false").update();
        mvc.perform(replay(id,"a",0,"x")).andExpect(status().isConflict());
        mvc.perform(post("/api/projects/1/deliveries/"+id+"/replays").header("Idempotency-Key","a").contentType(MediaType.APPLICATION_JSON).content("{}")).andExpect(status().isBadRequest());
    }
    @Test void rejectsProcessingReplayWithoutChangingLease() throws Exception {
        long id=seed("PROCESSING");
        var lease=java.util.UUID.randomUUID();
        jdbc.sql("UPDATE public.deliveries SET lease_token=:lease,lease_expires_at=clock_timestamp()+interval '30 seconds' WHERE id=:id").param("lease",lease).param("id",id).update();
        String before=jdbc.sql("SELECT status||'|'||version||'|'||current_round||'|'||lease_token||'|'||lease_expires_at::text FROM public.deliveries WHERE id=:id").param("id",id).query(String.class).single();
        mvc.perform(replay(id,"processing",0,"x")).andExpect(status().isConflict());
        assertTrue(before.startsWith("PROCESSING|0|1|"+lease+"|") && before.length()>("PROCESSING|0|1|"+lease+"|").length(),before);
        assertEquals(before,jdbc.sql("SELECT status||'|'||version||'|'||current_round||'|'||lease_token||'|'||lease_expires_at::text FROM public.deliveries WHERE id=:id").param("id",id).query(String.class).single());
        assertEquals(0L,jdbc.sql("SELECT count(*) FROM public.delivery_replays").query(Long.class).single());
    }
    @Test void concurrentDifferentKeysCreateExactlyOneRound() throws Exception {
        long id=seed("DEAD");
        try(var executor=Executors.newVirtualThreadPerTaskExecutor()) {
            Callable<Integer> a=()->mvc.perform(replay(id,"a",0,"x")).andReturn().getResponse().getStatus();
            Callable<Integer> b=()->mvc.perform(replay(id,"b",0,"x")).andReturn().getResponse().getStatus();
            var statuses=executor.invokeAll(java.util.List.of(a,b)).stream().map(f->{try{return f.get();}catch(Exception e){throw new RuntimeException(e);}}).sorted().toList();
            assertEquals(java.util.List.of(202,409),statuses);
        }
        assertEquals(1L,jdbc.sql("SELECT count(*) FROM public.delivery_replays").query(Long.class).single());
    }
    @Test void replayResetsRoundBudgetKeepsCumulativeAttemptsAndRecoversUnknown() {
        long id=seed("DEAD");
        jdbc.sql("UPDATE public.deliveries SET attempt_count=5 WHERE id=:id").param("id",id).update();
        jdbc.sql("INSERT INTO public.delivery_attempts(delivery_id,attempt_no,round_attempt_no,finished_at,outcome) SELECT :id,g,g,clock_timestamp(),'HTTP_ERROR' FROM generate_series(1,5) g").param("id",id).update();
        var receipt=replays.replay(1,id,1,"round2",0L,null).receipt(); assertEquals(2,receipt.roundNo());
        for(int n=1;n<=5;n++) {
            var claim=transactions.claim(1,id); assertEquals(n+5,claim.attemptCount());
            if(n==5) {
                jdbc.sql("UPDATE public.deliveries SET lease_expires_at=clock_timestamp()-interval '1 second' WHERE id=:id").param("id",id).update();
                assertEquals(1,transactions.recoverExpired(java.util.List.of("https://old.example.com")));
            } else {
                var result=transactions.finish(claim,new LocalWebhookSender.SendResult("HTTP_ERROR",500,1,new byte[0],false,null));
                assertEquals("RETRY_WAIT",result.status());
                jdbc.sql("UPDATE public.deliveries SET next_attempt_at=clock_timestamp()-interval '1 second' WHERE id=:id").param("id",id).update();
            }
        }
        assertTrue(jdbc.sql("SELECT status='DEAD' AND attempt_count=10 AND current_round=2 AND round_start_attempt=5 AND version=11 FROM public.deliveries WHERE id=:id").param("id",id).query(Boolean.class).single());
        assertEquals(10L,jdbc.sql("SELECT count(*) FROM public.delivery_attempts").query(Long.class).single());
        assertTrue(jdbc.sql("SELECT round_no=2 AND round_attempt_no=5 AND outcome='UNKNOWN' FROM public.delivery_attempts WHERE attempt_no=10").query(Boolean.class).single());
        assertThrows(org.springframework.web.server.ResponseStatusException.class,()->transactions.claim(1,id));
    }
}
