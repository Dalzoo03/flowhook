package dev.flowhook.events;

import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import dev.flowhook.endpoints.EndpointRepository;
import java.util.Map;
import java.util.Optional;
import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;
import tools.jackson.databind.json.JsonMapper;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class EventServiceLogTest {
    @Test void acceptedLogOmitsUserEventIdAndNewlines() {
        var events = mock(EventRepository.class);
        var saved = mock(EventEntity.class);
        when(saved.getId()).thenReturn(5L);
        when(events.findExisting(anyLong(), any(), any(), any())).thenReturn(Optional.empty());
        when(events.save(any())).thenReturn(saved);
        when(events.createDeliveries(anyLong(), anyLong(), any(), any(), any())).thenReturn(2);
        var service = new EventService(events, mock(EndpointRepository.class), JsonMapper.builder().build());
        String eventId = "evt\nFAKE level=ERROR SENTINEL-EVENT-ID";

        var logger = (Logger) LoggerFactory.getLogger(EventService.class);
        var appender = new ListAppender<ILoggingEvent>();
        appender.start();
        logger.addAppender(appender);
        try { service.accept(1, new EventRequest(eventId, "demo", Map.of())); } finally { logger.detachAppender(appender); }

        var lines = appender.list.stream().map(ILoggingEvent::getFormattedMessage).filter(l -> l.startsWith("Event accepted")).toList();
        assertEquals(1, lines.size(), appender.list.toString());
        String line = lines.get(0);
        assertTrue(line.contains("eventRowId=5") && line.contains("deliveries=2"), line);
        assertFalse(line.contains("SENTINEL") || line.contains("\n") || line.contains("\r"), line);
    }
}
