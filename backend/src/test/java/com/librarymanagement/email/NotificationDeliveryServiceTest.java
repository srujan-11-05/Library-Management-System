package com.librarymanagement.email;

import com.librarymanagement.email.NotificationDeliveryRepository.DeliverySummary;
import com.librarymanagement.email.NotificationDeliveryRepository.PendingNotification;
import com.librarymanagement.email.NotificationDeliveryRepository.SingleDeliveryResult;
import com.librarymanagement.email.NotificationDeliveryRepository.SingleDeliveryStatus;
import jakarta.mail.MessagingException;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class NotificationDeliveryServiceTest {
    @Test
    void sendsPlainTextAndEscapedHtmlAndRecordsSuccessThroughMockedDelivery() throws Exception {
        FakeRepository repository = new FakeRepository(List.of(
                new PendingNotification(1, "student@example.test", "Due soon", "Read <Clean Code> & return.")
        ));
        List<String> sentBodies = new ArrayList<>();
        EmailSender mockedEmailSender = (recipient, subject, plainTextBody, htmlBody) -> {
            assertEquals("student@example.test", recipient);
            assertEquals("Due soon", subject);
            sentBodies.add(plainTextBody);
            sentBodies.add(htmlBody);
        };

        DeliverySummary summary = new NotificationDeliveryService(repository, mockedEmailSender, true)
                .deliverPendingBatch();

        assertEquals(1, summary.found());
        assertEquals(1, summary.sent());
        assertEquals(0, summary.failed());
        assertEquals(List.of(
                "Read <Clean Code> & return.",
                "<!doctype html><html><body><p>Read &lt;Clean Code&gt; &amp; return.</p></body></html>"
        ), sentBodies);
        assertTrue(repository.outcomes.get(0).delivered());
    }

    @Test
    void recordsFailedDeliveryWithoutPersistingProviderErrorDetails() throws Exception {
        FakeRepository repository = new FakeRepository(List.of(
                new PendingNotification(2, "student@example.test", "Notice", "Body")
        ));
        EmailSender mockedEmailSender = (recipient, subject, plainTextBody, htmlBody) -> {
            throw new MessagingException("do-not-persist-this-provider-detail");
        };

        DeliverySummary summary = new NotificationDeliveryService(repository, mockedEmailSender, true)
                .deliverPendingBatch();

        assertEquals(1, summary.found());
        assertEquals(0, summary.sent());
        assertEquals(1, summary.failed());
        assertFalse(repository.outcomes.get(0).delivered());
        assertTrue(repository.outcomes.get(0).error().contains("MessagingException"));
        assertFalse(repository.outcomes.get(0).error().contains("do-not-persist-this-provider-detail"));
    }

    @Test
    void leavesPendingNotificationsUntouchedWhenDeliveryIsDisabled() throws Exception {
        FakeRepository repository = new FakeRepository(List.of(
                new PendingNotification(3, "student@example.test", "Notice", "Body")
        ));
        AtomicBoolean senderCalled = new AtomicBoolean();
        EmailSender mockedEmailSender = (recipient, subject, plainTextBody, htmlBody) ->
                senderCalled.set(true);

        DeliverySummary summary = new NotificationDeliveryService(repository, mockedEmailSender, false)
                .deliverPendingBatch();

        assertEquals(0, summary.found());
        assertEquals(0, summary.sent());
        assertEquals(0, summary.failed());
        assertTrue(repository.outcomes.isEmpty());
        assertFalse(senderCalled.get());
    }

    @Test
    void explicitlySendsOnlyTheSelectedPendingNotificationWhenAutomaticDeliveryIsDisabled() throws Exception {
        FakeSingleRepository repository = new FakeSingleRepository(
                new PendingNotification(42, "student@example.test", "Library Notification Test", "Test body")
        );
        List<String> sentSubjects = new ArrayList<>();
        EmailSender mockedEmailSender = (recipient, subject, plainTextBody, htmlBody) -> sentSubjects.add(subject);
        NotificationDeliveryService service = new NotificationDeliveryService(repository, mockedEmailSender, false);

        SingleDeliveryResult result = service.deliverPendingNotification(42);

        assertEquals(SingleDeliveryStatus.SENT, result.status());
        assertEquals(List.of(42L), repository.attemptedNotificationIds);
        assertEquals(List.of("Library Notification Test"), sentSubjects);
    }

    @Test
    void recordsFailedSingleDeliveryAndReturnsSanitizedError() throws Exception {
        FakeSingleRepository repository = new FakeSingleRepository(
                new PendingNotification(43, "student@example.test", "Notice", "Body")
        );
        EmailSender mockedEmailSender = (recipient, subject, plainTextBody, htmlBody) -> {
            throw new MessagingException("private-provider-error");
        };

        SingleDeliveryResult result = new NotificationDeliveryService(repository, mockedEmailSender, false)
                .deliverPendingNotification(43);

        assertEquals(SingleDeliveryStatus.FAILED, result.status());
        assertTrue(result.error().contains("MessagingException"));
        assertFalse(result.error().contains("private-provider-error"));
        assertEquals(1, repository.attemptedNotificationIds.size());
    }

    @Test
    void doesNotSendAnAlreadyProcessedNotificationAgain() throws Exception {
        FakeSingleRepository repository = new FakeSingleRepository(
                new PendingNotification(44, "student@example.test", "Notice", "Body")
        );
        AtomicInteger sendCount = new AtomicInteger();
        EmailSender mockedEmailSender = (recipient, subject, plainTextBody, htmlBody) ->
                sendCount.incrementAndGet();
        NotificationDeliveryService service = new NotificationDeliveryService(repository, mockedEmailSender, false);

        assertEquals(SingleDeliveryStatus.SENT, service.deliverPendingNotification(44).status());
        assertEquals(SingleDeliveryStatus.NOT_PENDING, service.deliverPendingNotification(44).status());

        assertEquals(1, repository.attemptedNotificationIds.size());
        assertEquals(1, sendCount.get());
    }

    private static final class FakeRepository implements NotificationDeliveryRepository {
        private final List<PendingNotification> pending;
        private final List<DeliveryOutcome> outcomes = new ArrayList<>();

        private FakeRepository(List<PendingNotification> pending) {
            this.pending = pending;
        }

        @Override
        public DeliverySummary deliverPendingBatch(int batchSize, DeliveryAttempt deliveryAttempt) {
            int sent = 0;
            int failed = 0;
            for (PendingNotification notification : pending.stream().limit(batchSize).toList()) {
                DeliveryOutcome outcome = deliveryAttempt.send(notification);
                outcomes.add(outcome);
                if (outcome.delivered()) {
                    sent++;
                } else {
                    failed++;
                }
            }
            return new DeliverySummary(sent + failed, sent, failed);
        }

        @Override
        public SingleDeliveryResult deliverPendingNotification(long notificationId, DeliveryAttempt deliveryAttempt) {
            return new SingleDeliveryResult(SingleDeliveryStatus.NOT_FOUND, null);
        }
    }

    private static final class FakeSingleRepository implements NotificationDeliveryRepository {
        private final PendingNotification selectedNotification;
        private final List<Long> attemptedNotificationIds = new ArrayList<>();
        private boolean pending = true;

        private FakeSingleRepository(PendingNotification selectedNotification) {
            this.selectedNotification = selectedNotification;
        }

        @Override
        public DeliverySummary deliverPendingBatch(int batchSize, DeliveryAttempt deliveryAttempt) {
            throw new UnsupportedOperationException("This fake only supports single-notification delivery.");
        }

        @Override
        public SingleDeliveryResult deliverPendingNotification(long notificationId, DeliveryAttempt deliveryAttempt) {
            if (selectedNotification.notificationId() != notificationId) {
                return new SingleDeliveryResult(SingleDeliveryStatus.NOT_FOUND, null);
            }
            if (!pending) {
                return new SingleDeliveryResult(SingleDeliveryStatus.NOT_PENDING, null);
            }

            attemptedNotificationIds.add(notificationId);
            DeliveryOutcome outcome = deliveryAttempt.send(selectedNotification);
            pending = false;
            return outcome.delivered()
                    ? new SingleDeliveryResult(SingleDeliveryStatus.SENT, null)
                    : new SingleDeliveryResult(SingleDeliveryStatus.FAILED, outcome.error());
        }
    }
}
