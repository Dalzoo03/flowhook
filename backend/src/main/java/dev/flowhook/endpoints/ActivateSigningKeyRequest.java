package dev.flowhook.endpoints;

import java.util.UUID;

public record ActivateSigningKeyRequest(UUID signingKeyId,UUID expectedCurrentKeyId,String expectedUrl,boolean receiverReady) { }
