package dev.flowhook.auth;

import dev.flowhook.api.ApiProblem;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Service;

@Service
public class ProjectAccess {
    private final JdbcClient jdbc;
    public ProjectAccess(JdbcClient jdbc) { this.jdbc=jdbc; }
    public long currentUserId() {
        var authentication=SecurityContextHolder.getContext().getAuthentication();
        if(authentication==null) throw new ApiProblem(HttpStatus.UNAUTHORIZED,"UNAUTHENTICATED","로그인이 필요합니다.");
        return jdbc.sql("SELECT id FROM public.app_users WHERE username=:name AND enabled=true")
                .param("name",authentication.getName()).query(Long.class).optional()
                .orElseThrow(()->new ApiProblem(HttpStatus.UNAUTHORIZED,"UNAUTHENTICATED","로그인이 필요합니다."));
    }
    public void requireOwner(long projectId) {
        boolean owner=jdbc.sql("SELECT EXISTS(SELECT 1 FROM public.projects WHERE id=:project AND owner_id=:owner)")
                .param("project",projectId).param("owner",currentUserId()).query(Boolean.class).single();
        if(!owner) throw new ApiProblem(HttpStatus.NOT_FOUND,"NOT_FOUND","프로젝트를 찾을 수 없습니다.");
    }
}
