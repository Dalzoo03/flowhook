package dev.flowhook.auth;

import java.nio.file.Path;
import java.util.Base64;
import dev.flowhook.signing.LocalWebhookKey;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.core.annotation.Order;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

@Component
@Order(0)
public class BootstrapAccount implements ApplicationRunner {
    private final JdbcClient jdbc;
    private final PasswordEncoder encoder;
    private final String password;
    public BootstrapAccount(JdbcClient jdbc,PasswordEncoder encoder,
            @Value("${flowhook.bootstrap.password:${FLOWHOOK_ADMIN_PASSWORD:}}") String password) {
        this.jdbc=jdbc;this.encoder=encoder;this.password=password;
    }
    @Override @Transactional
    public void run(ApplicationArguments arguments) throws Exception {
        jdbc.sql("SELECT pg_advisory_xact_lock(987654321)").query((r,n)->0).single();
        boolean enabled=jdbc.sql("SELECT enabled FROM public.app_users WHERE username='admin'").query(Boolean.class).single();
        if(enabled) return;
        String raw=password;
        if(raw.isEmpty()) {
            String configured=System.getenv("FLOWHOOK_ADMIN_PASSWORD_FILE");
            Path file=configured==null?LocalWebhookKey.privateFile("admin-password"):Path.of(configured);
            raw=Base64.getEncoder().encodeToString(LocalWebhookKey.loadFile(file));
        }
        if(raw.length()<12 || raw.getBytes(java.nio.charset.StandardCharsets.UTF_8).length>72) throw new IllegalArgumentException("Bootstrap password must be 12 to 72 UTF-8 bytes");
        jdbc.sql("UPDATE public.app_users SET password_hash=:hash,enabled=true WHERE username='admin' AND enabled=false")
                .param("hash",encoder.encode(raw)).update();
    }
}
