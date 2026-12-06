package dev.flowhook.endpoints;

import java.net.URI;
import java.util.List;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.tags.Tag;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

@RestController
@Tag(name = "전달 대상")
@RequestMapping("/api/projects/{projectId}/endpoints")
public class EndpointController {
    private final EndpointService service;

    public EndpointController(EndpointService service) {
        this.service = service;
    }

    @PostMapping
    @Operation(summary = "전달 대상 등록")
    @ApiResponse(responseCode = "201", description = "등록 완료")
    public ResponseEntity<EndpointCreated> create(@Parameter(description = "현재 실습 프로젝트는 1", example = "1") @PathVariable long projectId, @RequestBody CreateEndpointRequest request) {
        EndpointCreated endpoint = service.create(projectId, request.name(), request.url(), request.eventType());
        return ResponseEntity.created(URI.create("/api/projects/" + projectId + "/endpoints/" + endpoint.endpoint().id()))
                .cacheControl(org.springframework.http.CacheControl.noStore()).body(endpoint);
    }

    @PostMapping("/{endpointId}/signing-keys")
    @Operation(summary="기존 전달을 유지하며 새 서명키 준비",description="원문은 이 응답에만 표시합니다. 수신기에 등록한 뒤 별도 전환하세요.")
    public ResponseEntity<PreparedSigningKey> prepareSigningKey(@PathVariable long projectId,@PathVariable long endpointId) {
        return ResponseEntity.status(201).cacheControl(org.springframework.http.CacheControl.noStore())
                .body(service.prepareSigningKey(projectId,endpointId));
    }

    @PostMapping("/{endpointId}/signing-keys/activate")
    @Operation(summary="등록한 준비 서명키로 명시 전환",description="기존 delivery의 고정 키와 대상 활성 상태는 유지됩니다.")
    public Endpoint activateSigningKey(@PathVariable long projectId,@PathVariable long endpointId,
            @RequestBody ActivateSigningKeyRequest request) {
        return service.activateSigningKey(projectId,endpointId,request);
    }

    @GetMapping
    @Operation(summary = "전달 대상 목록 조회")
    public List<Endpoint> findAll(@Parameter(description = "현재 실습 프로젝트는 1", example = "1") @PathVariable long projectId) {
        return service.findAll(projectId);
    }

    @PatchMapping("/{endpointId}")
    public Endpoint update(@PathVariable long projectId,@PathVariable long endpointId,@RequestBody UpdateEndpointRequest request) {
        return service.update(projectId,endpointId,request.name(),request.url(),request.eventType(),request.active());
    }
    public record UpdateEndpointRequest(String name,String url,String eventType,boolean active){}

    public record CreateEndpointRequest(
            @Schema(example = "배송 서비스") String name,
            @Schema(example = "https://partner.example.com/webhooks") String url,
            @Schema(example = "order.created", minLength = 1, maxLength = 128) String eventType) {
    }
}
