package dev.flowhook.deliveries;

import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

import static org.mockito.Mockito.*;

class DeliveryWorkerUnitTest {
    final DeliveryTransactions transactions = mock(DeliveryTransactions.class);
    final DeliveryService service = mock(DeliveryService.class);
    final LocalReceiverPolicy policy = mock(LocalReceiverPolicy.class);
    final DeliveryWorker worker = new DeliveryWorker(transactions, service, policy);

    void twoCandidatesFirstThrows(HttpStatus status) {
        when(policy.workerTargets()).thenReturn(List.of());
        when(transactions.findReady(any())).thenReturn(List.of(new DeliveryTransactions.Ready(1, 10), new DeliveryTransactions.Ready(1, 11)));
        when(service.sendOnce(1, 10)).thenThrow(new ResponseStatusException(status));
    }

    @Test void signingUnavailableStopsTheRestOfThePass() {
        twoCandidatesFirstThrows(HttpStatus.SERVICE_UNAVAILABLE);
        worker.runOnce();
        verify(service).sendOnce(1, 10);
        verify(service, never()).sendOnce(1, 11);
    }

    @Test void conflictContinuesWithNextCandidate() {
        twoCandidatesFirstThrows(HttpStatus.CONFLICT);
        worker.runOnce();
        verify(service).sendOnce(1, 10);
        verify(service).sendOnce(1, 11);
    }
}
