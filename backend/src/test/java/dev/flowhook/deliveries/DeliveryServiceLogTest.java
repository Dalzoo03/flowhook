package dev.flowhook.deliveries;

import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import dev.flowhook.observability.DeliveryMetrics;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class DeliveryServiceLogTest {
    @Test void oneDeliveryIsTraceableWithoutSecretsOrPayload() {
        var transactions = mock(DeliveryTransactions.class);
        var sender = mock(LocalWebhookSender.class);
        var claim = new DeliveryTransactions.Claim(42, 7, "http://127.0.0.1:9/hook?token=SECRET-URL",
                "{\"card\":\"SECRET-PAYLOAD\"}", 2, UUID.randomUUID(), 3, UUID.randomUUID());
        when(transactions.claim(1, 42)).thenReturn(claim);
        var sent = new LocalWebhookSender.SendResult("HTTP_5XX", 500, 12, "SECRET-BODY".getBytes(), false, null);
        when(sender.send(claim)).thenReturn(sent);
        when(transactions.finish(claim, sent)).thenReturn(
                new DeliveryTransactions.DeliveryResult(42, 7, "RETRY_SCHEDULED", "HTTP_5XX", 500, 12, 2, null));
        var service = new DeliveryService(transactions, sender, mock(DeliveryMetrics.class), mock(DeliverySigningKeys.class));

        var logger = (Logger) LoggerFactory.getLogger(DeliveryService.class);
        var appender = new ListAppender<ILoggingEvent>();
        appender.start();
        logger.addAppender(appender);
        try { service.sendOnce(1, 42); } finally { logger.detachAppender(appender); }

        var lines = appender.list.stream().map(ILoggingEvent::getFormattedMessage).toList();
        assertEquals(2, lines.size(), lines.toString());
        String trace = lines.get(0).replaceAll(".*traceId=(\\S+).*", "$1");
        for (String line : lines) {
            assertTrue(line.contains("traceId=" + trace) && line.contains("deliveryId=42") && line.contains("attemptId=7"), line);
            assertFalse(line.contains("SECRET") || line.contains("127.0.0.1"), line);
        }
        assertTrue(lines.get(1).contains("status=RETRY_SCHEDULED") && lines.get(1).contains("httpStatus=500"), lines.get(1));
    }
}
