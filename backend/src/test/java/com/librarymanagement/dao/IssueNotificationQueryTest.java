package com.librarymanagement.dao;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class IssueNotificationQueryTest {
    @Test
    void dueDateReminderQueryHasASeparatedEqualityPredicate() {
        String query = AdminDashboardDAO.issueNotificationQuery(true);

        assertTrue(query.contains("AND i.due_date = ?"));
        assertFalse(query.contains("ANDi"));
        assertTrue(query.contains("FOR UPDATE OF i SKIP LOCKED"));
    }

    @Test
    void overdueNotificationQueryHasASeparatedLessThanPredicate() {
        String query = AdminDashboardDAO.issueNotificationQuery(false);

        assertTrue(query.contains("AND i.due_date < ?"));
        assertFalse(query.contains("ANDi"));
        assertTrue(query.contains("FOR UPDATE OF i SKIP LOCKED"));
    }
}
