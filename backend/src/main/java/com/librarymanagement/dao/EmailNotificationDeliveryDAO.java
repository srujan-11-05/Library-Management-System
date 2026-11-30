package com.librarymanagement.dao;

import com.librarymanagement.config.DBConnection;
import com.librarymanagement.email.NotificationDeliveryRepository;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

public final class EmailNotificationDeliveryDAO implements NotificationDeliveryRepository {
    private static final int MAX_BATCH_SIZE = 100;

    @Override
    public DeliverySummary deliverPendingBatch(int batchSize, DeliveryAttempt deliveryAttempt) throws SQLException {
        if (batchSize < 1 || batchSize > MAX_BATCH_SIZE) {
            throw new IllegalArgumentException("Notification batch size must be between 1 and "
                    + MAX_BATCH_SIZE + ".");
        }
        Objects.requireNonNull(deliveryAttempt);

        try (Connection connection = DBConnection.getConnection()) {
            connection.setAutoCommit(false);
            try {
                List<PendingNotification> notifications = lockPendingNotifications(connection, batchSize);
                int sent = 0;
                int failed = 0;
                for (PendingNotification notification : notifications) {
                    DeliveryOutcome outcome = Objects.requireNonNull(deliveryAttempt.send(notification));
                    if (outcome.delivered()) {
                        markSent(connection, notification.notificationId());
                        sent++;
                    } else {
                        markFailed(connection, notification.notificationId(), outcome.error());
                        failed++;
                    }
                }
                connection.commit();
                return new DeliverySummary(notifications.size(), sent, failed);
            } catch (SQLException | RuntimeException exception) {
                rollback(connection, exception);
                throw exception;
            }
        }
    }

    @Override
    public SingleDeliveryResult deliverPendingNotification(long notificationId, DeliveryAttempt deliveryAttempt)
            throws SQLException {
        if (notificationId < 1) {
            throw new IllegalArgumentException("Notification ID must be positive.");
        }
        Objects.requireNonNull(deliveryAttempt);

        try (Connection connection = DBConnection.getConnection()) {
            connection.setAutoCommit(false);
            try {
                PendingNotification notification = null;
                String status = null;
                boolean due = false;
                try (PreparedStatement statement = connection.prepareStatement("""
                        SELECT notification_id, recipient_email, subject, body, delivery_status,
                               scheduled_at <= CURRENT_TIMESTAMP AS delivery_due
                        FROM public.email_notifications
                        WHERE notification_id = ?
                        FOR UPDATE
                        """)) {
                    statement.setLong(1, notificationId);
                    try (ResultSet row = statement.executeQuery()) {
                        if (row.next()) {
                            status = row.getString("delivery_status");
                            due = row.getBoolean("delivery_due");
                            notification = new PendingNotification(
                                    row.getLong("notification_id"),
                                    row.getString("recipient_email"),
                                    row.getString("subject"),
                                    row.getString("body")
                            );
                        }
                    }
                }

                if (notification == null) {
                    connection.commit();
                    return new SingleDeliveryResult(SingleDeliveryStatus.NOT_FOUND, null);
                }
                if (!"pending".equals(status)) {
                    connection.commit();
                    return new SingleDeliveryResult(SingleDeliveryStatus.NOT_PENDING, null);
                }
                if (!due) {
                    connection.commit();
                    return new SingleDeliveryResult(SingleDeliveryStatus.NOT_DUE, null);
                }

                DeliveryOutcome outcome = Objects.requireNonNull(deliveryAttempt.send(notification));
                if (outcome.delivered()) {
                    markSent(connection, notificationId);
                    connection.commit();
                    return new SingleDeliveryResult(SingleDeliveryStatus.SENT, null);
                }
                markFailed(connection, notificationId, outcome.error());
                connection.commit();
                return new SingleDeliveryResult(SingleDeliveryStatus.FAILED, outcome.error());
            } catch (SQLException | RuntimeException exception) {
                rollback(connection, exception);
                throw exception;
            }
        }
    }

    private static List<PendingNotification> lockPendingNotifications(Connection connection, int batchSize)
            throws SQLException {
        List<PendingNotification> notifications = new ArrayList<>();
        try (PreparedStatement statement = connection.prepareStatement("""
                SELECT notification_id, recipient_email, subject, body
                FROM public.email_notifications
                WHERE delivery_status = 'pending' AND scheduled_at <= CURRENT_TIMESTAMP
                ORDER BY scheduled_at, notification_id
                LIMIT ?
                FOR UPDATE SKIP LOCKED
                """)) {
            statement.setInt(1, batchSize);
            try (ResultSet rows = statement.executeQuery()) {
                while (rows.next()) {
                    notifications.add(new PendingNotification(
                            rows.getLong("notification_id"),
                            rows.getString("recipient_email"),
                            rows.getString("subject"),
                            rows.getString("body")
                    ));
                }
            }
        }
        return notifications;
    }

    private static void markSent(Connection connection, long notificationId) throws SQLException {
        try (PreparedStatement statement = connection.prepareStatement("""
                UPDATE public.email_notifications
                SET delivery_status = 'sent', sent_at = CURRENT_TIMESTAMP,
                    attempt_count = attempt_count + 1, last_error = NULL
                WHERE notification_id = ? AND delivery_status = 'pending'
                """)) {
            statement.setLong(1, notificationId);
            requireOneUpdatedRow(statement.executeUpdate(), notificationId);
        }
    }

    private static void markFailed(Connection connection, long notificationId, String error) throws SQLException {
        try (PreparedStatement statement = connection.prepareStatement("""
                UPDATE public.email_notifications
                SET delivery_status = 'failed', sent_at = NULL,
                    attempt_count = attempt_count + 1, last_error = ?
                WHERE notification_id = ? AND delivery_status = 'pending'
                """)) {
            statement.setString(1, error);
            statement.setLong(2, notificationId);
            requireOneUpdatedRow(statement.executeUpdate(), notificationId);
        }
    }

    private static void requireOneUpdatedRow(int updatedRows, long notificationId) throws SQLException {
        if (updatedRows != 1) {
            throw new SQLException("Notification " + notificationId
                    + " was no longer pending while its delivery transaction held the row lock.");
        }
    }

    private static void rollback(Connection connection, Exception exception) {
        try {
            connection.rollback();
        } catch (SQLException rollbackException) {
            exception.addSuppressed(rollbackException);
        }
    }
}
