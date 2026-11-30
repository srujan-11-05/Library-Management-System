package com.librarymanagement.model;

public enum UserRole {
    ADMIN("/admin/dashboard"),
    STUDENT("/student/dashboard");

    private final String dashboardPath;

    UserRole(String dashboardPath) {
        this.dashboardPath = dashboardPath;
    }

    public String dashboardPath() {
        return dashboardPath;
    }
}
