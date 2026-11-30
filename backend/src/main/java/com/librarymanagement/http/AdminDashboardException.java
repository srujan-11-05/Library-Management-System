package com.librarymanagement.http;

public final class AdminDashboardException extends RuntimeException {
    private final int statusCode;

    public AdminDashboardException(int statusCode, String message) {
        super(message);
        this.statusCode = statusCode;
    }

    public int statusCode() {
        return statusCode;
    }
}
