package com.librarymanagement.email;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.Objects;

public final class NotificationTemplates {
    private NotificationTemplates() {
    }

    public static NotificationDraft registrationConfirmation(long studentId, String fullName) {
        return new NotificationDraft(
                "general",
                "Welcome to the Library Management System",
                "Hello " + fullName + ", your library account has been created successfully. "
                        + "You can now sign in to manage your library activity.",
                "registration_confirmation:" + studentId
        );
    }

    public static NotificationDraft dueDateReminder(
            long issueId,
            String fullName,
            String bookTitle,
            LocalDate dueDate
    ) {
        return new NotificationDraft(
                "due_reminder",
                "Library book due-date reminder",
                "Hello " + fullName + ", \"" + bookTitle + "\" is due on " + dueDate
                        + ". Please return it by the due date.",
                "due_reminder:" + issueId
        );
    }

    public static NotificationDraft overdue(
            long issueId,
            String fullName,
            String bookTitle,
            LocalDate dueDate,
            long overdueDays
    ) {
        return new NotificationDraft(
                "overdue",
                "Library book overdue notice",
                "Hello " + fullName + ", \"" + bookTitle + "\" was due on " + dueDate
                        + " and is now " + overdueDays + " day(s) overdue. Please return it as soon as possible.",
                "overdue:" + issueId
        );
    }

    public static NotificationDraft fineNotice(
            long fineId,
            BigDecimal previousAmount,
            BigDecimal fineAmount,
            String fullName,
            String bookTitle,
            long overdueDays
    ) {
        String changeKey = previousAmount == null ? "created"
                : previousAmount.toPlainString() + "-to-" + fineAmount.toPlainString();
        return new NotificationDraft(
                "fine_notice",
                "Library fine update",
                "Hello " + fullName + ", a fine of INR " + fineAmount.toPlainString() + " applies to \""
                        + bookTitle + "\" for " + overdueDays + " overdue day(s).",
                "fine_notice:" + fineId + ":" + changeKey
        );
    }

    public static NotificationDraft finePaymentConfirmation(
            long paymentId,
            String fullName,
            String bookTitle,
            BigDecimal paymentAmount,
            BigDecimal remainingBalance
    ) {
        String paymentResult = "The remaining fine balance is INR " + remainingBalance.toPlainString() + ".";
        if (remainingBalance.signum() == 0) {
            paymentResult += " The fine is now fully paid.";
        }
        return new NotificationDraft(
                "general",
                "Library fine payment confirmation",
                "Hello " + fullName + ", your payment of INR " + paymentAmount.toPlainString()
                        + " for \"" + bookTitle + "\" has been recorded. " + paymentResult,
                "fine_payment_confirmation:" + paymentId
        );
    }

    public static boolean shouldNotifyFineIncrease(BigDecimal previousAmount, BigDecimal currentAmount) {
        Objects.requireNonNull(currentAmount);
        return previousAmount == null || currentAmount.compareTo(previousAmount) > 0;
    }

    public static LocalDate reminderDueDate(LocalDate today) {
        return Objects.requireNonNull(today).plusDays(7);
    }

    public static long overdueDays(LocalDate dueDate, LocalDate today) {
        if (dueDate == null || today == null) {
            throw new IllegalArgumentException("Due date and current date are required.");
        }
        return Math.max(0, ChronoUnit.DAYS.between(dueDate, today));
    }

    public record NotificationDraft(String type, String subject, String body, String deduplicationKey) {
    }
}
