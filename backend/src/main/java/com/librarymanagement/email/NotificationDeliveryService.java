package com.librarymanagement.email;

import com.librarymanagement.dao.EmailNotificationDeliveryDAO;
import com.librarymanagement.email.NotificationDeliveryRepository.DeliveryOutcome;
import com.librarymanagement.email.NotificationDeliveryRepository.DeliverySummary;
import com.librarymanagement.email.NotificationDeliveryRepository.PendingNotification;
import com.librarymanagement.email.NotificationDeliveryRepository.SingleDeliveryResult;

import jakarta.mail.MessagingException;

import java.sql.SQLException;
import java.util.Objects;
import java.util.function.Supplier;
import java.util.logging.Level;
import java.util.logging.Logger;

public final class NotificationDeliveryService {

    private static final Logger LOGGER =
            Logger.getLogger(NotificationDeliveryService.class.getName());

    private static final int DEFAULT_BATCH_SIZE = 25;

    private final NotificationDeliveryRepository repository;
    private final Supplier<EmailSender> emailSenderProvider;
    private final boolean deliveryEnabled;

    public NotificationDeliveryService() {
        this(
                new EmailNotificationDeliveryDAO(),
                () -> new ResendEmailService(),
                EmailDeliverySettings.isEnabled()
        );
    }

    public NotificationDeliveryService(
            NotificationDeliveryRepository repository,
            EmailSender emailSender
    ) {
        this(
                repository,
                () -> Objects.requireNonNull(emailSender),
                EmailDeliverySettings.isEnabled()
        );
    }

    NotificationDeliveryService(
            NotificationDeliveryRepository repository,
            EmailSender emailSender,
            boolean deliveryEnabled
    ) {
        this(
                repository,
                () -> Objects.requireNonNull(emailSender),
                deliveryEnabled
        );
    }

    private NotificationDeliveryService(
            NotificationDeliveryRepository repository,
            Supplier<EmailSender> emailSenderProvider,
            boolean deliveryEnabled
    ) {
        this.repository = Objects.requireNonNull(repository);
        this.emailSenderProvider = Objects.requireNonNull(emailSenderProvider);
        this.deliveryEnabled = deliveryEnabled;
    }

    public DeliverySummary deliverPendingBatch() throws SQLException {
        return deliverPendingBatch(DEFAULT_BATCH_SIZE);
    }

    public DeliverySummary deliverPendingBatch(int batchSize)
            throws SQLException {

        if (!deliveryEnabled) {
            LOGGER.info(
                    "EMAIL_DELIVERY_ENABLED is false. Notifications remain queued."
            );

            return new DeliverySummary(0, 0, 0);
        }

        EmailSender emailSender =
                Objects.requireNonNull(emailSenderProvider.get());

        DeliverySummary summary = repository.deliverPendingBatch(
                batchSize,
                notification -> sendNotification(notification, emailSender)
        );

        LOGGER.info(
                "Notification delivery completed: found="
                        + summary.found()
                        + ", sent=" + summary.sent()
                        + ", failed=" + summary.failed()
        );

        return summary;
    }

    public SingleDeliveryResult deliverPendingNotification(
            long notificationId
    ) throws SQLException {

        if (notificationId < 1) {
            throw new IllegalArgumentException(
                    "Notification ID must be positive."
            );
        }

        return repository.deliverPendingNotification(
                notificationId,
                notification -> sendNotification(
                        notification,
                        Objects.requireNonNull(emailSenderProvider.get())
                )
        );
    }

    private DeliveryOutcome sendNotification(
            PendingNotification notification,
            EmailSender emailSender
    ) {

        String plainTextBody = notification.body();

        String htmlBody =
                "<!doctype html><html><body><p>"
                        + escapeHtml(plainTextBody)
                        .replace("\r\n", "\n")
                        .replace("\r", "\n")
                        .replace("\n", "<br>")
                        + "</p></body></html>";

        try {

            emailSender.send(
                    notification.recipientEmail(),
                    notification.subject(),
                    plainTextBody,
                    htmlBody
            );

            LOGGER.info(
                    "Email successfully accepted for notification ID: "
                            + notification.notificationId()
            );

            return DeliveryOutcome.success();

        } catch (MessagingException exception) {

            LOGGER.log(
                    Level.SEVERE,
                    "Email delivery failed for notification ID: "
                            + notification.notificationId(),
                    exception
            );

            logRootCause(exception);

            return DeliveryOutcome.failure(
                    "Email delivery failed (MessagingException): "
                            + safeMessage(exception)
            );

        } catch (RuntimeException exception) {

            LOGGER.log(
                    Level.SEVERE,
                    "Unexpected notification delivery error. Notification ID: "
                            + notification.notificationId(),
                    exception
            );

            logRootCause(exception);

            return DeliveryOutcome.failure(
                    "Unexpected email delivery error: "
                            + safeMessage(exception)
            );
        }
    }

    private static void logRootCause(Throwable exception) {

        Throwable cause = exception;

        while (cause.getCause() != null
                && cause.getCause() != cause) {

            cause = cause.getCause();
        }

        LOGGER.log(
                Level.SEVERE,
                "Root cause: "
                        + cause.getClass().getName()
                        + " - "
                        + cause.getMessage()
        );
    }

    private static String safeMessage(Throwable exception) {

        String message = exception.getMessage();

        if (message == null || message.isBlank()) {
            return exception.getClass().getSimpleName();
        }

        return message;
    }

    private static String escapeHtml(String text) {

        return text.replace("&", "&amp;")
                .replace("<", "&lt;")
                .replace(">", "&gt;")
                .replace("\"", "&quot;")
                .replace("'", "&#39;");
    }
}