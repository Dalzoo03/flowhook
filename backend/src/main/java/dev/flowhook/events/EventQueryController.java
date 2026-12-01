package dev.flowhook.events;

import dev.flowhook.auth.ProjectAccess;
import dev.flowhook.deliveries.DeliveryQueries;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/projects/{projectId}/events")
public class EventQueryController {
    private final ProjectAccess access;
    private final EventQueries queries;
    public EventQueryController(ProjectAccess access,EventQueries queries) { this.access=access; this.queries=queries; }
    @GetMapping
    public DeliveryQueries.Page<EventQueries.EventSummary> list(@PathVariable long projectId,
            @RequestParam(defaultValue="0") int page,@RequestParam(defaultValue="20") int size) {
        access.requireOwner(projectId); return queries.list(projectId,page,size);
    }
    @GetMapping("/{eventId}")
    public EventQueries.Detail detail(@PathVariable long projectId,@PathVariable long eventId) {
        access.requireOwner(projectId); return queries.detail(projectId,eventId);
    }
}
