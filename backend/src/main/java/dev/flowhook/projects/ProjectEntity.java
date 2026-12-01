package dev.flowhook.projects;

import jakarta.persistence.*;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;

@Entity @Table(name="projects",schema="public")
public class ProjectEntity {
    @Id @GeneratedValue(strategy=GenerationType.IDENTITY) private Long id;
    private long ownerId;
    private String name;
    private OffsetDateTime createdAt=OffsetDateTime.now(ZoneOffset.UTC);
    protected ProjectEntity(){}
    public ProjectEntity(long ownerId,String name){this.ownerId=ownerId;this.name=name;}
    public void rename(String name){this.name=name;}
    public ProjectController.Project response(){return new ProjectController.Project(id,name,createdAt);}
}
