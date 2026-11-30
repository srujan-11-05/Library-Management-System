package com.librarymanagement.dao;

import com.librarymanagement.config.DBConnection;
import com.librarymanagement.email.NotificationTemplates;
import com.librarymanagement.email.NotificationTemplates.NotificationDraft;
import com.librarymanagement.http.AdminDashboardException;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.sql.Connection;
import java.sql.Date;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

public final class AdminDashboardDAO implements FineRateSettingsRepository {
    public Map<String, Object> overview() throws SQLException {
        String sql = """
                SELECT
                    (SELECT COALESCE(SUM(total_copies), 0)
                     FROM public.books WHERE book_status = 'active') AS total_books,
                    (SELECT COALESCE(SUM(available_copies), 0)
                     FROM public.books WHERE book_status = 'active') AS available_books,
                    (SELECT COUNT(*) FROM public.issue_records
                     WHERE issue_status = 'issued') AS issued_books,
                    (SELECT COUNT(*) FROM public.students) AS registered_students,
                    (SELECT COUNT(*) FROM public.issue_records
                     WHERE issue_status = 'issued' AND due_date < CURRENT_DATE) AS overdue_books
                """;
        Map<String, Object> result = new LinkedHashMap<>();
        try (Connection connection = DBConnection.getConnection();
             PreparedStatement statement = connection.prepareStatement(sql);
             ResultSet rows = statement.executeQuery()) {
            if (rows.next()) {
                result.put("totalBooks", rows.getLong("total_books"));
                result.put("availableBooks", rows.getLong("available_books"));
                result.put("issuedBooks", rows.getLong("issued_books"));
                result.put("registeredStudents", rows.getLong("registered_students"));
                result.put("overdueBooks", rows.getLong("overdue_books"));
            }
        }
        return result;
    }

    public List<Map<String, Object>> books(String search, boolean includeArchived) throws SQLException {
        String sql = """
                SELECT book_id, isbn, title, author, publisher, category, publication_year,
                       total_copies, available_copies, book_status, created_at, updated_at
                FROM public.books
                WHERE (? OR book_status = 'active')
                  AND (? = '' OR title ILIKE ? OR author ILIKE ? OR COALESCE(isbn, '') ILIKE ?
                       OR COALESCE(category, '') ILIKE ?)
                ORDER BY title, author
                LIMIT 500
                """;
        String pattern = "%" + search + "%";
        try (Connection connection = DBConnection.getConnection();
             PreparedStatement statement = connection.prepareStatement(sql)) {
            statement.setBoolean(1, includeArchived);
            statement.setString(2, search);
            for (int parameter = 3; parameter <= 6; parameter++) {
                statement.setString(parameter, pattern);
            }
            return rows(statement);
        }
    }

    public long addBook(
            String isbn,
            String title,
            String author,
            String publisher,
            String category,
            Integer publicationYear,
            int totalCopies
    ) throws SQLException {
        String sql = """
                INSERT INTO public.books
                    (isbn, title, author, publisher, category, publication_year,
                     total_copies, available_copies, book_status)
                VALUES (?, ?, ?, ?, ?, ?, ?, ?, 'active')
                """;
        try (Connection connection = DBConnection.getConnection();
             PreparedStatement statement = connection.prepareStatement(sql, Statement.RETURN_GENERATED_KEYS)) {
            statement.setString(1, blankToNull(isbn));
            statement.setString(2, title);
            statement.setString(3, author);
            statement.setString(4, blankToNull(publisher));
            statement.setString(5, blankToNull(category));
            if (publicationYear == null) {
                statement.setNull(6, java.sql.Types.SMALLINT);
            } else {
                statement.setInt(6, publicationYear);
            }
            statement.setInt(7, totalCopies);
            statement.setInt(8, totalCopies);
            statement.executeUpdate();
            return generatedId(statement, "The new book ID was not returned.");
        }
    }

    public void updateBook(
            long bookId,
            String isbn,
            String title,
            String author,
            String publisher,
            String category,
            Integer publicationYear,
            int totalCopies
    ) throws SQLException {
        String lockSql = """
                SELECT total_copies - available_copies AS checked_out
                FROM public.books WHERE book_id = ? FOR UPDATE
                """;
        try (Connection connection = DBConnection.getConnection()) {
            connection.setAutoCommit(false);
            try {
                int checkedOut;
                try (PreparedStatement lock = connection.prepareStatement(lockSql)) {
                    lock.setLong(1, bookId);
                    try (ResultSet row = lock.executeQuery()) {
                        if (!row.next()) {
                            throw new AdminDashboardException(404, "Book not found.");
                        }
                        checkedOut = row.getInt("checked_out");
                    }
                }
                if (totalCopies < checkedOut) {
                    throw new AdminDashboardException(
                            409, "Total copies cannot be lower than the number currently issued."
                    );
                }
                String sql = """
                        UPDATE public.books
                        SET isbn = ?, title = ?, author = ?, publisher = ?, category = ?,
                            publication_year = ?, total_copies = ?, available_copies = ?,
                            updated_at = CURRENT_TIMESTAMP
                        WHERE book_id = ?
                        """;
                try (PreparedStatement update = connection.prepareStatement(sql)) {
                    bindBook(update, isbn, title, author, publisher, category, publicationYear);
                    update.setInt(7, totalCopies);
                    update.setInt(8, totalCopies - checkedOut);
                    update.setLong(9, bookId);
                    if (update.executeUpdate() != 1) {
                        throw new AdminDashboardException(404, "Book not found.");
                    }
                }
                connection.commit();
            } catch (SQLException | RuntimeException exception) {
                rollback(connection, exception);
                throw exception;
            }
        }
    }

    public void setBookArchived(long bookId, boolean archived) throws SQLException {
        String sql = """
                UPDATE public.books
                SET book_status = ?, updated_at = CURRENT_TIMESTAMP
                WHERE book_id = ?
                """;
        try (Connection connection = DBConnection.getConnection();
             PreparedStatement statement = connection.prepareStatement(sql)) {
            statement.setString(1, archived ? "archived" : "active");
            statement.setLong(2, bookId);
            if (statement.executeUpdate() != 1) {
                throw new AdminDashboardException(404, "Book not found.");
            }
        }
    }

    public void permanentlyDeleteArchivedBook(long bookId) throws SQLException {
        String sql = """
                DELETE FROM public.books b
                WHERE b.book_id = ? AND b.book_status = 'archived'
                  AND NOT EXISTS (
                      SELECT 1 FROM public.issue_records i WHERE i.book_id = b.book_id
                  )
                """;
        try (Connection connection = DBConnection.getConnection();
             PreparedStatement statement = connection.prepareStatement(sql)) {
            statement.setLong(1, bookId);
            if (statement.executeUpdate() != 1) {
                throw new AdminDashboardException(
                        409, "Only archived books with no issue or return history can be permanently deleted."
                );
            }
        }
    }

    public List<Map<String, Object>> students(String search) throws SQLException {
        String sql = """
                SELECT student_id, full_name, usn, email, phone_number, account_status,
                       created_at, updated_at
                FROM public.students
                WHERE (? = '' OR full_name ILIKE ? OR usn ILIKE ? OR email ILIKE ?)
                ORDER BY full_name
                LIMIT 500
                """;
        String pattern = "%" + search + "%";
        try (Connection connection = DBConnection.getConnection();
             PreparedStatement statement = connection.prepareStatement(sql)) {
            statement.setString(1, search);
            statement.setString(2, pattern);
            statement.setString(3, pattern);
            statement.setString(4, pattern);
            return rows(statement);
        }
    }

    public long createStudent(String fullName, String usn, String email, String phoneNumber, String passwordHash)
            throws SQLException {
        try (Connection connection = DBConnection.getConnection()) {
            connection.setAutoCommit(false);
            try {
                try (PreparedStatement duplicateCheck = connection.prepareStatement("""
                        SELECT EXISTS (
                            SELECT 1 FROM public.students
                            WHERE LOWER(usn) = LOWER(?) OR LOWER(email) = LOWER(?)
                        )
                        """)) {
                    duplicateCheck.setString(1, usn);
                    duplicateCheck.setString(2, email);
                    try (ResultSet result = duplicateCheck.executeQuery()) {
                        if (result.next() && result.getBoolean(1)) {
                            throw new AdminDashboardException(409, "A student already uses that USN or email.");
                        }
                    }
                }

                try (PreparedStatement insert = connection.prepareStatement("""
                        INSERT INTO public.students
                            (full_name, usn, email, phone_number, password_hash, account_status)
                        VALUES (?, ?, ?, ?, ?, 'active')
                        """, Statement.RETURN_GENERATED_KEYS)) {
                    insert.setString(1, fullName);
                    insert.setString(2, usn);
                    insert.setString(3, email);
                    insert.setString(4, phoneNumber);
                    insert.setString(5, passwordHash);
                    insert.executeUpdate();
                    long studentId = generatedId(insert, "The new student ID was not returned.");
                    NotificationDraft confirmation =
                            NotificationTemplates.registrationConfirmation(studentId, fullName);
                    if (!insertNotification(connection, studentId, null, email, confirmation)) {
                        throw new SQLException("The student registration confirmation could not be queued.");
                    }
                    connection.commit();
                    return studentId;
                }
            } catch (SQLException | RuntimeException exception) {
                rollback(connection, exception);
                throw exception;
            }
        }
    }

    public void updateStudent(
            long studentId,
            String fullName,
            String usn,
            String email,
            String phoneNumber,
            String accountStatus
    ) throws SQLException {
        String sql = """
                UPDATE public.students
                SET full_name = ?, usn = ?, email = ?, phone_number = ?,
                    account_status = ?, updated_at = CURRENT_TIMESTAMP
                WHERE student_id = ?
                """;
        try (Connection connection = DBConnection.getConnection();
             PreparedStatement statement = connection.prepareStatement(sql)) {
            statement.setString(1, fullName);
            statement.setString(2, usn);
            statement.setString(3, email);
            statement.setString(4, phoneNumber);
            statement.setString(5, accountStatus);
            statement.setLong(6, studentId);
            if (statement.executeUpdate() != 1) {
                throw new AdminDashboardException(404, "Student not found.");
            }
        }
    }

    public void resetStudentPassword(long studentId, String passwordHash) throws SQLException {
        String sql = """
                UPDATE public.students
                SET password_hash = ?
                WHERE student_id = ?
                """;
        try (Connection connection = DBConnection.getConnection();
             PreparedStatement statement = connection.prepareStatement(sql)) {
            statement.setString(1, passwordHash);
            statement.setLong(2, studentId);
            if (statement.executeUpdate() != 1) {
                throw new AdminDashboardException(404, "Student not found.");
            }
        }
    }

    public List<Map<String, Object>> issues(String search) throws SQLException {
        String sql = """
                SELECT i.issue_record_id, i.student_id, s.full_name AS student_name, s.usn,
                       i.book_id, b.title AS book_title, i.issue_date, i.due_date,
                       i.return_date, i.issue_status,
                       CASE WHEN i.issue_status = 'issued' AND i.due_date < CURRENT_DATE
                            THEN CURRENT_DATE - i.due_date ELSE 0 END AS days_overdue
                FROM public.issue_records i
                JOIN public.students s ON s.student_id = i.student_id
                JOIN public.books b ON b.book_id = i.book_id
                WHERE (? = '' OR s.full_name ILIKE ? OR s.usn ILIKE ? OR b.title ILIKE ?)
                ORDER BY (i.issue_status = 'issued') DESC, i.due_date, i.issue_record_id DESC
                LIMIT 500
                """;
        String pattern = "%" + search + "%";
        try (Connection connection = DBConnection.getConnection();
             PreparedStatement statement = connection.prepareStatement(sql)) {
            statement.setString(1, search);
            statement.setString(2, pattern);
            statement.setString(3, pattern);
            statement.setString(4, pattern);
            return rows(statement);
        }
    }

    public long issueBook(long studentId, long bookId, long adminId, LocalDate dueDate) throws SQLException {
        try (Connection connection = DBConnection.getConnection()) {
            connection.setAutoCommit(false);
            try {
                try (PreparedStatement student = connection.prepareStatement(
                        "SELECT account_status FROM public.students WHERE student_id = ? FOR UPDATE")) {
                    student.setLong(1, studentId);
                    try (ResultSet row = student.executeQuery()) {
                        if (!row.next()) {
                            throw new AdminDashboardException(404, "Student not found.");
                        }
                        if (!"active".equals(row.getString("account_status"))) {
                            throw new AdminDashboardException(409, "Only active student accounts can borrow books.");
                        }
                    }
                }
                try (PreparedStatement book = connection.prepareStatement("""
                        SELECT available_copies, book_status FROM public.books
                        WHERE book_id = ? FOR UPDATE
                        """)) {
                    book.setLong(1, bookId);
                    try (ResultSet row = book.executeQuery()) {
                        if (!row.next()) {
                            throw new AdminDashboardException(404, "Book not found.");
                        }
                        if (!"active".equals(row.getString("book_status"))) {
                            throw new AdminDashboardException(409, "Archived books cannot be issued.");
                        }
                        if (row.getInt("available_copies") < 1) {
                            throw new AdminDashboardException(409, "No copies of this book are currently available.");
                        }
                    }
                }
                try (PreparedStatement updateBook = connection.prepareStatement("""
                        UPDATE public.books SET available_copies = available_copies - 1,
                            updated_at = CURRENT_TIMESTAMP
                        WHERE book_id = ? AND available_copies > 0 AND book_status = 'active'
                        """)) {
                    updateBook.setLong(1, bookId);
                    if (updateBook.executeUpdate() != 1) {
                        throw new AdminDashboardException(409, "The selected book is no longer available.");
                    }
                }
                String insertSql = """
                        INSERT INTO public.issue_records
                            (student_id, book_id, issued_by_admin_id, issue_date, due_date)
                        VALUES (?, ?, ?, CURRENT_DATE, ?)
                        """;
                try (PreparedStatement insert = connection.prepareStatement(
                        insertSql, Statement.RETURN_GENERATED_KEYS)) {
                    insert.setLong(1, studentId);
                    insert.setLong(2, bookId);
                    insert.setLong(3, adminId);
                    insert.setDate(4, Date.valueOf(dueDate));
                    insert.executeUpdate();
                    long issueId = generatedId(insert, "The issue record ID was not returned.");
                    connection.commit();
                    return issueId;
                }
            } catch (SQLException | RuntimeException exception) {
                rollback(connection, exception);
                throw exception;
            }
        }
    }

    public Map<String, Object> returnBook(long issueId) throws SQLException {
        try (Connection connection = DBConnection.getConnection()) {
            connection.setAutoCommit(false);
            try {
                long bookId;
                LocalDate dueDate;
                try (PreparedStatement lock = connection.prepareStatement("""
                        SELECT book_id, due_date, issue_status FROM public.issue_records
                        WHERE issue_record_id = ? FOR UPDATE
                        """)) {
                    lock.setLong(1, issueId);
                    try (ResultSet row = lock.executeQuery()) {
                        if (!row.next()) {
                            throw new AdminDashboardException(404, "Issue record not found.");
                        }
                        if (!"issued".equals(row.getString("issue_status"))) {
                            throw new AdminDashboardException(409, "This book has already been returned.");
                        }
                        bookId = row.getLong("book_id");
                        dueDate = row.getDate("due_date").toLocalDate();
                    }
                }
                LocalDate returnDate = LocalDate.now();
                BigDecimal dailyRate = BigDecimal.ZERO;
                long overdueDays = Math.max(0, ChronoUnit.DAYS.between(dueDate, returnDate));
                if (overdueDays > 0) {
                    dailyRate = configuredFineRate(connection);
                }
                FineCalculation calculation = calculateFine(dueDate, returnDate, dailyRate);

                try (PreparedStatement updateIssue = connection.prepareStatement("""
                        UPDATE public.issue_records
                        SET issue_status = 'returned', return_date = ?,
                            updated_at = CURRENT_TIMESTAMP
                        WHERE issue_record_id = ? AND issue_status = 'issued'
                        """)) {
                    updateIssue.setDate(1, Date.valueOf(returnDate));
                    updateIssue.setLong(2, issueId);
                    if (updateIssue.executeUpdate() != 1) {
                        throw new AdminDashboardException(409, "The issue record has already been returned.");
                    }
                }
                try (PreparedStatement updateBook = connection.prepareStatement("""
                        UPDATE public.books
                        SET available_copies = available_copies + 1, updated_at = CURRENT_TIMESTAMP
                        WHERE book_id = ? AND available_copies < total_copies
                        """)) {
                    updateBook.setLong(1, bookId);
                    if (updateBook.executeUpdate() != 1) {
                        throw new SQLException("Book inventory could not be reconciled during return.");
                    }
                }

                BigDecimal fineAmount = BigDecimal.ZERO.setScale(2);
                if (hasPositiveFineAmount(calculation)) {
                    fineAmount = upsertFine(connection, issueId, calculation).fineAmount();
                }
                connection.commit();
                return Map.of(
                        "issueId", issueId,
                        "overdueDays", calculation.overdueDays(),
                        "fineAmount", fineAmount
                );
            } catch (SQLException | RuntimeException exception) {
                rollback(connection, exception);
                throw exception;
            }
        }
    }

    public FineGenerationSummary generateOverdueFines(LocalDate asOfDate) throws SQLException {
        if (asOfDate == null) {
            throw new IllegalArgumentException("The fine calculation date is required.");
        }

        try (Connection connection = DBConnection.getConnection()) {
            connection.setAutoCommit(false);
            try {
                List<OverdueIssue> overdueIssues = new ArrayList<>();
                try (PreparedStatement statement = connection.prepareStatement("""
                        SELECT issue_record_id, due_date
                        FROM public.issue_records
                        WHERE issue_status = 'issued' AND due_date < ?
                        ORDER BY issue_record_id
                        FOR UPDATE SKIP LOCKED
                        """)) {
                    statement.setDate(1, Date.valueOf(asOfDate));
                    try (ResultSet rows = statement.executeQuery()) {
                        while (rows.next()) {
                            overdueIssues.add(new OverdueIssue(
                                    rows.getLong("issue_record_id"),
                                    rows.getDate("due_date").toLocalDate()
                            ));
                        }
                    }
                }

                if (overdueIssues.isEmpty()) {
                    connection.commit();
                    return new FineGenerationSummary(0, 0);
                }

                BigDecimal dailyRate = configuredFineRate(connection);
                int fineRecordsCreatedOrUpdated = 0;
                for (OverdueIssue issue : overdueIssues) {
                    FineCalculation calculation = calculateFine(issue.dueDate(), asOfDate, dailyRate);
                    if (hasPositiveFineAmount(calculation)
                            && upsertFine(connection, issue.issueId(), calculation).changed()) {
                        fineRecordsCreatedOrUpdated++;
                    }
                }
                connection.commit();
                return new FineGenerationSummary(overdueIssues.size(), fineRecordsCreatedOrUpdated);
            } catch (SQLException | RuntimeException exception) {
                rollback(connection, exception);
                throw exception;
            }
        }
    }

    public int generateDueDateReminders(LocalDate asOfDate) throws SQLException {
        return generateIssueNotifications(asOfDate, true);
    }

    public int generateOverdueNotifications(LocalDate asOfDate) throws SQLException {
        return generateIssueNotifications(asOfDate, false);
    }

    private int generateIssueNotifications(LocalDate asOfDate, boolean dueDateReminder) throws SQLException {
        if (asOfDate == null) {
            throw new IllegalArgumentException("The notification generation date is required.");
        }

        LocalDate targetDate = dueDateReminder ? NotificationTemplates.reminderDueDate(asOfDate) : asOfDate;
        String sql = issueNotificationQuery(dueDateReminder);
        try (Connection connection = DBConnection.getConnection()) {
            connection.setAutoCommit(false);
            try {
                List<IssueNotification> issues = new ArrayList<>();
                try (PreparedStatement statement = connection.prepareStatement(sql)) {
                    statement.setDate(1, Date.valueOf(targetDate));
                    try (ResultSet rows = statement.executeQuery()) {
                        while (rows.next()) {
                            issues.add(new IssueNotification(
                                    rows.getLong("issue_record_id"),
                                    rows.getLong("student_id"),
                                    rows.getString("full_name"),
                                    rows.getString("email"),
                                    rows.getString("title"),
                                    rows.getDate("due_date").toLocalDate()
                            ));
                        }
                    }
                }

                int queued = 0;
                for (IssueNotification issue : issues) {
                    NotificationDraft draft = dueDateReminder
                            ? NotificationTemplates.dueDateReminder(
                                    issue.issueId(), issue.fullName(), issue.bookTitle(), issue.dueDate())
                            : NotificationTemplates.overdue(
                                    issue.issueId(),
                                    issue.fullName(),
                                    issue.bookTitle(),
                                    issue.dueDate(),
                                    NotificationTemplates.overdueDays(issue.dueDate(), asOfDate)
                            );
                    if (insertNotification(
                            connection, issue.studentId(), issue.issueId(), issue.email(), draft)) {
                        queued++;
                    }
                }
                connection.commit();
                return queued;
            } catch (SQLException | RuntimeException exception) {
                rollback(connection, exception);
                throw exception;
            }
        }
    }

    static String issueNotificationQuery(boolean dueDateReminder) {
        String dueDateOperator = dueDateReminder ? "=" : "<";
        return """
                SELECT i.issue_record_id, i.student_id, s.full_name, s.email, b.title, i.due_date
                FROM public.issue_records i
                JOIN public.students s ON s.student_id = i.student_id
                JOIN public.books b ON b.book_id = i.book_id
                WHERE i.issue_status = 'issued'
                  AND i.due_date %s ?
                ORDER BY i.issue_record_id
                FOR UPDATE OF i SKIP LOCKED
                """.formatted(dueDateOperator);
    }

    static FineCalculation calculateFine(LocalDate dueDate, LocalDate calculationDate, BigDecimal dailyRate) {
        if (dueDate == null || calculationDate == null || dailyRate == null || dailyRate.signum() < 0) {
            throw new IllegalArgumentException("Fine calculation requires valid dates and a non-negative daily rate.");
        }
        long overdueDays = Math.max(0, ChronoUnit.DAYS.between(dueDate, calculationDate));
        BigDecimal fineAmount = dailyRate.multiply(BigDecimal.valueOf(overdueDays))
                .setScale(2, RoundingMode.HALF_UP);
        return new FineCalculation(overdueDays, dailyRate, fineAmount);
    }

    static boolean hasPositiveFineAmount(FineCalculation calculation) {
        return calculation.fineAmount().signum() > 0;
    }

    private FineUpsertResult upsertFine(Connection connection, long issueId, FineCalculation calculation)
            throws SQLException {
        BigDecimal previousAmount = findCurrentFineAmount(connection, issueId);
        String sql = """
                INSERT INTO public.fines AS current_fine
                    (issue_record_id, days_overdue, daily_rate, fine_amount, paid_amount, payment_status)
                VALUES (?, ?, ?, ?, 0, 'unpaid')
                ON CONFLICT (issue_record_id) DO UPDATE
                SET days_overdue = EXCLUDED.days_overdue,
                    daily_rate = EXCLUDED.daily_rate,
                    fine_amount = GREATEST(current_fine.paid_amount, EXCLUDED.fine_amount),
                    payment_status = CASE
                        WHEN current_fine.paid_amount = 0 THEN 'unpaid'
                        WHEN current_fine.paid_amount >= EXCLUDED.fine_amount THEN 'paid'
                        ELSE 'partially_paid'
                    END,
                    paid_at = CASE
                        WHEN current_fine.paid_amount >= EXCLUDED.fine_amount
                            THEN COALESCE(current_fine.paid_at, CURRENT_TIMESTAMP)
                        ELSE NULL
                    END,
                    updated_at = CURRENT_TIMESTAMP
                WHERE current_fine.days_overdue IS DISTINCT FROM EXCLUDED.days_overdue
                   OR current_fine.daily_rate IS DISTINCT FROM EXCLUDED.daily_rate
                   OR current_fine.fine_amount IS DISTINCT FROM
                        GREATEST(current_fine.paid_amount, EXCLUDED.fine_amount)
                   OR current_fine.payment_status IS DISTINCT FROM (
                        CASE
                            WHEN current_fine.paid_amount = 0 THEN 'unpaid'
                            WHEN current_fine.paid_amount >= EXCLUDED.fine_amount THEN 'paid'
                            ELSE 'partially_paid'
                        END
                   )
                   OR current_fine.paid_at IS DISTINCT FROM (
                        CASE
                            WHEN current_fine.paid_amount >= EXCLUDED.fine_amount
                                THEN COALESCE(current_fine.paid_at, CURRENT_TIMESTAMP)
                            ELSE NULL
                        END
                   )
                RETURNING fine_id, fine_amount
                """;
        try (PreparedStatement statement = connection.prepareStatement(sql)) {
            statement.setLong(1, issueId);
            statement.setLong(2, calculation.overdueDays());
            statement.setBigDecimal(3, calculation.dailyRate());
            statement.setBigDecimal(4, calculation.fineAmount());
            try (ResultSet result = statement.executeQuery()) {
                if (result.next()) {
                    long fineId = result.getLong("fine_id");
                    BigDecimal fineAmount = result.getBigDecimal("fine_amount");
                    if (NotificationTemplates.shouldNotifyFineIncrease(previousAmount, fineAmount)) {
                        queueFineNotification(
                                connection, issueId, fineId, previousAmount, fineAmount, calculation.overdueDays());
                    }
                    return new FineUpsertResult(fineAmount, true);
                }
            }
        }
        try (PreparedStatement statement = connection.prepareStatement("""
                SELECT fine_amount FROM public.fines WHERE issue_record_id = ?
                """)) {
            statement.setLong(1, issueId);
            try (ResultSet result = statement.executeQuery()) {
                if (!result.next()) {
                    throw new SQLException("The overdue fine could not be inserted or updated.");
                }
                return new FineUpsertResult(result.getBigDecimal("fine_amount"), false);
            }
        }
    }

    private static BigDecimal findCurrentFineAmount(Connection connection, long issueId) throws SQLException {
        try (PreparedStatement statement = connection.prepareStatement("""
                SELECT fine_amount FROM public.fines WHERE issue_record_id = ? FOR UPDATE
                """)) {
            statement.setLong(1, issueId);
            try (ResultSet result = statement.executeQuery()) {
                return result.next() ? result.getBigDecimal("fine_amount") : null;
            }
        }
    }

    private static void queueFineNotification(
            Connection connection,
            long issueId,
            long fineId,
            BigDecimal previousAmount,
            BigDecimal fineAmount,
            long overdueDays
    ) throws SQLException {
        IssueNotificationRecipient recipient = issueNotificationRecipient(connection, issueId);
        NotificationDraft draft = NotificationTemplates.fineNotice(
                fineId,
                previousAmount,
                fineAmount,
                recipient.fullName(),
                recipient.bookTitle(),
                overdueDays
        );
        insertNotification(connection, recipient.studentId(), issueId, recipient.email(), draft);
    }

    private static IssueNotificationRecipient issueNotificationRecipient(Connection connection, long issueId)
            throws SQLException {
        try (PreparedStatement statement = connection.prepareStatement("""
                SELECT s.student_id, s.full_name, s.email, b.title
                FROM public.issue_records i
                JOIN public.students s ON s.student_id = i.student_id
                JOIN public.books b ON b.book_id = i.book_id
                WHERE i.issue_record_id = ?
                """)) {
            statement.setLong(1, issueId);
            try (ResultSet row = statement.executeQuery()) {
                if (!row.next()) {
                    throw new SQLException("Student and book details for the notification were not found.");
                }
                return new IssueNotificationRecipient(
                        row.getLong("student_id"),
                        row.getString("full_name"),
                        row.getString("email"),
                        row.getString("title")
                );
            }
        }
    }

    private static boolean insertNotification(
            Connection connection,
            long studentId,
            Long issueId,
            String recipientEmail,
            NotificationDraft draft
    ) throws SQLException {
        try (PreparedStatement statement = connection.prepareStatement("""
                INSERT INTO public.email_notifications
                    (student_id, issue_record_id, notification_type, recipient_email,
                     subject, body, delivery_status, scheduled_at, deduplication_key)
                VALUES (?, ?, ?, ?, ?, ?, 'pending', CURRENT_TIMESTAMP, ?)
                ON CONFLICT (deduplication_key) DO NOTHING
                """)) {
            statement.setLong(1, studentId);
            if (issueId == null) {
                statement.setNull(2, java.sql.Types.BIGINT);
            } else {
                statement.setLong(2, issueId);
            }
            statement.setString(3, draft.type());
            statement.setString(4, recipientEmail);
            statement.setString(5, draft.subject());
            statement.setString(6, draft.body());
            statement.setString(7, draft.deduplicationKey());
            return statement.executeUpdate() == 1;
        }
    }

    record FineCalculation(long overdueDays, BigDecimal dailyRate, BigDecimal fineAmount) {
    }

    public record FineGenerationSummary(int overdueIssueCount, int fineRecordsCreatedOrUpdated) {
    }

    private record FineUpsertResult(BigDecimal fineAmount, boolean changed) {
    }

    private record OverdueIssue(long issueId, LocalDate dueDate) {
    }

    private record IssueNotification(
            long issueId,
            long studentId,
            String fullName,
            String email,
            String bookTitle,
            LocalDate dueDate
    ) {
    }

    private record IssueNotificationRecipient(long studentId, String fullName, String email, String bookTitle) {
    }

    public List<Map<String, Object>> fines() throws SQLException {
        String sql = """
                SELECT f.fine_id, f.issue_record_id, s.full_name AS student_name, s.usn,
                       b.title AS book_title, f.days_overdue, f.daily_rate, f.fine_amount,
                       f.paid_amount, f.fine_amount - f.paid_amount AS balance,
                       f.payment_status, f.paid_at, f.created_at, f.updated_at
                FROM public.fines f
                JOIN public.issue_records i ON i.issue_record_id = f.issue_record_id
                JOIN public.students s ON s.student_id = i.student_id
                JOIN public.books b ON b.book_id = i.book_id
                ORDER BY f.created_at DESC
                LIMIT 500
                """;
        try (Connection connection = DBConnection.getConnection();
             PreparedStatement statement = connection.prepareStatement(sql)) {
            List<Map<String, Object>> result = rows(statement);
            Map<Long, List<Map<String, Object>>> payments = new LinkedHashMap<>();
            try (PreparedStatement paymentQuery = connection.prepareStatement("""
                    SELECT payment_id, fine_id, amount_paid, payment_date, payment_method
                    FROM public.fine_payment_history
                    ORDER BY payment_date DESC, payment_id DESC
                    """);
                 ResultSet paymentRows = paymentQuery.executeQuery()) {
                while (paymentRows.next()) {
                    long fineId = paymentRows.getLong("fine_id");
                    payments.computeIfAbsent(fineId, ignored -> new ArrayList<>())
                            .add(row(paymentRows));
                }
            }
            for (Map<String, Object> fine : result) {
                long fineId = ((Number) fine.get("fine_id")).longValue();
                fine.put("payments", payments.getOrDefault(fineId, List.of()));
            }
            return result;
        }
    }

    public Map<String, Object> recordPayment(long fineId, BigDecimal amount, String paymentMethod)
            throws SQLException {
        try (Connection connection = DBConnection.getConnection()) {
            connection.setAutoCommit(false);
            try {
                BigDecimal fineAmount;
                BigDecimal alreadyPaid;
                long issueId;
                long studentId;
                String fullName;
                String recipientEmail;
                String bookTitle;
                try (PreparedStatement lock = connection.prepareStatement("""
                        SELECT f.fine_amount, f.paid_amount, i.issue_record_id, i.student_id,
                               s.full_name, s.email, b.title AS book_title
                        FROM public.fines f
                        JOIN public.issue_records i ON i.issue_record_id = f.issue_record_id
                        JOIN public.students s ON s.student_id = i.student_id
                        JOIN public.books b ON b.book_id = i.book_id
                        WHERE f.fine_id = ?
                        FOR UPDATE OF f
                        """)) {
                    lock.setLong(1, fineId);
                    try (ResultSet row = lock.executeQuery()) {
                        if (!row.next()) {
                            throw new AdminDashboardException(404, "Fine not found.");
                        }
                        fineAmount = row.getBigDecimal("fine_amount");
                        alreadyPaid = row.getBigDecimal("paid_amount");
                        issueId = row.getLong("issue_record_id");
                        studentId = row.getLong("student_id");
                        fullName = row.getString("full_name");
                        recipientEmail = row.getString("email");
                        bookTitle = row.getString("book_title");
                    }
                }
                PaymentTotals totals = calculatePayment(fineAmount, alreadyPaid, amount);

                long paymentId;
                try (PreparedStatement insert = connection.prepareStatement("""
                        INSERT INTO public.fine_payment_history (fine_id, amount_paid, payment_method)
                        VALUES (?, ?, ?)
                        """, Statement.RETURN_GENERATED_KEYS)) {
                    insert.setLong(1, fineId);
                    insert.setBigDecimal(2, amount);
                    insert.setString(3, paymentMethod);
                    insert.executeUpdate();
                    paymentId = generatedId(insert, "The fine payment ID was not returned.");
                }
                try (PreparedStatement update = connection.prepareStatement("""
                        UPDATE public.fines
                        SET paid_amount = ?, payment_status = ?, paid_at = ?,
                            updated_at = CURRENT_TIMESTAMP
                        WHERE fine_id = ?
                        """)) {
                    update.setBigDecimal(1, totals.paidAmount());
                    update.setString(2, totals.status());
                    if ("paid".equals(totals.status())) {
                        update.setTimestamp(3, java.sql.Timestamp.from(java.time.Instant.now()));
                    } else {
                        update.setNull(3, java.sql.Types.TIMESTAMP_WITH_TIMEZONE);
                    }
                    update.setLong(4, fineId);
                    if (update.executeUpdate() != 1) {
                        throw new SQLException("The fine payment total could not be updated.");
                    }
                }
                NotificationDraft paymentConfirmation = NotificationTemplates.finePaymentConfirmation(
                        paymentId,
                        fullName,
                        bookTitle,
                        amount,
                        totals.balance()
                );
                if (!insertNotification(
                        connection, studentId, issueId, recipientEmail, paymentConfirmation)) {
                    throw new SQLException("The fine payment confirmation could not be queued.");
                }
                connection.commit();
                return Map.of("fineId", fineId, "paidAmount", totals.paidAmount(), "balance", totals.balance(),
                        "paymentStatus", totals.status());
            } catch (SQLException | RuntimeException exception) {
                rollback(connection, exception);
                throw exception;
            }
        }
    }

    static PaymentTotals calculatePayment(BigDecimal fineAmount, BigDecimal alreadyPaid, BigDecimal amount) {
        BigDecimal balance = fineAmount.subtract(alreadyPaid);
        if (amount.signum() <= 0) {
            throw new AdminDashboardException(400, "Payment amount must be greater than zero.");
        }
        if (balance.signum() <= 0) {
            throw new AdminDashboardException(409, "This fine is already fully paid.");
        }
        if (amount.compareTo(balance) > 0) {
            throw new AdminDashboardException(
                    409, "Payment exceeds the outstanding balance of " + balance.toPlainString() + "."
            );
        }
        BigDecimal paidAmount = alreadyPaid.add(amount).setScale(2, RoundingMode.UNNECESSARY);
        String status = paidAmount.compareTo(fineAmount) == 0 ? "paid" : "partially_paid";
        return new PaymentTotals(paidAmount, fineAmount.subtract(paidAmount), status);
    }

    record PaymentTotals(BigDecimal paidAmount, BigDecimal balance, String status) {
    }

    public List<Map<String, Object>> notifications(String status) throws SQLException {
        String sql = """
                SELECT notification_id, student_id, issue_record_id, notification_type,
                       recipient_email, subject, body, delivery_status, scheduled_at,
                       sent_at, attempt_count, last_error, deduplication_key, created_at
                FROM public.email_notifications
                WHERE (? = '' OR delivery_status = ?)
                ORDER BY scheduled_at DESC, notification_id DESC
                LIMIT 500
                """;
        try (Connection connection = DBConnection.getConnection();
             PreparedStatement statement = connection.prepareStatement(sql)) {
            statement.setString(1, status);
            statement.setString(2, status);
            return rows(statement);
        }
    }

    public long createNotification(
            long studentId,
            Long issueId,
            String type,
            String subject,
            String body
    ) throws SQLException {
        String sql = """
                INSERT INTO public.email_notifications
                    (student_id, issue_record_id, notification_type, recipient_email, subject, body,
                     delivery_status, scheduled_at, deduplication_key)
                SELECT s.student_id, ?, ?, s.email, ?, ?, 'pending', CURRENT_TIMESTAMP, ?
                FROM public.students s
                WHERE s.student_id = ?
                  AND (? IS NULL OR EXISTS (
                      SELECT 1 FROM public.issue_records i
                      WHERE i.issue_record_id = ? AND i.student_id = s.student_id
                  ))
                ON CONFLICT (deduplication_key) DO NOTHING
                """;
        String dedupeKey = issueId == null || "general".equals(type)
                ? null
                : type + ":" + issueId;
        try (Connection connection = DBConnection.getConnection();
             PreparedStatement statement = connection.prepareStatement(sql, Statement.RETURN_GENERATED_KEYS)) {
            if (issueId == null) {
                statement.setNull(1, java.sql.Types.BIGINT);
            } else {
                statement.setLong(1, issueId);
            }
            statement.setString(2, type);
            statement.setString(3, subject);
            statement.setString(4, body);
            statement.setString(5, dedupeKey);
            statement.setLong(6, studentId);
            if (issueId == null) {
                statement.setNull(7, java.sql.Types.BIGINT);
                statement.setNull(8, java.sql.Types.BIGINT);
            } else {
                statement.setLong(7, issueId);
                statement.setLong(8, issueId);
            }
            if (statement.executeUpdate() != 1) {
                if (dedupeKey != null) {
                    try (PreparedStatement duplicate = connection.prepareStatement("""
                            SELECT 1 FROM public.email_notifications WHERE deduplication_key = ?
                            """)) {
                        duplicate.setString(1, dedupeKey);
                        try (ResultSet existing = duplicate.executeQuery()) {
                            if (existing.next()) {
                                throw new AdminDashboardException(
                                        409, "This notification already exists for that issue."
                                );
                            }
                        }
                    }
                }
                throw new AdminDashboardException(404, "Student or matching issue record not found.");
            }
            return generatedId(statement, "The notification ID was not returned.");
        }
    }

    public void requeueNotification(long notificationId) throws SQLException {
        try (Connection connection = DBConnection.getConnection();
             PreparedStatement statement = connection.prepareStatement("""
                     UPDATE public.email_notifications
                     SET delivery_status = 'pending', scheduled_at = CURRENT_TIMESTAMP,
                         last_error = NULL
                     WHERE notification_id = ? AND delivery_status = 'failed'
                     """)) {
            statement.setLong(1, notificationId);
            if (statement.executeUpdate() != 1) {
                throw new AdminDashboardException(409, "Only failed notifications can be queued again.");
            }
        }
    }

    public Map<String, Object> profile(long adminId) throws SQLException {
        try (Connection connection = DBConnection.getConnection();
             PreparedStatement statement = connection.prepareStatement("""
                     SELECT admin_id, full_name, username, email, is_active, created_at, updated_at
                     FROM public.admin WHERE admin_id = ?
                     """)) {
            statement.setLong(1, adminId);
            try (ResultSet result = statement.executeQuery()) {
                if (!result.next()) {
                    throw new AdminDashboardException(404, "Admin profile not found.");
                }
                return row(result);
            }
        }
    }

    public void updateProfile(long adminId, String fullName, String username, String email) throws SQLException {
        try (Connection connection = DBConnection.getConnection();
             PreparedStatement statement = connection.prepareStatement("""
                     UPDATE public.admin
                     SET full_name = ?, username = ?, email = ?, updated_at = CURRENT_TIMESTAMP
                     WHERE admin_id = ?
                     """)) {
            statement.setString(1, fullName);
            statement.setString(2, username);
            statement.setString(3, email);
            statement.setLong(4, adminId);
            if (statement.executeUpdate() != 1) {
                throw new AdminDashboardException(404, "Admin profile not found.");
            }
        }
    }

    @Override
    public BigDecimal fineRate() throws SQLException {
        try (Connection connection = DBConnection.getConnection()) {
            return fineRateOrNull(connection);
        }
    }

    @Override
    public void setFineRate(long adminId, BigDecimal rate) throws SQLException {
        try (Connection connection = DBConnection.getConnection();
             PreparedStatement statement = connection.prepareStatement("""
                     INSERT INTO public.system_settings (setting_key, setting_value, description, updated_by_admin_id)
                     VALUES ('fine_daily_rate', ?, 'Daily rate used for automatic overdue fines and returns.', ?)
                     ON CONFLICT (setting_key) DO UPDATE
                     SET setting_value = EXCLUDED.setting_value,
                         updated_by_admin_id = EXCLUDED.updated_by_admin_id,
                         updated_at = CURRENT_TIMESTAMP
                     """)) {
            statement.setString(1, rate.toPlainString());
            statement.setLong(2, adminId);
            statement.executeUpdate();
        }
    }

    private BigDecimal configuredFineRate(Connection connection) throws SQLException {
        BigDecimal rate = fineRateOrNull(connection);
        if (rate == null || rate.signum() < 0) {
            throw new AdminDashboardException(
                    409, "Set a non-negative daily fine rate in Library Settings before returning an overdue book."
            );
        }
        return rate;
    }

    private BigDecimal fineRateOrNull(Connection connection) throws SQLException {
        try (PreparedStatement statement = connection.prepareStatement("""
                SELECT setting_value FROM public.system_settings WHERE setting_key = 'fine_daily_rate'
                """);
             ResultSet result = statement.executeQuery()) {
            if (!result.next()) {
                return null;
            }
            try {
                return new BigDecimal(result.getString(1));
            } catch (NumberFormatException exception) {
                throw new SQLException("The configured fine_daily_rate setting is not a valid number.", exception);
            }
        }
    }

    private static void bindBook(
            PreparedStatement statement,
            String isbn,
            String title,
            String author,
            String publisher,
            String category,
            Integer publicationYear
    ) throws SQLException {
        statement.setString(1, blankToNull(isbn));
        statement.setString(2, title);
        statement.setString(3, author);
        statement.setString(4, blankToNull(publisher));
        statement.setString(5, blankToNull(category));
        if (publicationYear == null) {
            statement.setNull(6, java.sql.Types.SMALLINT);
        } else {
            statement.setInt(6, publicationYear);
        }
    }

    private static List<Map<String, Object>> rows(PreparedStatement statement) throws SQLException {
        try (ResultSet result = statement.executeQuery()) {
            List<Map<String, Object>> values = new ArrayList<>();
            while (result.next()) {
                values.add(row(result));
            }
            return values;
        }
    }

    private static Map<String, Object> row(ResultSet result) throws SQLException {
        Map<String, Object> values = new LinkedHashMap<>();
        var metadata = result.getMetaData();
        for (int column = 1; column <= metadata.getColumnCount(); column++) {
            values.put(metadata.getColumnLabel(column), result.getObject(column));
        }
        return values;
    }

    private static long generatedId(PreparedStatement statement, String message) throws SQLException {
        try (ResultSet keys = statement.getGeneratedKeys()) {
            if (!keys.next()) {
                throw new SQLException(message);
            }
            return keys.getLong(1);
        }
    }

    private static String blankToNull(String value) {
        return value == null || value.isBlank() ? null : value.strip();
    }

    private static void rollback(Connection connection, Exception exception) {
        try {
            connection.rollback();
        } catch (SQLException rollbackException) {
            exception.addSuppressed(rollbackException);
        }
    }
}
