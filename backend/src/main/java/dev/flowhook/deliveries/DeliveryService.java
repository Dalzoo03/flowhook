package dev.flowhook.deliveries;

import dev.flowhook.observability.DeliveryMetrics;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

@Service
public class DeliveryService {
    private final DeliveryTransactions transactions;
    private final LocalWebhookSender sender;
    private final DeliveryMetrics metrics;

    public DeliveryService(DeliveryTransactions transactions, LocalWebhookSender sender, DeliveryMetrics metrics) {
        this.transactions = transactions;
        this.sender = sender;
        this.metrics = metrics;
    }

    @Transactional(propagation = Propagation.NEVER)
    public DeliveryTransactions.DeliveryResult sendOnce(long projectId, long id) {
        var claim = transactions.claim(projectId, id);
        var result = sender.send(claim.id(), claim.targetUrl(), claim.payload());
        metrics.record(result.outcome(), result.durationMs());
        return transactions.finish(claim, result);
    }
}
