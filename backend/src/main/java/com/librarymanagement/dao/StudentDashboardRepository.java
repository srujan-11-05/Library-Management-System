package com.librarymanagement.dao;

import java.sql.SQLException;
import java.util.List;
import java.util.Map;

public interface StudentDashboardRepository {
    Map<String, Object> summary(long studentId) throws SQLException;

    List<Map<String, Object>> books(String search, String category) throws SQLException;

    List<String> bookCategories() throws SQLException;

    List<Map<String, Object>> issues(long studentId) throws SQLException;

    List<Map<String, Object>> fines(long studentId) throws SQLException;

    List<Map<String, Object>> notifications(long studentId) throws SQLException;

    Map<String, Object> profile(long studentId) throws SQLException;

    void updateProfile(long studentId, String fullName, String email, String phoneNumber) throws SQLException;
}
