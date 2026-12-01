package dev.flowhook.auth;

import java.util.List;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/projects/{projectId}/api-keys")
public class ApiKeyController {
    private final ApiKeyService keys;
    public ApiKeyController(ApiKeyService keys){this.keys=keys;}
    @GetMapping public List<ApiKeyService.KeyView> list(@PathVariable long projectId){return keys.list(projectId);}
    @PostMapping public ResponseEntity<ApiKeyService.IssuedKey> create(@PathVariable long projectId,@RequestBody Name request){return ResponseEntity.status(201).body(keys.create(projectId,request.name()));}
    @DeleteMapping("/{keyId}") public ResponseEntity<Void> revoke(@PathVariable long projectId,@PathVariable long keyId){keys.revoke(projectId,keyId);return ResponseEntity.noContent().build();}
    public record Name(String name){}
}
