package dev.flowhook.auth;

import java.util.List;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;

public interface ApiKeyRepository extends JpaRepository<ApiKeyEntity,Long> {
    Optional<ApiKeyEntity> findByKeyHashAndRevokedAtIsNull(String keyHash);
    List<ApiKeyEntity> findAllByProjectIdOrderByIdDesc(long projectId);
    long countByProjectIdAndRevokedAtIsNull(long projectId);
    Optional<ApiKeyEntity> findByIdAndProjectId(long id,long projectId);
}
