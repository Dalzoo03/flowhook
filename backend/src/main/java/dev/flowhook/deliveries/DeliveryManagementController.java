package dev.flowhook.deliveries;

import dev.flowhook.auth.ProjectAccess;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/projects/{projectId}/deliveries")
public class DeliveryManagementController {
    private final ProjectAccess access;
    private final DeliveryQueries queries;
    private final DeliveryReplays replays;
    public DeliveryManagementController(ProjectAccess access,DeliveryQueries queries,DeliveryReplays replays) {
        this.access=access; this.queries=queries; this.replays=replays;
    }
    @GetMapping
    public DeliveryQueries.Page<DeliveryQueries.DeliveryView> list(@PathVariable long projectId,
            @RequestParam(defaultValue="0") int page,@RequestParam(defaultValue="20") int size,
            @RequestParam(required=false) String status,@RequestParam(required=false) Long endpointId,@RequestParam(required=false) String eventId) {
        access.requireOwner(projectId);
        return queries.list(projectId,page,size,status,endpointId,eventId);
    }
    @GetMapping("/{deliveryId}")
    public DeliveryQueries.Detail detail(@PathVariable long projectId,@PathVariable long deliveryId) {
        access.requireOwner(projectId); return queries.detail(projectId,deliveryId);
    }
    @PostMapping("/{deliveryId}/replays")
    public ResponseEntity<DeliveryReplays.Receipt> replay(@PathVariable long projectId,@PathVariable long deliveryId,
            @RequestHeader("Idempotency-Key") String key,@RequestBody ReplayRequest request) {
        access.requireOwner(projectId);
        var result=replays.replay(projectId,deliveryId,access.currentUserId(),key,request.expectedVersion(),request.reason());
        return ResponseEntity.status(result.created()?202:200).body(result.receipt());
    }
    public record ReplayRequest(Long expectedVersion,String reason) { }
}
