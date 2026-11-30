package com.librarymanagement.scheduler;

import com.librarymanagement.dao.AdminDashboardDAO;
import com.librarymanagement.config.DBConnection;

import java.sql.SQLException;
import java.time.LocalDate;
import java.util.Objects;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.logging.Level;
import java.util.logging.Logger;

public final class OverdueFineScheduler {
    private static final Logger LOGGER = Logger.getLogger(OverdueFineScheduler.class.getName());
    private static final long REFRESH_HOURS = 1;

    private final DatabaseConnectivityCheck connectivityCheck;
    private final FineGenerationOperation fineGeneration;

    public OverdueFineScheduler(AdminDashboardDAO dashboard) {
        this(DBConnection::verifyConnection, Objects.requireNonNull(dashboard)::generateOverdueFines);
    }

    OverdueFineScheduler(
            DatabaseConnectivityCheck connectivityCheck,
            FineGenerationOperation fineGeneration
    ) {
        this.connectivityCheck = Objects.requireNonNull(connectivityCheck);
        this.fineGeneration = Objects.requireNonNull(fineGeneration);
    }

    public void start(ScheduledExecutorService executor) {
        Objects.requireNonNull(executor);
        LOGGER.info("Starting overdue fine scheduler. Initial scan runs immediately; subsequent scans use a "
                + REFRESH_HOURS + "-hour fixed delay.");
        try {
            executor.scheduleWithFixedDelay(this::runScan, 0, REFRESH_HOURS, TimeUnit.HOURS);
            LOGGER.info("Overdue fine scheduler registered. Next scheduled execution interval: "
                    + REFRESH_HOURS + " hour.");
        } catch (RuntimeException exception) {
            LOGGER.log(Level.SEVERE, "Could not register the overdue fine scheduler.", exception);
            throw exception;
        }
    }

    void runScan() {
        LOGGER.info("Overdue fine scan starting.");
        boolean connectivityVerified = false;
        boolean completedSuccessfully = false;
        try {
            connectivityCheck.verify();
            connectivityVerified = true;
            LOGGER.info("PostgreSQL connection succeeded using read-only SELECT 1.");
            AdminDashboardDAO.FineGenerationSummary summary = fineGeneration.generate(LocalDate.now());
            LOGGER.info("Overdue issue records found: " + summary.overdueIssueCount() + ".");
            LOGGER.info("Fine records created or updated: " + summary.fineRecordsCreatedOrUpdated() + ".");
            completedSuccessfully = true;
            LOGGER.info("Overdue fine scan completed successfully.");
        } catch (SQLException | RuntimeException exception) {
            String failureMessage = connectivityVerified
                    ? "Overdue fine scan failed after PostgreSQL connectivity succeeded; it did not complete successfully."
                    : "PostgreSQL connectivity check failed during read-only SELECT 1; overdue fine scan aborted.";
            LOGGER.log(Level.SEVERE, failureMessage, exception);
        } finally {
            if (completedSuccessfully) {
                LOGGER.info("Next overdue fine scan is scheduled in " + REFRESH_HOURS
                        + " hour after this scan completes.");
            } else {
                LOGGER.severe("The next overdue fine scan will be retried after " + REFRESH_HOURS
                        + " hour; this scan was unsuccessful.");
            }
        }
    }

    @FunctionalInterface
    interface DatabaseConnectivityCheck {
        void verify() throws SQLException;
    }

    @FunctionalInterface
    interface FineGenerationOperation {
        AdminDashboardDAO.FineGenerationSummary generate(LocalDate asOfDate) throws SQLException;
    }
}
