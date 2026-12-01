package dev.flowhook.deliveries;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.util.List;
import java.util.Set;
import com.fasterxml.jackson.annotation.JsonRawValue;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

@Repository
public class DeliveryQueries {
    private final JdbcClient jdbc;
    public DeliveryQueries(JdbcClient jdbc) { this.jdbc=jdbc; }

    static final String SELECT = """
            SELECT d.*,ep.url AS current_endpoint_url,ep.active AS endpoint_active,
                   a.outcome,a.http_status,a.duration_ms,a.recovery_reason
            FROM public.deliveries d JOIN public.events e ON e.id=d.event_id
            JOIN public.endpoints ep ON ep.id=d.endpoint_id AND ep.project_id=e.project_id
            LEFT JOIN LATERAL (SELECT outcome,http_status,duration_ms,recovery_reason
                FROM public.delivery_attempts WHERE delivery_id=d.id ORDER BY attempt_no DESC LIMIT 1) a ON true
            """;

    public static void validatePage(int page,int size) {
        if(page<0 || size<1 || size>100) throw new ResponseStatusException(HttpStatus.BAD_REQUEST,"page는 0 이상, size는 1~100입니다.");
    }

    @Transactional(readOnly=true,timeout=5)
    public Page<DeliveryView> list(long project,int page,int size,String status,Long endpoint,String eventId) {
        validatePage(page,size);
        if(status!=null && !Set.of("PENDING","PROCESSING","RETRY_WAIT","SUCCEEDED","DEAD").contains(status))
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST,"잘못된 전달 상태입니다.");
        var query=jdbc.sql(SELECT+" WHERE e.project_id=:project"
                +(status==null?"":" AND d.status=:status")+(endpoint==null?"":" AND d.endpoint_id=:endpoint")
                +(eventId==null?"":" AND e.event_id=:event")+" ORDER BY d.id DESC LIMIT :limit OFFSET :offset")
                .param("project",project).param("limit",size+1).param("offset",(long)page*size);
        if(status!=null) query=query.param("status",status);
        if(endpoint!=null) query=query.param("endpoint",endpoint);
        if(eventId!=null) query=query.param("event",eventId);
        var rows=query.query((rs,n)->view(rs)).list();
        return new Page<>(rows.subList(0,Math.min(size,rows.size())),page,size,rows.size()>size);
    }

    @Transactional(readOnly=true,timeout=5)
    public Detail detail(long project,long id) {
        var delivery=jdbc.sql(SELECT+" WHERE e.project_id=:project AND d.id=:id").param("project",project).param("id",id)
                .query((rs,n)->new DetailedDelivery(view(rs),rs.getString("payload"),rs.getString("current_endpoint_url"),rs.getBoolean("endpoint_active"))).optional()
                .orElseThrow(()->new ResponseStatusException(HttpStatus.NOT_FOUND));
        var event=jdbc.sql("SELECT e.id,e.event_id,e.type,e.data::text,e.received_at FROM public.events e JOIN public.deliveries d ON d.event_id=e.id WHERE d.id=:id AND e.project_id=:project")
                .param("id",id).param("project",project).query((rs,n)->new EventView(rs.getLong(1),rs.getString(2),rs.getString(3),rs.getString(4),instant(rs,"received_at"))).single();
        var attempts=jdbc.sql("SELECT * FROM public.delivery_attempts WHERE delivery_id=:id ORDER BY attempt_no")
                .param("id",id).query((rs,n)->new Attempt(rs.getLong("id"),rs.getInt("attempt_no"),rs.getInt("round_no"),rs.getInt("round_attempt_no"),instant(rs,"started_at"),instant(rs,"finished_at"),rs.getString("outcome"),(Integer)rs.getObject("http_status"),(Long)rs.getObject("duration_ms"),base64(rs.getBytes("response_body")),rs.getBoolean("response_truncated"),rs.getString("recovery_reason"))).list();
        var replays=jdbc.sql("SELECT id,round_no,requested_by,reason,created_at,expected_version,resulting_version FROM public.delivery_replays WHERE delivery_id=:id ORDER BY id")
                .param("id",id).query(ReplayAudit.class).list();
        return new Detail(delivery,event,attempts,replays);
    }

    private static DeliveryView view(ResultSet rs) throws SQLException {
        return new DeliveryView(rs.getLong("id"),rs.getLong("event_id"),rs.getLong("endpoint_id"),rs.getString("target_url"),rs.getString("status"),rs.getString("outcome"),(Integer)rs.getObject("http_status"),(Long)rs.getObject("duration_ms"),rs.getInt("attempt_count"),instant(rs,"next_attempt_at"),instant(rs,"lease_expires_at"),rs.getString("recovery_reason"),rs.getInt("current_round"),rs.getInt("attempt_count")-rs.getInt("round_start_attempt"),rs.getLong("version"));
    }
    private static String base64(byte[] bytes) { return bytes==null?null:java.util.Base64.getEncoder().encodeToString(bytes); }
    private static Instant instant(ResultSet rs,String name) throws SQLException { var value=rs.getTimestamp(name); return value==null?null:value.toInstant(); }
    public record Page<T>(List<T> content,int page,int size,boolean hasNext) { }
    public record DeliveryView(long id,long eventId,long endpointId,String targetUrl,String status,String outcome,Integer httpStatus,Long durationMs,int attemptCount,Instant nextAttemptAt,Instant leaseExpiresAt,String recoveryReason,int currentRound,int roundAttemptCount,long version) { }
    public record DetailedDelivery(@com.fasterxml.jackson.annotation.JsonUnwrapped DeliveryView fields,@JsonRawValue String payload,String currentEndpointUrl,boolean endpointActive) { }
    public record EventView(long id,String eventId,String type,@JsonRawValue String data,Instant receivedAt) { }
    public record Attempt(long id,int attemptNo,int roundNo,int roundAttemptNo,Instant startedAt,Instant finishedAt,String outcome,Integer httpStatus,Long durationMs,String responseBodyBase64,boolean responseTruncated,String recoveryReason) { }
    public record ReplayAudit(long id,int roundNo,long requestedBy,String reason,Instant createdAt,long expectedVersion,long resultingVersion) { }
    public record Detail(DetailedDelivery delivery,EventView event,List<Attempt> attempts,List<ReplayAudit> replays) { }
}
