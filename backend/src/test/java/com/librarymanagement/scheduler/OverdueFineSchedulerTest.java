package com.librarymanagement.scheduler;

import com.librarymanagement.dao.AdminDashboardDAO;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.sql.SQLException;
import java.time.LocalDate;
import java.util.List;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.logging.Handler;
import java.util.logging.Level;
import java.util.logging.LogRecord;
import java.util.logging.Logger;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class OverdueFineSchedulerTest {
    private final Logger logger = Logger.getLogger(OverdueFineScheduler.class.getName());
    private final CapturingHandler logHandler = new CapturingHandler();
    private boolean previousParentHandlers;
    private Level previousLevel;

    @BeforeEach
    void captureSchedulerLogs() {
        previousParentHandlers = logger.getUseParentHandlers();
        previousLevel = logger.getLevel();
        logger.setUseParentHandlers(false);
        logger.setLevel(Level.ALL);
        logger.addHandler(logHandler);
    }

    @AfterEach
    void restoreSchedulerLogger() {
        logger.removeHandler(logHandler);
        logger.setUseParentHandlers(previousParentHandlers);
        logger.setLevel(previousLevel);
    }

    @Test
    void startsImmediatelyAndLogsSuccessfulReadOnlyCheckAndScanCounts() throws InterruptedException {
        AtomicBoolean connectivityCheckRan = new AtomicBoolean();
        ScheduledExecutorService executor = Executors.newSingleThreadScheduledExecutor();
        try {
            OverdueFineScheduler scheduler = new OverdueFineScheduler(
                    () -> connectivityCheckRan.set(true),
                    asOfDate -> {
                        assertTrue(asOfDate.isEqual(LocalDate.now()));
                        return new AdminDashboardDAO.FineGenerationSummary(3, 2);
                    }
            );

            scheduler.start(executor);

            assertTrue(logHandler.awaitSuccessfulScan(2, TimeUnit.SECONDS));
        } finally {
            executor.shutdownNow();
        }

        List<String> messages = logHandler.messages();
        assertTrue(connectivityCheckRan.get());
        assertTrue(messages.stream().anyMatch(message -> message.contains("Initial scan runs immediately")));
        assertTrue(messages.stream().anyMatch(message -> message.contains("registered")));
        assertTrue(messages.stream().anyMatch(message -> message.contains("SELECT 1")));
        assertTrue(messages.stream().anyMatch(message -> message.contains("connection succeeded")));
        assertTrue(messages.stream().anyMatch(message -> message.contains("Overdue issue records found: 3")));
        assertTrue(messages.stream().anyMatch(message -> message.contains("Fine records created or updated: 2")));
        assertTrue(messages.stream().anyMatch(message -> message.contains("scan completed successfully")));
        assertTrue(messages.stream().anyMatch(message -> message.contains("scheduled in 1 hour")));
    }

    @Test
    void logsConnectivityFailureAndDoesNotReportScanSuccess() {
        OverdueFineScheduler scheduler = new OverdueFineScheduler(
                () -> {
                    throw new SQLException("simulated connection failure", "08001");
                },
                asOfDate -> {
                    throw new AssertionError("Fine generation must not run when connectivity verification fails.");
                }
        );

        scheduler.runScan();

        List<String> messages = logHandler.messages();
        assertTrue(messages.stream().anyMatch(message -> message.contains("scan starting")));
        assertTrue(messages.stream().anyMatch(message -> message.contains("connectivity check failed")));
        assertTrue(messages.stream().anyMatch(message -> message.contains("retried after 1 hour")));
        assertFalse(messages.stream().anyMatch(message -> message.contains("scan completed successfully")));
        assertTrue(logHandler.records().stream().anyMatch(record -> record.getThrown() instanceof SQLException));
    }

    private static final class CapturingHandler extends Handler {
        private final java.util.concurrent.CopyOnWriteArrayList<LogRecord> records =
                new java.util.concurrent.CopyOnWriteArrayList<>();
        private final java.util.concurrent.CountDownLatch successfulScanAndIntervalLogged =
                new java.util.concurrent.CountDownLatch(1);

        @Override
        public void publish(LogRecord record) {
            if (record != null) {
                records.add(record);
                if (record.getMessage().contains("Next overdue fine scan is scheduled in")) {
                    successfulScanAndIntervalLogged.countDown();
                }
            }
        }

        @Override
        public void flush() {
        }

        @Override
        public void close() {
        }

        List<String> messages() {
            return records.stream().map(LogRecord::getMessage).toList();
        }

        List<LogRecord> records() {
            return List.copyOf(records);
        }

        boolean awaitSuccessfulScan(long timeout, TimeUnit unit) throws InterruptedException {
            return successfulScanAndIntervalLogged.await(timeout, unit);
        }
    }
}
