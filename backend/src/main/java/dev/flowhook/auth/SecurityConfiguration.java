package dev.flowhook.auth;

import dev.flowhook.api.ApiErrors;
import jakarta.servlet.DispatcherType;
import org.springframework.context.annotation.Bean;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.annotation.Order;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.core.userdetails.User;
import org.springframework.security.core.userdetails.UserDetailsService;
import org.springframework.security.core.userdetails.UsernameNotFoundException;
import org.springframework.security.crypto.factory.PasswordEncoderFactories;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.authentication.UsernamePasswordAuthenticationFilter;
import org.springframework.security.web.authentication.session.NullAuthenticatedSessionStrategy;
import org.springframework.session.jdbc.config.annotation.web.http.EnableJdbcHttpSession;
import org.springframework.session.web.http.CookieSerializer;
import org.springframework.session.web.http.DefaultCookieSerializer;
import tools.jackson.databind.json.JsonMapper;

@Configuration(proxyBeanMethods=false)
@EnableJdbcHttpSession(maxInactiveIntervalInSeconds=1800)
public class SecurityConfiguration {
    @Bean PasswordEncoder passwordEncoder(){return PasswordEncoderFactories.createDelegatingPasswordEncoder();}
    @Bean UserDetailsService users(JdbcClient jdbc){return name->jdbc.sql("SELECT username,password_hash,role FROM public.app_users WHERE username=:name AND enabled=true")
            .param("name",name).query((row,n)->User.withUsername(row.getString(1)).password(row.getString(2)).roles(row.getString(3)).build()).optional()
            .orElseThrow(()->new UsernameNotFoundException("Invalid account"));}
    @Bean CookieSerializer cookieSerializer(@Value("${flowhook.session.secure-cookie:${FLOWHOOK_COOKIE_SECURE:false}}") boolean secure){var serializer=new DefaultCookieSerializer();serializer.setCookieName("FLOWHOOK_SESSION");serializer.setUseSecureCookie(secure);serializer.setUseHttpOnlyCookie(true);serializer.setSameSite("Lax");return serializer;}
    // Stateless authentication must not rotate a browser's existing JDBC session ID.
    @Bean @Order(1) SecurityFilterChain ingestion(HttpSecurity http,ApiKeyService keys,JsonMapper json) throws Exception {
        http.securityMatcher("/v1/events").csrf(csrf->csrf.disable()).sessionManagement(session->session.sessionCreationPolicy(SessionCreationPolicy.STATELESS)
                    .sessionAuthenticationStrategy(new NullAuthenticatedSessionStrategy()))
            .addFilterBefore(new ApiKeyFilter(keys,json),UsernamePasswordAuthenticationFilter.class)
            .authorizeHttpRequests(auth->auth.anyRequest().hasAuthority("EVENT_INGEST"));
        return http.build();
    }
    @Bean @Order(2) SecurityFilterChain monitoring(HttpSecurity http,JsonMapper json) throws Exception {
        http.securityMatcher("/actuator/**").csrf(csrf->csrf.disable()).sessionManagement(session->session.sessionCreationPolicy(SessionCreationPolicy.STATELESS)
                    .sessionAuthenticationStrategy(new NullAuthenticatedSessionStrategy()))
            .authorizeHttpRequests(auth->auth.requestMatchers("/actuator/health","/actuator/health/**").permitAll().anyRequest().hasRole("ADMIN"))
            .httpBasic(basic->basic.authenticationEntryPoint((req,res,error)->{res.setStatus(401);res.setContentType("application/json");json.writeValue(res.getOutputStream(),ApiErrors.body("UNAUTHENTICATED","관리자 인증이 필요합니다."));}));
        return http.build();
    }
    @Bean @Order(3) SecurityFilterChain console(HttpSecurity http,JsonMapper json) throws Exception {
        http.requestCache(cache->cache.disable()).authorizeHttpRequests(auth->auth.dispatcherTypeMatchers(DispatcherType.ERROR).permitAll()
                .requestMatchers("/","/index.html","/console.css","/console.js","/favicon.ico","/api/auth/csrf","/api/auth/login","/api/health").permitAll().anyRequest().authenticated())
            .exceptionHandling(errors->errors.authenticationEntryPoint((req,res,error)->{res.setStatus(401);res.setContentType("application/json");json.writeValue(res.getOutputStream(),ApiErrors.body("UNAUTHENTICATED","로그인이 필요합니다."));})
                .accessDeniedHandler((req,res,error)->{res.setStatus(403);res.setContentType("application/json");json.writeValue(res.getOutputStream(),ApiErrors.body("FORBIDDEN","요청 권한 또는 CSRF 토큰을 확인하세요."));}))
            .formLogin(form->form.loginProcessingUrl("/api/auth/login").successHandler((req,res,auth)->{res.setStatus(200);res.setContentType("application/json");json.writeValue(res.getOutputStream(),java.util.Map.of("username",auth.getName()));})
                .failureHandler((req,res,error)->{res.setStatus(401);res.setContentType("application/json");json.writeValue(res.getOutputStream(),ApiErrors.body("INVALID_CREDENTIALS","로그인 정보를 확인하세요."));}))
            .logout(logout->logout.logoutUrl("/api/auth/logout").invalidateHttpSession(true).clearAuthentication(true).deleteCookies("FLOWHOOK_SESSION")
                .logoutSuccessHandler((req,res,auth)->res.setStatus(200)));
        return http.build();
    }
}
