package dev.flowhook.auth;

import java.io.IOException;
import java.util.Collections;
import dev.flowhook.api.ApiErrors;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.filter.OncePerRequestFilter;
import tools.jackson.databind.json.JsonMapper;

final class ApiKeyFilter extends OncePerRequestFilter {
    private final ApiKeyService keys; private final JsonMapper json;
    ApiKeyFilter(ApiKeyService keys,JsonMapper json){this.keys=keys;this.json=json;}
    @Override protected void doFilterInternal(HttpServletRequest request,HttpServletResponse response,FilterChain chain) throws ServletException,IOException {
        var headers=Collections.list(request.getHeaders("Authorization"));
        String raw=headers.size()==1 && headers.getFirst().startsWith("Bearer ")?headers.getFirst().substring(7):null;
        Long project;
        try {project=keys.authenticate(raw);}
        catch(org.springframework.dao.DataAccessException failure){response.setStatus(503);response.setContentType("application/json");json.writeValue(response.getOutputStream(),ApiErrors.body("STORAGE_UNAVAILABLE","인증 저장소를 사용할 수 없습니다."));return;}
        if(project==null){response.setStatus(401);response.setContentType("application/json");json.writeValue(response.getOutputStream(),ApiErrors.body("INVALID_API_KEY","유효한 접수 API 키가 필요합니다."));return;}
        request.setAttribute("flowhook.projectId",project);
        SecurityContextHolder.getContext().setAuthentication(new UsernamePasswordAuthenticationToken("api-key",null,java.util.List.of(new SimpleGrantedAuthority("EVENT_INGEST"))));
        chain.doFilter(request,response);
    }
}
