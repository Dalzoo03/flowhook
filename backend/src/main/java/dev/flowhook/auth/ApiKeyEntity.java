package dev.flowhook.auth;

import jakarta.persistence.*;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;

@Entity @Table(name="api_keys",schema="public")
public class ApiKeyEntity {
    @Id @GeneratedValue(strategy=GenerationType.IDENTITY) private Long id;
    private long projectId;
    private String name;
    private String keyHash;
    private String prefix;
    private OffsetDateTime createdAt=OffsetDateTime.now(ZoneOffset.UTC);
    private OffsetDateTime revokedAt;
    protected ApiKeyEntity(){}
    public ApiKeyEntity(long project,String name,String hash,String prefix){this.projectId=project;this.name=name;this.keyHash=hash;this.prefix=prefix;}
    public long projectId(){return projectId;}
    public void revoke(){if(revokedAt==null)revokedAt=OffsetDateTime.now(ZoneOffset.UTC);}
    public ApiKeyService.KeyView response(){return new ApiKeyService.KeyView(id,name,prefix,createdAt,revokedAt);}
}
