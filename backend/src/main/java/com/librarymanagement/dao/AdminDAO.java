package com.librarymanagement.dao;

import com.librarymanagement.config.DBConnection;
import com.librarymanagement.model.AccountCredentials;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.Optional;

public final class AdminDAO {
    public Optional<AccountCredentials> findByIdentifier(String identifier) throws SQLException {
        String sql = """
                SELECT admin_id, full_name, password_hash, is_active
                FROM public.admin
                WHERE LOWER(username) = LOWER(?) OR LOWER(email) = LOWER(?)
                """;

        try (Connection connection = DBConnection.getConnection();
             PreparedStatement statement = connection.prepareStatement(sql)) {
            statement.setString(1, identifier);
            statement.setString(2, identifier);

            try (ResultSet results = statement.executeQuery()) {
                if (!results.next()) {
                    return Optional.empty();
                }

                AccountCredentials account = new AccountCredentials(
                        results.getLong("admin_id"),
                        results.getString("full_name"),
                        results.getString("password_hash"),
                        results.getBoolean("is_active")
                );

                if (results.next()) {
                    throw new SQLException("The login identifier matches more than one admin account.");
                }

                return Optional.of(account);
            }
        }
    }

    public long createFirstAdmin(String fullName, String username, String email, String passwordHash)
            throws SQLException {
        String insertSql = """
                INSERT INTO public.admin (full_name, username, email, password_hash, is_active)
                VALUES (?, ?, ?, ?, TRUE)
                """;

        try (Connection connection = DBConnection.getConnection()) {
            connection.setAutoCommit(false);
            try {
                try (PreparedStatement lock = connection.prepareStatement(
                        "LOCK TABLE public.admin IN EXCLUSIVE MODE")) {
                    lock.execute();
                }

                try (PreparedStatement count = connection.prepareStatement(
                        "SELECT admin_id FROM public.admin LIMIT 1");
                     ResultSet existingAdmin = count.executeQuery()) {
                    if (existingAdmin.next()) {
                        throw new SQLException(
                                "Initial admin setup is only available while the admin table is empty."
                        );
                    }
                }

                try (PreparedStatement insert = connection.prepareStatement(
                        insertSql, Statement.RETURN_GENERATED_KEYS)) {
                    insert.setString(1, fullName);
                    insert.setString(2, username);
                    insert.setString(3, email);
                    insert.setString(4, passwordHash);
                    if (insert.executeUpdate() != 1) {
                        throw new SQLException("The initial admin account was not created.");
                    }

                    try (ResultSet generatedKeys = insert.getGeneratedKeys()) {
                        if (!generatedKeys.next()) {
                            throw new SQLException("PostgreSQL did not return the new admin account ID.");
                        }

                        long adminId = generatedKeys.getLong(1);
                        connection.commit();
                        return adminId;
                    }
                }
            } catch (SQLException exception) {
                try {
                    connection.rollback();
                } catch (SQLException rollbackException) {
                    exception.addSuppressed(rollbackException);
                }
                throw exception;
            }
        }
    }
}
