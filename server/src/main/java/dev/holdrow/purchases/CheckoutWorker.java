package dev.holdrow.purchases;

import dev.holdrow.domain.Backoff;
import dev.holdrow.domain.PaymentStatus;
import dev.holdrow.payments.PaymentProvider;
import dev.holdrow.purchases.PurchaseStore.Task;
import io.micrometer.observation.Observation;
import io.micrometer.observation.ObservationRegistry;
import jakarta.annotation.PreDestroy;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.Semaphore;
import java.util.concurrent.ThreadLocalRandom;
import java.util.concurrent.TimeUnit;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.slf4j.event.Level;
import org.springframework.dao.DataAccessException;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.TransactionException;

/**
 * Goes on with every purchase that is not finished, whoever began it. It never keeps a transaction open while it talks to
 * the provider. If it dies at any point, the purchase is due again when its lease ends.
 */
@Component
public class CheckoutWorker {

    private static final Logger LOG = LoggerFactory.getLogger(CheckoutWorker.class);

    /** After so many attempts somebody should have a look. That is a few minutes. */
    private static final int MANY = 12;

    private final PurchaseStore purchases;
    private final PurchaseService service;
    private final PaymentProvider provider;
    private final CheckoutProperties properties;
    private final ObservationRegistry observations;
    private final Backoff backoff;
    private final Semaphore free;
    private final ExecutorService threads = Executors.newVirtualThreadPerTaskExecutor();

    CheckoutWorker(
            PurchaseStore purchases,
            PurchaseService service,
            PaymentProvider provider,
            CheckoutProperties properties,
            ObservationRegistry observations) {
        this.purchases = purchases;
        this.service = service;
        this.provider = provider;
        this.properties = properties;
        this.observations = observations;
        this.backoff = new Backoff(properties.firstRetry(), properties.longestRetry());
        this.free = new Semaphore(properties.parallel());
    }

    @Scheduled(fixedDelayString = "${holdrow.checkout.interval}")
    public void run() {
        try {
            claim(null, properties.parallel());
        } catch (DataAccessException | TransactionException e) {
            LOG.warn("Could not look for unfinished purchases, will try again: {}", e.getMessage());
        }
    }

    /** Begins at once instead of at the next look. If that is not possible, the next look finds it. */
    void begin(UUID purchase) {
        try {
            claim(purchase, 1);
        } catch (DataAccessException | TransactionException e) {
            LOG.info("A purchase has to wait for the next look: {}", e.getMessage());
        }
    }

    private void claim(@Nullable UUID only, int most) {
        int permits = 0;
        while (permits < most && free.tryAcquire()) {
            permits++;
        }
        int unused = permits;
        try {
            if (permits > 0) {
                List<Task> tasks = purchases.claim(only, permits, properties.lease());
                for (Task task : tasks) {
                    threads.execute(() -> {
                        try {
                            // A trace of its own: the request that began the purchase may be over for days.
                            Observation.createNotStarted("holdrow.checkout.step", observations)
                                    .lowCardinalityKeyValue(
                                            "state", task.state().name())
                                    .highCardinalityKeyValue(
                                            "purchase", task.id().toString())
                                    .observe(() -> step(task));
                        } finally {
                            free.release();
                        }
                    });
                    unused--;
                }
            }
        } catch (RejectedExecutionException e) {
            LOG.info("Stopping. Somebody else goes on with the purchases that are left.");
        } finally {
            free.release(unused);
        }
    }

    private void step(Task task) {
        try {
            PaymentStatus status = switch (task.state()) {
                case PAYING -> {
                    if (!task.isLate()) {
                        yield provider.pay(task.id(), task.amountMinor(), task.currency(), task.method());
                    }
                    yield service.stopWaiting(task.id()) ? provider.cancel(task.id()) : PaymentStatus.PENDING;
                }
                case CANCELLING -> provider.cancel(task.id());
                case REFUNDING -> provider.refund(task.id());
                case CONFIRMED, FAILED, REFUNDED -> PaymentStatus.PENDING;
            };
            service.ended(task.id(), status);
            if (status == PaymentStatus.PENDING) {
                if (task.attempts() >= MANY) {
                    LOG.warn(
                            "Purchase {} is still in state {} after {} attempts, the provider says that it is pending",
                            task.id(),
                            task.state(),
                            task.attempts());
                }
                tryAgain(task);
            }
        } catch (RuntimeException e) {
            LOG.atLevel(task.attempts() < MANY ? Level.INFO : Level.WARN)
                    .log(
                            "Attempt {} for purchase {} in state {} failed: {}",
                            task.attempts(),
                            task.id(),
                            task.state(),
                            e.toString());
            tryAgain(task);
        }
    }

    /** Does nothing if the purchase has moved on: then its next attempt is due already. */
    private void tryAgain(Task task) {
        try {
            purchases.tryAgain(task, backoff.after(task.attempts(), ThreadLocalRandom.current()));
        } catch (DataAccessException | TransactionException e) {
            LOG.warn("Could not plan the next attempt, the lease of the purchase has to end: {}", e.getMessage());
        }
    }

    /** What is not finished in time is continued by somebody else. */
    @PreDestroy
    void stop() throws InterruptedException {
        threads.shutdown();
        if (!threads.awaitTermination(5, TimeUnit.SECONDS)) {
            threads.shutdownNow();
        }
    }
}
