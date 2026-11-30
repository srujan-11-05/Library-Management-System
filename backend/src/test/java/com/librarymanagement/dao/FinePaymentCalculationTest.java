package com.librarymanagement.dao;

import com.librarymanagement.http.AdminDashboardException;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

class FinePaymentCalculationTest {
    @Test
    void partialPaymentUpdatesBalanceWithoutMarkingFinePaid() {
        AdminDashboardDAO.PaymentTotals totals = AdminDashboardDAO.calculatePayment(
                new BigDecimal("25.00"),
                new BigDecimal("5.00"),
                new BigDecimal("7.50")
        );

        assertEquals(new BigDecimal("12.50"), totals.paidAmount());
        assertEquals(new BigDecimal("12.50"), totals.balance());
        assertEquals("partially_paid", totals.status());
    }

    @Test
    void finalPaymentMarksFinePaid() {
        AdminDashboardDAO.PaymentTotals totals = AdminDashboardDAO.calculatePayment(
                new BigDecimal("25.00"),
                new BigDecimal("5.00"),
                new BigDecimal("20.00")
        );

        assertEquals(new BigDecimal("25.00"), totals.paidAmount());
        assertEquals(new BigDecimal("0.00"), totals.balance());
        assertEquals("paid", totals.status());
    }

    @Test
    void rejectsPaymentsAboveTheOutstandingBalance() {
        AdminDashboardException exception = assertThrows(
                AdminDashboardException.class,
                () -> AdminDashboardDAO.calculatePayment(
                        new BigDecimal("25.00"),
                        new BigDecimal("20.00"),
                        new BigDecimal("5.01")
                )
        );

        assertEquals(409, exception.statusCode());
        assertEquals("Payment exceeds the outstanding balance of 5.00.", exception.getMessage());
    }
}
