package dev.flowhook.endpoints;

import jakarta.persistence.*;

@Entity
@Table(name = "endpoints", schema = "public")
public class EndpointEntity {
    @Id @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;
    private long projectId;
    private String name;
    private String url;
    private String eventType;
    private boolean active = true;
    private java.util.UUID currentSigningKeyId;
    private java.util.UUID preparedSigningKeyId;

    protected EndpointEntity() { }

    public EndpointEntity(long projectId, String name, String url, String eventType) {
        this.projectId = projectId;
        this.name = name;
        this.url = url;
        this.eventType = eventType;
    }

    public void update(String name,String url,String eventType,boolean active) {this.name=name;this.url=url;this.eventType=eventType;this.active=active;}

    public void assignSigningKey(java.util.UUID id) { currentSigningKeyId=id; }

    public void prepareSigningKey(java.util.UUID id) { preparedSigningKeyId=id; }
    public void activatePreparedKey() { currentSigningKeyId=preparedSigningKeyId;preparedSigningKeyId=null; }

    public Endpoint toResponse() { return new Endpoint(id, projectId, name, url, eventType, active, currentSigningKeyId, preparedSigningKeyId); }
}
