package dev.flowhook.deliveries;

import java.util.Objects;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

@Service
public class DeliveryReplays {
    private final JdbcClient jdbc;
    public DeliveryReplays(JdbcClient jdbc) { this.jdbc=jdbc; }

    @Transactional(timeout=5)
    public Result replay(long project,long delivery,long requester,String key,Long expectedVersion,String reason) {
        if(key==null || key.isBlank() || key.length()>128 || expectedVersion==null || expectedVersion<0 || (reason!=null && reason.length()>500))
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST,"유효한 Idempotency-Key, expectedVersion, 500자 이내 사유가 필요합니다.");
        // 같은 delivery의 재처리·전송과 endpoint 중지를 짧은 잠금 안에서 직렬화한다.
        var state=jdbc.sql("""
                SELECT d.status,d.version,d.current_round,ep.active FROM public.deliveries d
                JOIN public.events e ON e.id=d.event_id JOIN public.endpoints ep ON ep.id=d.endpoint_id AND ep.project_id=e.project_id
                WHERE d.id=:delivery AND e.project_id=:project FOR UPDATE OF d,ep
                """).param("delivery",delivery).param("project",project).query(State.class).optional()
                .orElseThrow(()->new ResponseStatusException(HttpStatus.NOT_FOUND));
        var original=jdbc.sql("SELECT id,expected_version,reason,round_no,resulting_version FROM public.delivery_replays WHERE delivery_id=:id AND idempotency_key=:key")
                .param("id",delivery).param("key",key).query(Original.class).optional();
        if(original.isPresent()) {
            var saved=original.get();
            if(saved.expectedVersion()!=expectedVersion || !Objects.equals(saved.reason(),reason))
                throw new dev.flowhook.api.ApiProblem(HttpStatus.CONFLICT,"REPLAY_KEY_CONFLICT","같은 요청 키에 다른 입력을 사용할 수 없습니다.");
            return new Result(false,new Receipt(saved.id(),delivery,saved.roundNo(),saved.resultingVersion(),"PENDING"));
        }
        if(state.version()!=expectedVersion) throw new dev.flowhook.api.ApiProblem(HttpStatus.CONFLICT,"STALE_VERSION","전달 상태가 변경됐습니다. 새로 조회하세요.");
        if(!"DEAD".equals(state.status()) || !state.active()) throw new dev.flowhook.api.ApiProblem(HttpStatus.CONFLICT,"REPLAY_NOT_ALLOWED","활성 목적지의 DEAD 전달만 재처리할 수 있습니다.");
        long version=state.version()+1;
        int round=state.currentRound()+1;
        jdbc.sql("""
                UPDATE public.deliveries SET status='PENDING',current_round=:round,round_start_attempt=attempt_count,
                    version=:version,next_attempt_at=NULL,lease_token=NULL,lease_expires_at=NULL WHERE id=:id
                """).param("round",round).param("version",version).param("id",delivery).update();
        long replay=jdbc.sql("""
                INSERT INTO public.delivery_replays(delivery_id,idempotency_key,expected_version,reason,requested_by,round_no,resulting_version)
                VALUES(:delivery,:key,:expected,:reason,:requester,:round,:version) RETURNING id
                """).param("delivery",delivery).param("key",key).param("expected",expectedVersion).param("reason",reason)
                .param("requester",requester).param("round",round).param("version",version).query(Long.class).single();
        return new Result(true,new Receipt(replay,delivery,round,version,"PENDING"));
    }
    record State(String status,long version,int currentRound,boolean active) { }
    record Original(long id,long expectedVersion,String reason,int roundNo,long resultingVersion) { }
    public record Receipt(long replayId,long deliveryId,int roundNo,long version,String status) { }
    public record Result(boolean created,Receipt receipt) { }
}
