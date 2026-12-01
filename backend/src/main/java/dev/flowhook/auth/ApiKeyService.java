package dev.flowhook.auth;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.util.Base64;
import java.util.HexFormat;
import java.time.OffsetDateTime;
import java.util.List;
import dev.flowhook.api.ApiProblem;
import org.springframework.http.HttpStatus;
import dev.flowhook.projects.ProjectRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class ApiKeyService {
    private final ApiKeyRepository keys;private final ProjectRepository projects;private final ProjectAccess access;
    public ApiKeyService(ApiKeyRepository keys,ProjectRepository projects,ProjectAccess access) {this.keys=keys;this.projects=projects;this.access=access;}
    public static String hash(String raw) {
        try{return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(raw.getBytes(StandardCharsets.UTF_8)));}
        catch(java.security.GeneralSecurityException error){throw new IllegalStateException("SHA-256 unavailable");}
    }
    public Long authenticate(String raw) {
        if(raw==null || !raw.matches("fhk_[A-Za-z0-9_-]{43}")) return null;
        return keys.findByKeyHashAndRevokedAtIsNull(hash(raw)).map(ApiKeyEntity::projectId).orElse(null);
    }
    @Transactional(readOnly=true) public List<KeyView> list(long project) {
        access.requireOwner(project);
        return keys.findAllByProjectIdOrderByIdDesc(project).stream().map(ApiKeyEntity::response).toList();
    }

    @Transactional public IssuedKey create(long project,String name) {
        access.requireOwner(project); name=validName(name);
        projects.lock(project).orElseThrow();
        if(keys.countByProjectIdAndRevokedAtIsNull(project)>=10) throw new ApiProblem(HttpStatus.CONFLICT,"RESOURCE_LIMIT","활성 API 키는 프로젝트당 최대10개입니다.");
        byte[] random=new byte[32];new SecureRandom().nextBytes(random);
        String key="fhk_"+Base64.getUrlEncoder().withoutPadding().encodeToString(random);
        var view=keys.save(new ApiKeyEntity(project,name,hash(key),key.substring(0,12))).response();
        return new IssuedKey(view.id(),view.name(),view.prefix(),view.createdAt(),view.revokedAt(),key);
    }
    @Transactional public void revoke(long project,long id) {
        access.requireOwner(project);
        keys.findByIdAndProjectId(id,project).orElseThrow(()->new ApiProblem(HttpStatus.NOT_FOUND,"NOT_FOUND","키를 찾을 수 없습니다.")).revoke();
    }
    public static String validName(String value) {
        if(value==null||value.strip().isBlank()||value.strip().length()>80)throw new ApiProblem(HttpStatus.BAD_REQUEST,"INVALID_REQUEST","이름은1~80자여야 합니다.");
        return value.strip();
    }
    public record KeyView(long id,String name,String prefix,OffsetDateTime createdAt,OffsetDateTime revokedAt){}
    public record IssuedKey(long id,String name,String prefix,OffsetDateTime createdAt,OffsetDateTime revokedAt,String key){}
}
