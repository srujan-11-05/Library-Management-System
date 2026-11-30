package com.librarymanagement.dao;

import com.librarymanagement.config.DBConnection;
import com.librarymanagement.model.AccountCredentials;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.Optional;

public final class StudentDAO {
    public Optional<AccountCredentials> findByIdentifier(String identifier) throws SQLException {
        String sql = """
                SELECT student_id, full_name, password_hash, account_status
                FROM public.students
                WHERE LOWER(usn) = LOWER(?) OR LOWER(email) = LOWER(?)
                """;

        try (Connection connection = DBConnection.getConnection();
             PreparedStatement statement = connection.prepareStatement(sql)) {
            statement.setString(1, identifier);
            statement.setString(2, identifier);

            try (ResultSet results = statement.executeQuery()) {
                if (!results.next()) {
                    return Optional.empty();
                }

                String accountStatus = results.getString("account_status");
                AccountCredentials account = new AccountCredentials(
                        results.getLong("student_id"),
                        results.getString("full_name"),
                        results.getString("password_hash"),
                        "active".equalsIgnoreCase(accountStatus)
                );

                if (results.next()) {
                    throw new SQLException("The login identifier matches more than one student account.");
                }

                return Optional.of(account);
            }
        }
    }
}
