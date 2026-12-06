package dev.flowhook.deliveries;

import dev.flowhook.observability.DeliveryMetrics;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

@Service
public class DeliveryService {
    private static final Logger LOG = LoggerFactory.getLogger(DeliveryService.class);
    private final DeliveryTransactions transactions;
    private final LocalWebhookSender sender;
    private final DeliveryMetrics metrics;
    private final DeliverySigningKeys keys;

    public DeliveryService(DeliveryTransactions transactions, LocalWebhookSender sender, DeliveryMetrics metrics, DeliverySigningKeys keys) {
        this.keys = keys;
        this.transactions = transactions;
        this.sender = sender;
        this.metrics = metrics;
    }

    @Transactional(propagation = Propagation.NEVER)
    public DeliveryTransactions.DeliveryResult sendOnce(long projectId, long id) {
        keys.requireReady();
        String traceId = UUID.randomUUID().toString();
        var claim = transactions.claim(projectId, id);
        // 비밀·URL·payload·응답 본문은 남기지 않는다. deliveries.event_id로 이벤트와 연결한다.
        LOG.info("Delivery claimed traceId={} projectId={} deliveryId={} attemptId={} attempt={} endpointId={}",
                traceId, projectId, claim.id(), claim.attemptId(), claim.attemptCount(), claim.endpointId());
        var result = sender.send(claim);
        metrics.record(result.outcome(), result.durationMs());
        var finished = transactions.finish(claim, result);
        LOG.info("Delivery finished traceId={} deliveryId={} attemptId={} status={} outcome={} httpStatus={} durationMs={} nextAttemptAt={}",
                traceId, finished.deliveryId(), finished.attemptId(), finished.status(), finished.outcome(),
                finished.httpStatus(), finished.durationMs(), finished.nextAttemptAt());
        return finished;
    }
}
