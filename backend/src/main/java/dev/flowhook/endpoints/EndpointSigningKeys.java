package dev.flowhook.endpoints;

import dev.flowhook.deliveries.DeliverySigningKeys;
import java.security.SecureRandom;
import java.util.Arrays;
import java.util.Base64;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;

@Service
class EndpointSigningKeys {
    private final JdbcClient jdbc;
    private final DeliverySigningKeys protection;
    private final SecureRandom random=new SecureRandom();

    EndpointSigningKeys(JdbcClient jdbc,DeliverySigningKeys protection) {
        this.jdbc=jdbc;
        this.protection=protection;
    }

    Configuration configuration() {
        return jdbc.sql("SELECT enabled,protection_key_id,cutover_enabled FROM public.endpoint_signing_configuration WHERE singleton=true FOR SHARE")
                .query((rs,row)->new Configuration(rs.getBoolean(1),rs.getString(2),rs.getBoolean(3))).optional()
                .orElseThrow(()->new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE,"서명키 발급 설정을 확인하세요."));
    }

    Issued issue(long project,long endpoint,Configuration configuration) {
        UUID id=UUID.randomUUID();
        byte[] key=new byte[32];random.nextBytes(key);
        String aad="flowhook:endpoint-key:v1:"+project+":"+endpoint+":"+id+":"+configuration.protectionKeyId();
        try {
            for(int attempt=0;attempt<3;attempt++) {
                var encrypted=protection.encrypt(configuration.protectionKeyId(),key,aad);
                int inserted=jdbc.sql("""
                        INSERT INTO public.endpoint_signing_keys(id,endpoint_id,protection_key_id,nonce,ciphertext)
                        VALUES(:id,:endpoint,:protection,:nonce,:cipher)
                        ON CONFLICT(protection_key_id,nonce) DO NOTHING
                        """).param("id",id).param("endpoint",endpoint).param("protection",configuration.protectionKeyId())
                        .param("nonce",encrypted.nonce()).param("cipher",encrypted.ciphertext()).update();
                if(inserted==1) return new Issued(id,Base64.getEncoder().encodeToString(key));
            }
            throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE,"서명키를 생성하지 못했습니다. 다시 시도하세요.");
        } finally { Arrays.fill(key,(byte)0); }
    }

    record Configuration(boolean enabled,String protectionKeyId,boolean cutoverEnabled) { }
    record Issued(UUID id,String secret) {
        @Override public String toString() { return "Issued[id="+id+", secret=redacted]"; }
    }
}
