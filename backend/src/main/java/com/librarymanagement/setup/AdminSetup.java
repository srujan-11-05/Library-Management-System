package com.librarymanagement.setup;

import com.librarymanagement.auth.PasswordUtil;
import com.librarymanagement.dao.AdminDAO;

import java.io.Console;
import java.sql.SQLException;
import java.util.Arrays;
import java.util.regex.Pattern;

public final class AdminSetup {
    private static final Pattern USERNAME_PATTERN = Pattern.compile("[A-Za-z0-9._-]{3,80}");
    private static final Pattern EMAIL_PATTERN =
            Pattern.compile("[A-Za-z0-9._%+-]+@[A-Za-z0-9.-]+\\.[A-Za-z]{2,}");

    private AdminSetup() {
    }

    public static void main(String[] args) {
        Console console = System.console();
        if (console == null) {
            System.err.println("Secure console input is unavailable. Run this command in an interactive terminal.");
            System.exit(1);
            return;
        }

        char[] password = null;
        char[] confirmation = null;
        int exitCode = 0;
        try {
            String fullName = readRequired(console, "Admin name: ", 150);
            String username = readRequired(console, "Username: ", 80);
            String email = readRequired(console, "Email: ", 254);

            if (!USERNAME_PATTERN.matcher(username).matches()) {
                throw new IllegalArgumentException(
                        "Username must be 3-80 characters using letters, numbers, dots, underscores or hyphens."
                );
            }
            if (!EMAIL_PATTERN.matcher(email).matches()) {
                throw new IllegalArgumentException("Enter a valid email address.");
            }

            password = console.readPassword("Password (minimum 12 characters): ");
            confirmation = console.readPassword("Confirm password: ");
            if (password == null || confirmation == null) {
                throw new IllegalArgumentException("Password input was cancelled.");
            }
            if (password.length < 12 || password.length > 1024) {
                throw new IllegalArgumentException("Password must be between 12 and 1024 characters.");
            }
            if (!Arrays.equals(password, confirmation)) {
                throw new IllegalArgumentException("The passwords do not match.");
            }

            String passwordHash = PasswordUtil.hashPassword(password);
            long adminId = new AdminDAO().createFirstAdmin(
                    fullName.strip(), username.strip(), email.strip(), passwordHash
            );
            console.printf("Initial admin account created successfully (ID: %d).%n", adminId);
        } catch (IllegalArgumentException | SQLException exception) {
            console.printf("Admin setup failed: %s%n", exception.getMessage());
            exitCode = 1;
        } finally {
            if (password != null) {
                Arrays.fill(password, '\0');
            }
            if (confirmation != null) {
                Arrays.fill(confirmation, '\0');
            }
        }
        if (exitCode != 0) {
            System.exit(exitCode);
        }
    }

    private static String readRequired(Console console, String prompt, int maximumLength) {
        String value = console.readLine(prompt);
        if (value == null || value.isBlank() || value.length() > maximumLength) {
            throw new IllegalArgumentException("This value is required and must be at most "
                    + maximumLength + " characters.");
        }
        return value;
    }
}
