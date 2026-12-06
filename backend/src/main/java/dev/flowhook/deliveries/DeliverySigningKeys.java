package dev.flowhook.deliveries;

import dev.flowhook.signing.SigningKeyCipher;
import dev.flowhook.signing.WebhookSignature;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermissions;
import java.time.Clock;
import java.util.Base64;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.health.contributor.Health;
import org.springframework.boot.health.contributor.HealthIndicator;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ResponseStatusException;

@Component
public class DeliverySigningKeys implements HealthIndicator {
    private final JdbcClient jdbc;
    private final String directory;

    public DeliverySigningKeys(JdbcClient jdbc,
            @Value("${flowhook.delivery.protection-key-directory:${FLOWHOOK_PROTECTION_KEY_DIRECTORY:}}") String directory) {
        this.jdbc = jdbc;
        this.directory = directory;
    }

    public void requireReady() {
        var ids = jdbc.sql("""
                SELECT needed.id,p.fingerprint FROM (
                    SELECT DISTINCT k.protection_key_id AS id FROM public.endpoint_signing_keys k
                    WHERE EXISTS (SELECT 1 FROM public.endpoints ep WHERE ep.current_signing_key_id=k.id)
                       OR EXISTS (SELECT 1 FROM public.deliveries d WHERE d.signing_key_id=k.id)
                       OR EXISTS (SELECT 1 FROM public.endpoints ep WHERE ep.prepared_signing_key_id=k.id)
                    UNION
                    SELECT protection_key_id FROM public.endpoint_signing_configuration WHERE enabled=true
                    UNION
                    SELECT NULL::text WHERE NOT EXISTS (SELECT 1 FROM public.endpoint_signing_configuration)
                ) needed LEFT JOIN public.signing_protection_keys p ON p.id=needed.id
                """).query((rs,row) -> new Protection(rs.getString(1),rs.getBytes(2))).list();
        for (var protection : ids) java.util.Arrays.fill(loadVerified(protection.id(),protection.fingerprint()),(byte)0);
    }

    public SigningKeyCipher.EncryptedKey encrypt(String protectionId,byte[] plain,String aad) {
        var fingerprints=jdbc.sql("SELECT fingerprint FROM public.signing_protection_keys WHERE id=:id")
                .param("id",protectionId).query((rs,row)->rs.getBytes(1)).list();
        byte[] protectionKey=loadVerified(protectionId,fingerprints.isEmpty()?null:fingerprints.getFirst());
        try { return new SigningKeyCipher(protectionKey).encrypt(plain,aad); }
        finally { java.util.Arrays.fill(protectionKey,(byte)0); }
    }

    @Override public Health health() {
        try { requireReady(); return Health.up().build(); }
        catch (RuntimeException unavailable) { return Health.outOfService().build(); }
    }

    WebhookSignature.SignedHeaders sign(DeliveryTransactions.Claim claim, byte[] body) {
        byte[] key=decrypt(claim.endpointId(),claim.signingKeyId());
        try { return new WebhookSignature(key,Clock.systemUTC()).sign(String.valueOf(claim.id()),body); }
        finally { java.util.Arrays.fill(key,(byte)0); }
    }

    public void validate(long endpointId,java.util.UUID signingKeyId) {
        try { java.util.Arrays.fill(decrypt(endpointId,signingKeyId),(byte)0); }
        catch(KeyUnavailable invalid) {
            throw new org.springframework.web.server.ResponseStatusException(org.springframework.http.HttpStatus.CONFLICT,
                    "준비 서명키를 사용할 수 없습니다. 새 키를 준비하세요.");
        }
    }

    private byte[] decrypt(long endpointId,java.util.UUID signingKeyId) {
        var rows = jdbc.sql("""
                SELECT k.protection_key_id,k.nonce,k.ciphertext,ep.project_id,p.fingerprint
                FROM public.endpoint_signing_keys k JOIN public.endpoints ep ON ep.id=k.endpoint_id
                LEFT JOIN public.signing_protection_keys p ON p.id=k.protection_key_id
                WHERE k.id=:key AND k.endpoint_id=:endpoint
                """).param("key", signingKeyId).param("endpoint", endpointId)
                .query((rs, row) -> new Stored(rs.getString(1),rs.getBytes(2),rs.getBytes(3),rs.getLong(4),rs.getBytes(5))).list();
        if (rows.isEmpty()) throw new KeyUnavailable();
        var stored = rows.getFirst();
        // Node configuration failures must leave the lease recoverable, not kill a valid delivery.
        byte[] protectionKey = loadVerified(stored.protectionKeyId(),stored.fingerprint());
        try {
            String aad = "flowhook:endpoint-key:v1:" + stored.projectId() + ":" + endpointId
                    + ":" + signingKeyId + ":" + stored.protectionKeyId();
            return new SigningKeyCipher(protectionKey).decrypt(
                    new SigningKeyCipher.EncryptedKey(stored.nonce(),stored.ciphertext()),aad);
        } catch (IllegalArgumentException invalid) {
            throw new KeyUnavailable();
        } finally { java.util.Arrays.fill(protectionKey,(byte)0); }
    }

    private byte[] loadVerified(String id, byte[] fingerprint) {
        byte[] key = load(id);
        try {
            byte[] actual = java.security.MessageDigest.getInstance("SHA-256").digest(key);
            if (fingerprint == null || !java.security.MessageDigest.isEqual(actual,fingerprint)) {
                java.util.Arrays.fill(key,(byte)0);
                throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE,"서명키 보호 설정을 확인하세요.");
            }
            return key;
        } catch (java.security.NoSuchAlgorithmException unavailable) {
            java.util.Arrays.fill(key,(byte)0);
            throw new IllegalStateException("SHA-256 unavailable");
        }
    }

    private byte[] load(String id) {
        try {
            if (directory.isBlank() || id == null || !id.matches("[A-Za-z0-9][A-Za-z0-9._-]{0,63}")) {
                throw new IOException();
            }
            Path file = Path.of(directory).resolve(id + ".key");
            if (!Files.isRegularFile(file,LinkOption.NOFOLLOW_LINKS)) throw new IOException();
            if (Files.getFileStore(file).supportsFileAttributeView("posix")) {
                var permissions = Files.getPosixFilePermissions(file,LinkOption.NOFOLLOW_LINKS);
                if (!permissions.equals(PosixFilePermissions.fromString("rw-------"))
                        && !permissions.equals(PosixFilePermissions.fromString("r--------"))) throw new IOException();
            }
            try (var input = Files.newInputStream(file,LinkOption.NOFOLLOW_LINKS)) {
                byte[] encoded = input.readNBytes(129);
                if (encoded.length > 128) throw new IOException();
                byte[] decoded = Base64.getDecoder().decode(new String(encoded,java.nio.charset.StandardCharsets.US_ASCII).strip());
                if (decoded.length != 32) throw new IOException();
                return decoded;
            }
        } catch (IOException | IllegalArgumentException | SecurityException invalid) {
            throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE,"서명키 보호 설정을 확인하세요.");
        }
    }

    static final class KeyUnavailable extends RuntimeException {
        KeyUnavailable() { super("Signing key unavailable"); }
    }
    private record Protection(String id,byte[] fingerprint) { }
    private record Stored(String protectionKeyId,byte[] nonce,byte[] ciphertext,long projectId,byte[] fingerprint) {
        @Override public String toString() { return "Stored[redacted]"; }
    }
}
