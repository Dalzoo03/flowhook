package dev.flowhook.endpoints;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonUnwrapped;

public record EndpointCreated(@JsonUnwrapped Endpoint endpoint,
        @JsonInclude(JsonInclude.Include.NON_NULL) String signingKey) {
    @Override public String toString() { return "EndpointCreated[id="+endpoint.id()+", signingKey=redacted]"; }
}
