package dev.flowhook.endpoints;

import java.net.URI;
import java.net.URISyntaxException;
import java.util.List;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;
import dev.flowhook.deliveries.LocalReceiverPolicy;

@Service
public class EndpointService {
    private final EndpointRepository repository;
    private final EndpointSigningKeys signingKeys;
    private final dev.flowhook.deliveries.DeliverySigningKeys protection;
    private final LocalReceiverPolicy localReceiver;
    private final dev.flowhook.auth.ProjectAccess access;

    public EndpointService(EndpointRepository repository, LocalReceiverPolicy localReceiver, dev.flowhook.auth.ProjectAccess access, EndpointSigningKeys signingKeys, dev.flowhook.deliveries.DeliverySigningKeys protection) {
        this.protection=protection;
        this.signingKeys=signingKeys;
        this.access=access;
        this.repository = repository;
        this.localReceiver = localReceiver;
    }

    @Transactional(isolation = Isolation.READ_COMMITTED, timeout = 10)
    public EndpointCreated create(long projectId, String name, String url, String eventType) {
        requireProject(projectId);
        if (name == null || name.strip().isEmpty() || name.strip().length() > 80) {
            throw badRequest("이름은 공백을 제외하고 1~80자여야 합니다.");
        }
        if (eventType == null || eventType.isBlank() || eventType.length() > 128) {
            throw badRequest("구독 이벤트 유형은 1~128자여야 합니다.");
        }
        requireHttpsUrl(url);
        repository.lockProject(projectId);
        if (repository.countByProjectId(projectId) >= 10) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "프로젝트당 전달 대상은 최대 10개입니다.");
        }
        var configuration=signingKeys.configuration();
        var endpoint=new EndpointEntity(projectId,name.strip(),url,eventType);
        if(configuration.enabled()) endpoint.update(name.strip(),url,eventType,false);
        endpoint=repository.saveAndFlush(endpoint);
        if(!configuration.enabled()) return new EndpointCreated(endpoint.toResponse(),null);
        var issued=signingKeys.issue(projectId,endpoint.toResponse().id(),configuration);
        endpoint.assignSigningKey(issued.id());
        return new EndpointCreated(endpoint.toResponse(),issued.secret());
    }

    public List<Endpoint> findAll(long projectId) {
        requireProject(projectId);
        return repository.findAllByProjectIdOrderById(projectId).stream().map(EndpointEntity::toResponse).toList();
    }

    @Transactional(timeout=10)
    public Endpoint update(long projectId,long id,String name,String url,String eventType,boolean active) {
        requireProject(projectId);
        if(name==null||name.strip().isBlank()||name.strip().length()>80||eventType==null||eventType.isBlank()||eventType.length()>128) throw badRequest("이름과 이벤트 유형을 확인하세요.");
        requireHttpsUrl(url);
        repository.lockProject(projectId);
        var endpoint=endpoint(projectId,id);
        endpoint.update(name.strip(),url,eventType,active);
        return endpoint.toResponse();
    }

    @Transactional(timeout=10)
    public PreparedSigningKey prepareSigningKey(long projectId,long id) {
        requireProject(projectId);
        repository.lockProject(projectId);
        var endpoint=endpoint(projectId,id);
        var configuration=requireKeyCutover();
        var current=endpoint.toResponse();
        var issued=signingKeys.issue(projectId,id,configuration);
        endpoint.prepareSigningKey(issued.id());
        return new PreparedSigningKey(issued.id(),current.signingKeyId(),current.url(),issued.secret());
    }

    @Transactional(timeout=10)
    public Endpoint activateSigningKey(long projectId,long id,ActivateSigningKeyRequest request) {
        requireProject(projectId);
        repository.lockProject(projectId);
        var endpoint=endpoint(projectId,id);
        requireKeyCutover();
        if(request.signingKeyId()==null || request.expectedUrl()==null || request.expectedUrl().isBlank() || !request.receiverReady()) {
            throw badRequest("키 ID·확인한 URL과 수신기 등록 완료 확인이 필요합니다.");
        }
        var current=endpoint.toResponse();
        if(!request.expectedUrl().equals(current.url())) throw keyConflict();
        if(request.signingKeyId().equals(current.signingKeyId())) return current;
        if(!java.util.Objects.equals(request.expectedCurrentKeyId(),current.signingKeyId())
                || !request.signingKeyId().equals(current.preparedSigningKeyId())) throw keyConflict();
        protection.validate(id,request.signingKeyId());
        endpoint.activatePreparedKey();
        return endpoint.toResponse();
    }

    private EndpointEntity endpoint(long projectId,long id) {
        return repository.findById(id).filter(e->e.toResponse().projectId()==projectId)
                .orElseThrow(()->new ResponseStatusException(HttpStatus.NOT_FOUND,"전달 대상을 찾을 수 없습니다."));
    }

    private EndpointSigningKeys.Configuration requireKeyCutover() {
        var configuration=signingKeys.configuration();
        if(!configuration.enabled() || !configuration.cutoverEnabled()) throw new dev.flowhook.api.ApiProblem(HttpStatus.CONFLICT,
                "SIGNING_KEY_CUTOVER_DISABLED","서명키 전환 준비가 완료되지 않았습니다.");
        return configuration;
    }

    private dev.flowhook.api.ApiProblem keyConflict() {
        return new dev.flowhook.api.ApiProblem(HttpStatus.CONFLICT,"SIGNING_KEY_CONFLICT",
                "현재 키·준비 키 또는 URL이 변경됐습니다. 새 상태를 확인하세요.");
    }

    private void requireProject(long projectId) {
        access.requireOwner(projectId);
    }

    private void requireHttpsUrl(String value) {
        if (localReceiver.allows(value)) return;
        if (value == null || value.isBlank()) throw badRequest("전달 URL이 필요합니다.");
        try {
            URI url = new URI(value);
            if (!"https".equalsIgnoreCase(url.getScheme()) || url.getHost() == null
                    || url.getRawUserInfo() != null || url.getRawFragment() != null
                    || url.getPort() == 0 || url.getPort() > 65535) {
                throw badRequest("사용자 정보·fragment가 없는 유효한 HTTPS URL이 필요합니다.");
            }
        } catch (URISyntaxException exception) {
            throw badRequest("유효한 HTTPS URL이 필요합니다.");
        }
    }

    private ResponseStatusException badRequest(String message) {
        return new ResponseStatusException(HttpStatus.BAD_REQUEST, message);
    }
}
