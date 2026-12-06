package dev.flowhook.endpoints;

import java.util.UUID;

public record PreparedSigningKey(UUID signingKeyId,UUID expectedCurrentKeyId,String expectedUrl,String signingKey) {
    @Override public String toString() { return "PreparedSigningKey[id="+signingKeyId+", signingKey=redacted]"; }
}
