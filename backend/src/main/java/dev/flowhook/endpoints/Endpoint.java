package dev.flowhook.endpoints;

@com.fasterxml.jackson.annotation.JsonInclude(com.fasterxml.jackson.annotation.JsonInclude.Include.NON_NULL)
public record Endpoint(long id, long projectId, String name, String url, String eventType, boolean active,
        java.util.UUID signingKeyId,java.util.UUID preparedSigningKeyId) { }
