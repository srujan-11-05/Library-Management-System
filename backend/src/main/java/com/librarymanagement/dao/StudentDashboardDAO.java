package com.librarymanagement.dao;

import com.librarymanagement.config.DBConnection;
import com.librarymanagement.http.AdminDashboardException;

import java.sql.Connection;
import java.sql.Date;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

public final class StudentDashboardDAO implements StudentDashboardRepository {
    @Override
    public Map<String, Object> summary(long studentId) throws SQLException {
        String sql = """
                SELECT
                    (SELECT COALESCE(SUM(available_copies), 0)
                     FROM public.books
                     WHERE book_status = 'active') AS available_books,
                    (SELECT COUNT(*)
                     FROM public.issue_records
                     WHERE student_id = ? AND issue_status = 'issued') AS issued_books,
                    (SELECT COUNT(*)
                     FROM public.issue_records
                     WHERE student_id = ? AND issue_status = 'issued' AND due_date < CURRENT_DATE) AS overdue_books,
                    (SELECT COALESCE(SUM(f.fine_amount - f.paid_amount), 0)
                     FROM public.fines f
                     JOIN public.issue_records i ON i.issue_record_id = f.issue_record_id
                     WHERE i.student_id = ?) AS outstanding_fines
                """;
        try (Connection connection = DBConnection.getConnection();
             PreparedStatement statement = connection.prepareStatement(sql)) {
            statement.setLong(1, studentId);
            statement.setLong(2, studentId);
            statement.setLong(3, studentId);
            try (ResultSet row = statement.executeQuery()) {
                if (!row.next()) {
                    throw new SQLException("Student dashboard summary could not be loaded.");
                }
                Map<String, Object> summary = new LinkedHashMap<>();
                summary.put("availableBooks", row.getLong("available_books"));
                summary.put("issuedBooks", row.getLong("issued_books"));
                summary.put("overdueBooks", row.getLong("overdue_books"));
                summary.put("outstandingFines", row.getBigDecimal("outstanding_fines"));
                return summary;
            }
        }
    }

    @Override
    public List<Map<String, Object>> books(String search, String category) throws SQLException {
        String sql = """
                SELECT book_id, isbn, title, author, publisher, category,
                       total_copies, available_copies
                FROM public.books
                WHERE book_status = 'active' AND available_copies > 0
                  AND (? = '' OR title ILIKE ? OR author ILIKE ?
                       OR COALESCE(isbn, '') ILIKE ? OR COALESCE(category, '') ILIKE ?)
                  AND (? = '' OR LOWER(category) = LOWER(?))
                ORDER BY title, author
                """;
        String pattern = "%" + search + "%";
        try (Connection connection = DBConnection.getConnection();
             PreparedStatement statement = connection.prepareStatement(sql)) {
            statement.setString(1, search);
            for (int parameter = 2; parameter <= 5; parameter++) {
                statement.setString(parameter, pattern);
            }
            statement.setString(6, category);
            statement.setString(7, category);
            return rows(statement);
        }
    }

    @Override
    public List<String> bookCategories() throws SQLException {
        try (Connection connection = DBConnection.getConnection();
             PreparedStatement statement = connection.prepareStatement("""
                     SELECT DISTINCT category
                     FROM public.books
                     WHERE book_status = 'active' AND available_copies > 0
                       AND category IS NOT NULL AND btrim(category) <> ''
                     ORDER BY category
                     """);
             ResultSet result = statement.executeQuery()) {
            List<String> categories = new ArrayList<>();
            while (result.next()) {
                categories.add(result.getString("category"));
            }
            return categories;
        }
    }

    @Override
    public List<Map<String, Object>> issues(long studentId) throws SQLException {
        String sql = """
                SELECT i.issue_record_id, b.title, b.author, i.issue_date, i.due_date, i.issue_status,
                       (i.issue_status = 'issued' AND i.due_date < CURRENT_DATE) AS overdue
                FROM public.issue_records i
                JOIN public.books b ON b.book_id = i.book_id
                WHERE i.student_id = ? AND i.issue_status = 'issued'
                ORDER BY i.due_date, i.issue_record_id DESC
                """;
        try (Connection connection = DBConnection.getConnection();
             PreparedStatement statement = connection.prepareStatement(sql)) {
            statement.setLong(1, studentId);
            return rows(statement);
        }
    }

    @Override
    public List<Map<String, Object>> fines(long studentId) throws SQLException {
        String sql = """
                SELECT f.fine_id, f.issue_record_id, b.title AS book_title, f.days_overdue,
                       f.daily_rate, f.fine_amount, f.paid_amount,
                       f.fine_amount - f.paid_amount AS remaining_balance,
                       f.payment_status, f.created_at, f.updated_at
                FROM public.fines f
                JOIN public.issue_records i ON i.issue_record_id = f.issue_record_id
                JOIN public.books b ON b.book_id = i.book_id
                WHERE i.student_id = ?
                ORDER BY f.created_at DESC, f.fine_id DESC
                """;
        try (Connection connection = DBConnection.getConnection();
             PreparedStatement statement = connection.prepareStatement(sql)) {
            statement.setLong(1, studentId);
            List<Map<String, Object>> studentFines = rows(statement);
            Map<Long, Map<String, Object>> finesById = new LinkedHashMap<>();
            Map<Long, List<Map<String, Object>>> paymentsByFine = new LinkedHashMap<>();
            for (Map<String, Object> fine : studentFines) {
                long fineId = ((Number) fine.get("fine_id")).longValue();
                fine.put("payments", List.of());
                finesById.put(fineId, fine);
                paymentsByFine.put(fineId, new ArrayList<>());
            }
            if (finesById.isEmpty()) {
                return studentFines;
            }
            try (PreparedStatement payments = connection.prepareStatement("""
                    SELECT p.payment_id, p.fine_id, p.amount_paid, p.payment_date, p.payment_method
                    FROM public.fine_payment_history p
                    JOIN public.fines f ON f.fine_id = p.fine_id
                    JOIN public.issue_records i ON i.issue_record_id = f.issue_record_id
                    WHERE i.student_id = ?
                    ORDER BY p.payment_date DESC, p.payment_id DESC
                    """)) {
                payments.setLong(1, studentId);
                try (ResultSet result = payments.executeQuery()) {
                    while (result.next()) {
                        Map<String, Object> fine = finesById.get(result.getLong("fine_id"));
                        if (fine != null) {
                            paymentsByFine.get(result.getLong("fine_id")).add(row(result));
                        }
                    }
                }
            }
            paymentsByFine.forEach((fineId, history) -> finesById.get(fineId).put("payments", history));
            return studentFines;
        }
    }

    @Override
    public List<Map<String, Object>> notifications(long studentId) throws SQLException {
        String sql = """
                SELECT notification_id, subject, body, notification_type,
                       delivery_status, scheduled_at, sent_at, created_at
                FROM public.email_notifications
                WHERE student_id = ?
                ORDER BY created_at DESC, notification_id DESC
                """;
        try (Connection connection = DBConnection.getConnection();
             PreparedStatement statement = connection.prepareStatement(sql)) {
            statement.setLong(1, studentId);
            return rows(statement);
        }
    }

    @Override
    public Map<String, Object> profile(long studentId) throws SQLException {
        try (Connection connection = DBConnection.getConnection();
             PreparedStatement statement = connection.prepareStatement("""
                     SELECT full_name, usn, email, phone_number
                     FROM public.students
                     WHERE student_id = ?
                     """)) {
            statement.setLong(1, studentId);
            try (ResultSet result = statement.executeQuery()) {
                if (!result.next()) {
                    throw new AdminDashboardException(404, "Student account not found.");
                }
                return row(result);
            }
        }
    }

    @Override
    public void updateProfile(long studentId, String fullName, String email, String phoneNumber)
            throws SQLException {
        try (Connection connection = DBConnection.getConnection()) {
            connection.setAutoCommit(false);
            try {
                try (PreparedStatement duplicateCheck = connection.prepareStatement("""
                        SELECT EXISTS (
                            SELECT 1 FROM public.students
                            WHERE LOWER(email) = LOWER(?) AND student_id <> ?
                        )
                        """)) {
                    duplicateCheck.setString(1, email);
                    duplicateCheck.setLong(2, studentId);
                    try (ResultSet result = duplicateCheck.executeQuery()) {
                        if (result.next() && result.getBoolean(1)) {
                            throw new AdminDashboardException(409, "Another student already uses that email address.");
                        }
                    }
                }
                try (PreparedStatement update = connection.prepareStatement("""
                        UPDATE public.students
                        SET full_name = ?, email = ?, phone_number = ?, updated_at = CURRENT_TIMESTAMP
                        WHERE student_id = ?
                        """)) {
                    update.setString(1, fullName);
                    update.setString(2, email);
                    update.setString(3, phoneNumber);
                    update.setLong(4, studentId);
                    if (update.executeUpdate() != 1) {
                        throw new AdminDashboardException(404, "Student account not found.");
                    }
                }
                connection.commit();
            } catch (SQLException | RuntimeException exception) {
                rollback(connection, exception);
                throw exception;
            }
        }
    }

    private static List<Map<String, Object>> rows(PreparedStatement statement) throws SQLException {
        try (ResultSet result = statement.executeQuery()) {
            List<Map<String, Object>> rows = new ArrayList<>();
            while (result.next()) {
                rows.add(row(result));
            }
            return rows;
        }
    }

    private static Map<String, Object> row(ResultSet result) throws SQLException {
        Map<String, Object> values = new LinkedHashMap<>();
        var metadata = result.getMetaData();
        for (int column = 1; column <= metadata.getColumnCount(); column++) {
            values.put(metadata.getColumnLabel(column), jsonValue(result.getObject(column)));
        }
        return values;
    }

    private static Object jsonValue(Object value) {
        if (value instanceof Date date) {
            return date.toLocalDate().toString();
        }
        if (value instanceof Timestamp timestamp) {
            return timestamp.toInstant().toString();
        }
        if (value instanceof OffsetDateTime dateTime) {
            return dateTime.toInstant().toString();
        }
        return value;
    }

    private static void rollback(Connection connection, Exception exception) {
        try {
            connection.rollback();
        } catch (SQLException rollbackException) {
            exception.addSuppressed(rollbackException);
        }
    }
}
