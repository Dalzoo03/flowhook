package dev.flowhook.events;

import java.time.Instant;
import java.util.List;
import com.fasterxml.jackson.annotation.JsonRawValue;
import dev.flowhook.deliveries.DeliveryQueries;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

@Repository
public class EventQueries {
    private final JdbcClient jdbc;
    public EventQueries(JdbcClient jdbc) { this.jdbc=jdbc; }
    @Transactional(readOnly=true,timeout=5)
    public DeliveryQueries.Page<EventSummary> list(long project,int page,int size) {
        DeliveryQueries.validatePage(page,size);
        var rows=jdbc.sql("SELECT id,event_id,type,matched_delivery_count,received_at FROM public.events WHERE project_id=:project ORDER BY id DESC LIMIT :limit OFFSET :offset")
                .param("project",project).param("limit",size+1).param("offset",(long)page*size).query(EventSummary.class).list();
        return new DeliveryQueries.Page<>(rows.subList(0,Math.min(size,rows.size())),page,size,rows.size()>size);
    }
    @Transactional(readOnly=true,timeout=5)
    public Detail detail(long project,long id) {
        var event=jdbc.sql("SELECT id,event_id,type,data::text,matched_delivery_count,received_at FROM public.events WHERE project_id=:project AND id=:id")
                .param("project",project).param("id",id).query(EventDetail.class).optional().orElseThrow(()->new ResponseStatusException(HttpStatus.NOT_FOUND));
        var deliveries=jdbc.sql("SELECT id,endpoint_id,target_url,status,attempt_count,current_round,version FROM public.deliveries WHERE event_id=:id ORDER BY id")
                .param("id",id).query(LinkedDelivery.class).list();
        return new Detail(event,deliveries);
    }
    public record EventSummary(long id,String eventId,String type,int matchedDeliveryCount,Instant receivedAt) { }
    public record EventDetail(long id,String eventId,String type,@JsonRawValue String data,int matchedDeliveryCount,Instant receivedAt) { }
    public record LinkedDelivery(long id,long endpointId,String targetUrl,String status,int attemptCount,int currentRound,long version) { }
    public record Detail(EventDetail event,List<LinkedDelivery> deliveries) { }
}
