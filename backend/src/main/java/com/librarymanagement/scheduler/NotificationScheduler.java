package com.librarymanagement.scheduler;

import com.librarymanagement.dao.AdminDashboardDAO;
import com.librarymanagement.email.EmailDeliverySettings;
import com.librarymanagement.email.NotificationDeliveryRepository.DeliverySummary;
import com.librarymanagement.email.NotificationDeliveryService;

import java.sql.SQLException;
import java.time.LocalDate;
import java.util.Objects;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.logging.Level;
import java.util.logging.Logger;

public final class NotificationScheduler {
    private static final Logger LOGGER = Logger.getLogger(NotificationScheduler.class.getName());
    private static final long REFRESH_HOURS = 1;

    private final NotificationGenerationTask generationTask;
    private final NotificationDeliveryTask deliveryTask;
    private final boolean deliveryEnabled;

    public NotificationScheduler(AdminDashboardDAO dashboard) {
        this(
                asOfDate -> new GenerationSummary(
                        dashboard.generateDueDateReminders(asOfDate),
                        dashboard.generateOverdueNotifications(asOfDate)
                ),
                () -> new NotificationDeliveryService().deliverPendingBatch(),
                EmailDeliverySettings.isEnabled()
        );
    }

    NotificationScheduler(
            NotificationGenerationTask generationTask,
            NotificationDeliveryTask deliveryTask,
            boolean deliveryEnabled
    ) {
        this.generationTask = Objects.requireNonNull(generationTask);
        this.deliveryTask = Objects.requireNonNull(deliveryTask);
        this.deliveryEnabled = deliveryEnabled;
    }

    public void start(ScheduledExecutorService executor) {
        Objects.requireNonNull(executor);
        LOGGER.info("Starting notification scheduler. Initial generation scan runs immediately; "
                + "subsequent scans run every " + REFRESH_HOURS + " hour.");
        try {
            executor.scheduleWithFixedDelay(this::runScheduledScan, 0, REFRESH_HOURS, TimeUnit.HOURS);
        } catch (RuntimeException exception) {
            LOGGER.log(Level.SEVERE, "Could not register the notification scheduler.", exception);
            throw exception;
        }
    }

    void runOnce(LocalDate asOfDate) {
        LOGGER.info("Notification generation scan starting.");
        try {
            GenerationSummary generated = generationTask.generate(asOfDate);
            LOGGER.info("Queued due-date reminders: " + generated.dueDateReminders() + ".");
            LOGGER.info("Queued overdue notifications: " + generated.overdueNotifications() + ".");
            if (deliveryEnabled) {
                DeliverySummary delivered = deliveryTask.deliver();
                LOGGER.info("Notification delivery results: sent=" + delivered.sent()
                        + ", failed=" + delivered.failed() + ".");
            } else {
                LOGGER.info("EMAIL_DELIVERY_ENABLED is false; generated notifications remain pending.");
            }
            LOGGER.info("Notification generation scan completed.");
        } catch (SQLException | RuntimeException exception) {
            LOGGER.log(Level.SEVERE, "Notification generation or delivery scan failed.", exception);
        }
    }

    private void runScheduledScan() {
        runOnce(LocalDate.now());
    }

    @FunctionalInterface
    interface NotificationGenerationTask {
        GenerationSummary generate(LocalDate asOfDate) throws SQLException;
    }

    @FunctionalInterface
    interface NotificationDeliveryTask {
        DeliverySummary deliver() throws SQLException;
    }

    record GenerationSummary(int dueDateReminders, int overdueNotifications) {
    }
}
