package dev.flowhook.auth;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.BeforeEach;
import org.springframework.jdbc.core.simple.JdbcClient;
import tools.jackson.databind.json.JsonMapper;
import jakarta.servlet.http.Cookie;
import org.springframework.http.MediaType;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.*;
import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@org.springframework.test.annotation.DirtiesContext(classMode=org.springframework.test.annotation.DirtiesContext.ClassMode.AFTER_CLASS)
@SpringBootTest
@AutoConfigureMockMvc
@Testcontainers
class AuthApiTest {
    @Container static final PostgreSQLContainer postgres = new PostgreSQLContainer("postgres:17-bookworm");
    @DynamicPropertySource static void properties(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", postgres::getJdbcUrl);
        registry.add("spring.datasource.username", postgres::getUsername);
        registry.add("spring.datasource.password", postgres::getPassword);
    }
    @Autowired MockMvc mvc;
    @Test void managementNeedsAuthentication() throws Exception {
        mvc.perform(get("/api/projects/1/endpoints")).andExpect(status().isUnauthorized());
    }
    @Autowired JdbcClient jdbc;
    @Autowired JsonMapper json;
    @BeforeEach void fixtures(){
        jdbc.sql("TRUNCATE public.events,public.endpoints,public.api_keys RESTART IDENTITY CASCADE").update();
        jdbc.sql("INSERT INTO public.app_users(id,username,password_hash,role) VALUES(2,'other','!','USER') ON CONFLICT(id) DO NOTHING").update();
        jdbc.sql("INSERT INTO public.projects(id,owner_id,name) VALUES(999,2,'other') ON CONFLICT(id) DO NOTHING").update();
    }
    @Test void stateChangesRequireCsrf() throws Exception {
        mvc.perform(post("/api/projects").with(user("admin")).contentType(MediaType.APPLICATION_JSON).content("{\"name\":\"x\"}")).andExpect(status().isForbidden());
        mvc.perform(post("/api/auth/login").param("username","admin").param("password","test-admin-password-2026")).andExpect(status().isForbidden());
    }
    @Test void realLoginRotatesSessionAndLogoutInvalidatesIt() throws Exception {
        var before=mvc.perform(get("/api/auth/csrf")).andExpect(status().isOk()).andReturn();
        Cookie anonymous=before.getResponse().getCookie("FLOWHOOK_SESSION");
        assertNotNull(anonymous);
        String token=json.readTree(before.getResponse().getContentAsString()).get("token").asString();
        var logged=mvc.perform(post("/api/auth/login").cookie(anonymous).header("X-CSRF-TOKEN",token)
                .param("username","admin").param("password","test-admin-password-2026")).andExpect(status().isOk()).andReturn();
        Cookie session=logged.getResponse().getCookie("FLOWHOOK_SESSION");
        assertNotNull(session); assertNotEquals(anonymous.getValue(),session.getValue());
        mvc.perform(get("/api/auth/me").cookie(session)).andExpect(status().isOk()).andExpect(jsonPath("$.username").value("admin"));
        var csrf=mvc.perform(get("/api/auth/csrf").cookie(session)).andReturn();
        String current=json.readTree(csrf.getResponse().getContentAsString()).get("token").asString();
        mvc.perform(post("/api/auth/logout").cookie(session).header("X-CSRF-TOKEN",current)).andExpect(status().isOk());
        mvc.perform(get("/api/auth/me").cookie(session)).andExpect(status().isUnauthorized());
    }
    @Test void ownerScopeAndApiKeyPermissionsAreSeparate() throws Exception {
        mvc.perform(get("/api/projects/999/endpoints").with(user("admin"))).andExpect(status().isNotFound());
        mvc.perform(get("/api/projects/1/endpoints").with(user("other"))).andExpect(status().isNotFound());
        String issued=mvc.perform(post("/api/projects/1/api-keys").with(user("admin")).with(csrf()).contentType(MediaType.APPLICATION_JSON).content("{\"name\":\"integration\"}"))
                .andExpect(status().isCreated()).andReturn().getResponse().getContentAsString();
        var node=json.readTree(issued);String key=node.get("key").asString();long id=node.get("id").asLong();
        String list=mvc.perform(get("/api/projects/1/api-keys").with(user("admin"))).andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        assertFalse(list.contains(key));
        assertEquals(ApiKeyService.hash(key),jdbc.sql("SELECT key_hash FROM public.api_keys WHERE id=:id").param("id",id).query(String.class).single());
        String event="{\"eventId\":\"secured-1\",\"type\":\"x\",\"data\":{}}";
        mvc.perform(post("/v1/events").with(user("admin")).contentType(MediaType.APPLICATION_JSON).content(event)).andExpect(status().isUnauthorized());
        mvc.perform(post("/v1/events").header("Authorization","Bearer "+key).contentType(MediaType.APPLICATION_JSON).content(event)).andExpect(status().isAccepted());
        mvc.perform(get("/api/projects/1/endpoints").header("Authorization","Bearer "+key)).andExpect(status().isUnauthorized());
        mvc.perform(delete("/api/projects/1/api-keys/"+id).with(user("other")).with(csrf())).andExpect(status().isNotFound());
        mvc.perform(delete("/api/projects/1/api-keys/"+id).with(user("admin")).with(csrf())).andExpect(status().isNoContent());
        mvc.perform(post("/v1/events").header("Authorization","Bearer "+key).contentType(MediaType.APPLICATION_JSON).content(event)).andExpect(status().isUnauthorized());
        assertEquals(1L,jdbc.sql("SELECT count(*) FROM public.events").query(Long.class).single());
    }
    @Test void projectsCanBeCreatedAndRenamedOnlyByOwner() throws Exception {
        var response=mvc.perform(post("/api/projects").with(user("admin")).with(csrf()).contentType(MediaType.APPLICATION_JSON).content("{\"name\":\"  new project  \"}"))
                .andExpect(status().isCreated()).andExpect(jsonPath("$.name").value("new project")).andReturn();
        long id=json.readTree(response.getResponse().getContentAsString()).get("id").asLong();
        mvc.perform(patch("/api/projects/"+id).with(user("other")).with(csrf()).contentType(MediaType.APPLICATION_JSON).content("{\"name\":\"stolen\"}")).andExpect(status().isNotFound());
        mvc.perform(patch("/api/projects/"+id).with(user("admin")).with(csrf()).contentType(MediaType.APPLICATION_JSON).content("{\"name\":\"renamed\"}")).andExpect(status().isOk());
    }

    @org.junit.jupiter.params.ParameterizedTest
    @org.junit.jupiter.params.provider.ValueSource(booleans={false,true})
    void statelessRequestsMustNotRotateAnExistingConsoleSession(boolean monitoring) throws Exception {
        var anonymous=mvc.perform(get("/api/auth/csrf")).andReturn();
        String beforeToken=json.readTree(anonymous.getResponse().getContentAsString()).get("token").asString();
        var login=mvc.perform(post("/api/auth/login").cookie(anonymous.getResponse().getCookie("FLOWHOOK_SESSION"))
                .header("X-CSRF-TOKEN",beforeToken).param("username","admin").param("password","test-admin-password-2026"))
                .andExpect(status().isOk()).andReturn();
        Cookie session=login.getResponse().getCookie("FLOWHOOK_SESSION");
        if(monitoring) {
            mvc.perform(get("/actuator/metrics").cookie(session).with(httpBasic("admin","test-admin-password-2026")))
                    .andExpect(status().isOk()).andExpect(cookie().doesNotExist("FLOWHOOK_SESSION"));
        } else {
            var csrfResponse=mvc.perform(get("/api/auth/csrf").cookie(session)).andReturn();
            String token=json.readTree(csrfResponse.getResponse().getContentAsString()).get("token").asString();
            var issued=mvc.perform(post("/api/projects/1/api-keys").cookie(session).header("X-CSRF-TOKEN",token)
                    .contentType(MediaType.APPLICATION_JSON).content("{\"name\":\"stateless-session-test\"}"))
                    .andExpect(status().isCreated()).andReturn();
            String key=json.readTree(issued.getResponse().getContentAsString()).get("key").asString();
            mvc.perform(post("/v1/events").cookie(session).header("Authorization","Bearer "+key)
                    .contentType(MediaType.APPLICATION_JSON).content("{\"eventId\":\"stateless-session-test\",\"type\":\"test.created\",\"data\":{}}"))
                    .andExpect(status().isAccepted()).andExpect(cookie().doesNotExist("FLOWHOOK_SESSION"));
        }
        mvc.perform(get("/api/auth/me").cookie(session)).andExpect(status().isOk()).andExpect(jsonPath("$.username").value("admin"));
    }

}
