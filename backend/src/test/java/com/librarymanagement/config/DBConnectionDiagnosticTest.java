package com.librarymanagement.config;

import org.junit.jupiter.api.Test;

import java.sql.SQLException;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class DBConnectionDiagnosticTest {
    @Test
    void identifiesAuthenticationFailuresWithoutIncludingDriverDetails() {
        String diagnostic = DBConnection.describeConnectionFailure(
                new SQLException("password was rejected: do-not-print-this", "28P01")
        );

        assertTrue(diagnostic.contains("SQLSTATE 28P01"));
        assertTrue(diagnostic.contains("DB_USERNAME and DB_PASSWORD"));
        assertFalse(diagnostic.contains("do-not-print-this"));
    }

    @Test
    void identifiesMissingDatabaseAndNetworkFailures() {
        String missingDatabase = DBConnection.describeConnectionFailure(
                new SQLException("database unavailable", "3D000")
        );
        String networkFailure = DBConnection.describeConnectionFailure(
                new SQLException("connection refused", "08001")
        );

        assertTrue(missingDatabase.contains("requested database does not exist"));
        assertTrue(missingDatabase.contains("db.url in /db.properties"));
        assertTrue(networkFailure.contains("configured host and port"));
    }
}
