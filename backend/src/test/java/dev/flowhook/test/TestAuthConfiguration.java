package dev.flowhook.test;

import dev.flowhook.auth.ApiKeyService;
import org.springframework.boot.ApplicationRunner;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.webmvc.test.autoconfigure.MockMvcBuilderCustomizer;
import org.springframework.context.annotation.Bean;
import org.springframework.core.annotation.Order;
import org.springframework.jdbc.core.simple.JdbcClient;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.*;

@TestConfiguration(proxyBeanMethods=false)
public class TestAuthConfiguration {
    public static final String KEY="fhk_"+"T".repeat(43);
    @Bean MockMvcBuilderCustomizer testAuthentication(){return builder->builder.defaultRequest(get("/").with(user("admin").roles("ADMIN")).with(csrf()).header("Authorization","Bearer "+KEY));}
    @Bean @Order(100) ApplicationRunner fixtures(JdbcClient jdbc){return args->{
        jdbc.sql("INSERT INTO public.app_users(id,username,password_hash,role) VALUES(2,'other','!','USER') ON CONFLICT(id) DO NOTHING").update();
        jdbc.sql("INSERT INTO public.projects(id,owner_id,name) VALUES(2,2,'다른 사용자 프로젝트') ON CONFLICT(id) DO NOTHING").update();
        jdbc.sql("SELECT setval(pg_get_serial_sequence('public.app_users','id'),(SELECT max(id) FROM public.app_users))").query(Long.class).single();
        jdbc.sql("SELECT setval(pg_get_serial_sequence('public.projects','id'),(SELECT max(id) FROM public.projects))").query(Long.class).single();
        jdbc.sql("INSERT INTO public.api_keys(project_id,name,key_hash,prefix) VALUES(1,'test',:hash,'test') ON CONFLICT(key_hash) DO NOTHING")
                .param("hash",ApiKeyService.hash(KEY)).update();
    };}
}
