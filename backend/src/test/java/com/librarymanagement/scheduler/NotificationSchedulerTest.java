package com.librarymanagement.scheduler;

import com.librarymanagement.email.NotificationDeliveryRepository.DeliverySummary;
import org.junit.jupiter.api.Test;

import java.sql.SQLException;
import java.time.LocalDate;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class NotificationSchedulerTest {
    @Test
    void runsGenerationImmediatelyAndInvokesDeliveryWhenEnabled() throws InterruptedException {
        AtomicBoolean generationRan = new AtomicBoolean();
        CountDownLatch deliveryRan = new CountDownLatch(1);
        ScheduledExecutorService executor = Executors.newSingleThreadScheduledExecutor();
        try {
            NotificationScheduler scheduler = new NotificationScheduler(
                    asOfDate -> {
                        assertTrue(asOfDate != null);
                        generationRan.set(true);
                        return new NotificationScheduler.GenerationSummary(1, 2);
                    },
                    () -> {
                        deliveryRan.countDown();
                        return new DeliverySummary(3, 3, 0);
                    },
                    true
            );

            scheduler.start(executor);

            assertTrue(deliveryRan.await(2, TimeUnit.SECONDS));
            assertTrue(generationRan.get());
        } finally {
            executor.shutdownNow();
        }
    }

    @Test
    void generatesPendingNotificationsWithoutCallingDeliveryWhenDisabled() {
        AtomicBoolean generationRan = new AtomicBoolean();
        AtomicBoolean deliveryRan = new AtomicBoolean();
        NotificationScheduler scheduler = new NotificationScheduler(
                asOfDate -> {
                    generationRan.set(true);
                    return new NotificationScheduler.GenerationSummary(1, 0);
                },
                () -> {
                    deliveryRan.set(true);
                    return new DeliverySummary(0, 0, 0);
                },
                false
        );

        scheduler.runOnce(LocalDate.of(2026, 11, 25));

        assertTrue(generationRan.get());
        assertFalse(deliveryRan.get());
    }

    @Test
    void logsFailureInsteadOfCallingDeliveryAfterGenerationFails() {
        AtomicBoolean deliveryRan = new AtomicBoolean();
        NotificationScheduler scheduler = new NotificationScheduler(
                asOfDate -> {
                    throw new SQLException("simulated generation failure");
                },
                () -> {
                    deliveryRan.set(true);
                    return new DeliverySummary(0, 0, 0);
                },
                true
        );

        scheduler.runOnce(LocalDate.of(2026, 11, 25));

        assertFalse(deliveryRan.get());
    }
}
