package dev.flowhook.projects;

import java.time.OffsetDateTime;
import java.util.List;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

@RestController @RequestMapping("/api/projects")
public class ProjectController {
    private final ProjectService projects;
    public ProjectController(ProjectService projects){this.projects=projects;}
    @GetMapping public List<Project> list(){return projects.list();}
    @PostMapping public ResponseEntity<Project> create(@RequestBody Name request){return ResponseEntity.status(201).body(projects.create(request.name()));}
    @PatchMapping("/{id}") public Project rename(@PathVariable long id,@RequestBody Name request){return projects.rename(id,request.name());}
    public record Name(String name){}
    public record Project(long id,String name,OffsetDateTime createdAt){}
}
