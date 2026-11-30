package com.librarymanagement.dao;

import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.LocalDate;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class FineGenerationCalculationTest {
    private static final BigDecimal DAILY_RATE = new BigDecimal("5.00");

    @Test
    void aBookReturnedOnItsDueDateHasNoFine() {
        AdminDashboardDAO.FineCalculation calculation = AdminDashboardDAO.calculateFine(
                LocalDate.of(2026, 11, 25),
                LocalDate.of(2026, 11, 25),
                DAILY_RATE
        );

        assertEquals(0, calculation.overdueDays());
        assertEquals(new BigDecimal("0.00"), calculation.fineAmount());
    }

    @Test
    void calculatesFineForHypotheticalOverdueDates() {
        AdminDashboardDAO.FineCalculation calculation = AdminDashboardDAO.calculateFine(
                LocalDate.of(2026, 11, 25),
                LocalDate.of(2026, 11, 28),
                DAILY_RATE
        );

        assertEquals(3, calculation.overdueDays());
        assertEquals(new BigDecimal("15.00"), calculation.fineAmount());
    }

    @Test
    void aHypotheticalDateBeforeTheDueDateHasNoFine() {
        AdminDashboardDAO.FineCalculation calculation = AdminDashboardDAO.calculateFine(
                LocalDate.of(2026, 11, 25),
                LocalDate.of(2026, 11, 24),
                DAILY_RATE
        );

        assertEquals(0, calculation.overdueDays());
        assertEquals(new BigDecimal("0.00"), calculation.fineAmount());
    }

    @Test
    void zeroDailyRateDoesNotCreateOrUpdateFineRecords() {
        AdminDashboardDAO.FineCalculation calculation = AdminDashboardDAO.calculateFine(
                LocalDate.of(2026, 11, 25),
                LocalDate.of(2026, 11, 28),
                BigDecimal.ZERO.setScale(2)
        );

        assertEquals(new BigDecimal("0.00"), calculation.fineAmount());
        assertFalse(AdminDashboardDAO.hasPositiveFineAmount(calculation));
    }

    @Test
    void positiveFineAmountRemainsEligibleForPersistence() {
        AdminDashboardDAO.FineCalculation calculation = AdminDashboardDAO.calculateFine(
                LocalDate.of(2026, 11, 25),
                LocalDate.of(2026, 11, 26),
                DAILY_RATE
        );

        assertTrue(AdminDashboardDAO.hasPositiveFineAmount(calculation));
    }
}
