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
    private static final Logger LOGGER = Logger.getLogger(NotificationDeliveryService.class.getName());
    private static final int DEFAULT_BATCH_SIZE = 25;

    private final NotificationDeliveryRepository repository;
    private final Supplier<EmailSender> emailSenderProvider;
    private final boolean deliveryEnabled;

    public NotificationDeliveryService() {
        this(
                new EmailNotificationDeliveryDAO(),
                () -> new GmailEmailService(GmailSmtpConfig.fromEnvironment()),
                EmailDeliverySettings.isEnabled()
        );
    }

    public NotificationDeliveryService(NotificationDeliveryRepository repository, EmailSender emailSender) {
        this(repository, () -> Objects.requireNonNull(emailSender), EmailDeliverySettings.isEnabled());
    }

    NotificationDeliveryService(
            NotificationDeliveryRepository repository,
            EmailSender emailSender,
            boolean deliveryEnabled
    ) {
        this(repository, () -> Objects.requireNonNull(emailSender), deliveryEnabled);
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

    public DeliverySummary deliverPendingBatch(int batchSize) throws SQLException {
        if (!deliveryEnabled) {
            LOGGER.info("EMAIL_DELIVERY_ENABLED is false; pending notifications remain queued.");
            return new DeliverySummary(0, 0, 0);
        }
        EmailSender emailSender = Objects.requireNonNull(emailSenderProvider.get());
        DeliverySummary summary = repository.deliverPendingBatch(
                batchSize,
                notification -> sendNotification(notification, emailSender)
        );
        LOGGER.info("Notification delivery batch finished: found=" + summary.found()
                + ", sent=" + summary.sent() + ", failed=" + summary.failed() + ".");
        return summary;
    }

    public SingleDeliveryResult deliverPendingNotification(long notificationId) throws SQLException {
        if (notificationId < 1) {
            throw new IllegalArgumentException("Notification ID must be positive.");
        }
        return repository.deliverPendingNotification(
                notificationId,
                notification -> sendNotification(notification, Objects.requireNonNull(emailSenderProvider.get()))
        );
    }

    private DeliveryOutcome sendNotification(PendingNotification notification, EmailSender emailSender) {
        String plainTextBody = notification.body();
        String htmlBody = "<!doctype html><html><body><p>"
                + escapeHtml(plainTextBody).replace("\r\n", "\n").replace("\r", "\n").replace("\n", "<br>")
                + "</p></body></html>";
        try {
            emailSender.send(
                    notification.recipientEmail(),
                    notification.subject(),
                    plainTextBody,
                    htmlBody
            );
            return DeliveryOutcome.success();
        } catch (MessagingException | RuntimeException exception) {
            String errorType = exception.getClass().getSimpleName();
            LOGGER.log(Level.WARNING, "Email delivery failed for notification {0}; error type: {1}.",
                    new Object[] {notification.notificationId(), errorType});
            return DeliveryOutcome.failure("Email delivery failed (" + errorType + ").");
        }
    }

    private static String escapeHtml(String text) {
        return text.replace("&", "&amp;")
                .replace("<", "&lt;")
                .replace(">", "&gt;")
                .replace("\"", "&quot;")
                .replace("'", "&#39;");
    }
}
