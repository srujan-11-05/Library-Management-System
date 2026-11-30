package com.librarymanagement.email;

import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.LocalDate;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class NotificationTemplatesTest {
    @Test
    void reminderTargetIsExactlySevenDaysAfterTheGenerationDate() {
        LocalDate today = LocalDate.of(2026, 11, 25);

        assertEquals(LocalDate.of(2026, 12, 2), NotificationTemplates.reminderDueDate(today));
        assertEquals(0, NotificationTemplates.overdueDays(today, today));
        assertEquals(1, NotificationTemplates.overdueDays(today, today.plusDays(1)));
    }

    @Test
    void registrationConfirmationContainsNoPasswordAndHasAStableKey() {
        NotificationTemplates.NotificationDraft first =
                NotificationTemplates.registrationConfirmation(9, "A Student");
        NotificationTemplates.NotificationDraft repeated =
                NotificationTemplates.registrationConfirmation(9, "A Student");

        assertEquals("general", first.type());
        assertEquals("registration_confirmation:9", first.deduplicationKey());
        assertEquals(first.deduplicationKey(), repeated.deduplicationKey());
        assertFalse(first.body().toLowerCase().contains("password"));
    }

    @Test
    void dueAndOverdueNoticesHaveStablePerIssueKeysAndUsefulDetails() {
        LocalDate dueDate = LocalDate.of(2026, 12, 2);
        NotificationTemplates.NotificationDraft reminder =
                NotificationTemplates.dueDateReminder(41, "A Student", "Book", dueDate);
        NotificationTemplates.NotificationDraft overdue =
                NotificationTemplates.overdue(41, "A Student", "Book", dueDate, 1);

        assertEquals("due_reminder:41", reminder.deduplicationKey());
        assertEquals("overdue:41", overdue.deduplicationKey());
        assertTrue(reminder.body().contains(dueDate.toString()));
        assertTrue(overdue.body().contains("1 day(s) overdue"));
    }

    @Test
    void fineNoticesAreQueuedOnCreationOrAmountIncreaseOnly() {
        assertTrue(NotificationTemplates.shouldNotifyFineIncrease(null, new BigDecimal("10.00")));
        assertTrue(NotificationTemplates.shouldNotifyFineIncrease(
                new BigDecimal("10.00"), new BigDecimal("15.00")));
        assertFalse(NotificationTemplates.shouldNotifyFineIncrease(
                new BigDecimal("15.00"), new BigDecimal("15.00")));
        assertFalse(NotificationTemplates.shouldNotifyFineIncrease(
                new BigDecimal("15.00"), new BigDecimal("10.00")));

        NotificationTemplates.NotificationDraft notice = NotificationTemplates.fineNotice(
                7, new BigDecimal("10.00"), new BigDecimal("15.00"), "A Student", "Book", 3
        );
        assertEquals("fine_notice", notice.type());
        assertTrue(notice.body().contains("INR 15.00"));
        assertTrue(notice.body().contains("3 overdue day(s)"));
        assertEquals("fine_notice:7:10.00-to-15.00", notice.deduplicationKey());
    }

    @Test
    void paymentConfirmationIncludesPaymentAndRemainingBalance() {
        NotificationTemplates.NotificationDraft partial = NotificationTemplates.finePaymentConfirmation(
                90, "A Student", "Book", new BigDecimal("5.00"), new BigDecimal("10.00")
        );
        NotificationTemplates.NotificationDraft full = NotificationTemplates.finePaymentConfirmation(
                91, "A Student", "Book", new BigDecimal("10.00"), new BigDecimal("0.00")
        );

        assertTrue(partial.body().contains("INR 5.00"));
        assertTrue(partial.body().contains("remaining fine balance is INR 10.00"));
        assertTrue(full.body().contains("remaining fine balance is INR 0.00"));
        assertTrue(full.body().contains("fully paid"));
        assertEquals("fine_payment_confirmation:90", partial.deduplicationKey());
    }
}
