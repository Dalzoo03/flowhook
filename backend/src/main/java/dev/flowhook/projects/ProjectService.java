package dev.flowhook.projects;

import java.util.List;
import dev.flowhook.auth.ProjectAccess;
import dev.flowhook.auth.ApiKeyService;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class ProjectService {
    private final ProjectRepository projects;private final ProjectAccess access;
    public ProjectService(ProjectRepository projects,ProjectAccess access){this.projects=projects;this.access=access;}
    @Transactional(readOnly=true) public List<ProjectController.Project> list(){return projects.findAllByOwnerIdOrderById(access.currentUserId()).stream().map(ProjectEntity::response).toList();}
    @Transactional public ProjectController.Project create(String name){return projects.save(new ProjectEntity(access.currentUserId(),ApiKeyService.validName(name))).response();}
    @Transactional public ProjectController.Project rename(long id,String name){access.requireOwner(id);var project=projects.findById(id).orElseThrow();project.rename(ApiKeyService.validName(name));return project.response();}
}
