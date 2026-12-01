package dev.flowhook.deliveries;

import java.net.URI;
import java.net.URISyntaxException;
import java.util.Set;
import java.util.List;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

@Component
public class LocalReceiverPolicy {
    private final boolean enabled;
    private final int port;
    private final String host;

    public LocalReceiverPolicy(@Value("${flowhook.delivery.local-receiver-enabled:false}") boolean enabled,
                               @Value("${flowhook.delivery.local-receiver-port:9090}") int port,
                               @Value("${flowhook.delivery.receiver-host:127.0.0.1}") String host) {
        if (port < 1 || port > 65535) throw new IllegalArgumentException("Invalid local receiver port");
        if (!Set.of("127.0.0.1", "receiver").contains(host)) throw new IllegalArgumentException("Invalid trusted receiver host");
        this.host=host;
        this.enabled = enabled;
        this.port = port;
    }

    boolean enabled() { return enabled; }

    public List<String> workerTargets() {
        if (!enabled) return List.of();
        String base = "http://" + host + ":" + port + "/webhooks";
        return List.of(base, base + "?mode=success", base + "?mode=failure", base + "?mode=delay");
    }

    public boolean allows(String value) {
        if (!enabled || value == null) return false;
        try {
            URI uri = new URI(value);
            return "http".equals(uri.getScheme()) && host.equals(uri.getHost())
                    && uri.getPort() == port && uri.getRawPath().equals("/webhooks")
                    && uri.getRawUserInfo() == null && uri.getRawFragment() == null
                    && (uri.getRawQuery() == null || Set.of("mode=success", "mode=failure", "mode=delay").contains(uri.getRawQuery()));
        } catch (URISyntaxException exception) { return false; }
    }
}
