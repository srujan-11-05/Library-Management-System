package com.librarymanagement;

import com.librarymanagement.config.DBConnection;

import java.sql.Connection;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;

public final class DatabaseTest {
    private DatabaseTest() {
    }

    public static void main(String[] args) {
        try (Connection connection = DBConnection.getConnection();
             Statement statement = connection.createStatement();
             ResultSet resultSet = statement.executeQuery("SELECT current_database()")) {
            if (!resultSet.next()) {
                throw new SQLException("The database query returned no result.");
            }

            System.out.println("Database connected successfully!");
            System.out.println("Connected Database: " + resultSet.getString(1));
        } catch (SQLException exception) {
            System.err.println("Database connection failed: " + exception.getMessage());
            System.exit(1);
        }
    }
}
