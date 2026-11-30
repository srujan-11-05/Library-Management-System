package com.librarymanagement.email;

import java.sql.SQLException;

public interface NotificationDeliveryRepository {
    DeliverySummary deliverPendingBatch(int batchSize, DeliveryAttempt deliveryAttempt) throws SQLException;

    SingleDeliveryResult deliverPendingNotification(long notificationId, DeliveryAttempt deliveryAttempt)
            throws SQLException;

    record PendingNotification(long notificationId, String recipientEmail, String subject, String body) {
    }

    enum SingleDeliveryStatus {
        SENT,
        FAILED,
        NOT_FOUND,
        NOT_PENDING,
        NOT_DUE
    }

    record SingleDeliveryResult(SingleDeliveryStatus status, String error) {
    }

    record DeliveryOutcome(boolean delivered, String error) {
        public static DeliveryOutcome success() {
            return new DeliveryOutcome(true, null);
        }

        public static DeliveryOutcome failure(String error) {
            if (error == null || error.isBlank()) {
                throw new IllegalArgumentException("A failure description is required.");
            }
            return new DeliveryOutcome(false, error);
        }
    }

    record DeliverySummary(int found, int sent, int failed) {
    }

    @FunctionalInterface
    interface DeliveryAttempt {
        DeliveryOutcome send(PendingNotification notification);
    }
}
