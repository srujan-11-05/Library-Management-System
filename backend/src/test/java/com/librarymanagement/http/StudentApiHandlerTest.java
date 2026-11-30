package com.librarymanagement.http;

import com.librarymanagement.auth.SessionManager;
import com.librarymanagement.dao.StudentDashboardRepository;
import com.librarymanagement.model.AuthenticatedUser;
import com.librarymanagement.model.UserRole;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.net.InetSocketAddress;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class StudentApiHandlerTest {
    private HttpServer server;
    private ExecutorService executor;
    private SessionManager sessions;
    private FakeStudentDashboard dashboard;
    private HttpClient client;
    private String baseUrl;

    @BeforeEach
    void startServer() throws Exception {
        sessions = new SessionManager();
        dashboard = new FakeStudentDashboard();
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/api/student", new StudentApiHandler(sessions, dashboard));
        executor = Executors.newFixedThreadPool(2);
        server.setExecutor(executor);
        server.start();
        baseUrl = "http://127.0.0.1:" + server.getAddress().getPort();
        client = HttpClient.newHttpClient();
    }

    @AfterEach
    void stopServer() {
        if (server != null) {
            server.stop(0);
        }
        if (executor != null) {
            executor.shutdown();
        }
    }

    @Test
    void requiresAnAuthenticatedStudent() throws Exception {
        assertEquals(401, get("/api/student/dashboard", null).statusCode());
        String adminSession = sessions.createSession(new AuthenticatedUser(5, "Admin", UserRole.ADMIN));
        assertEquals(403, get("/api/student/dashboard", adminSession).statusCode());
    }

    @Test
    void scopesStudentSummaryAndPersonalHistoryToTheAuthenticatedUser() throws Exception {
        long studentId = 72;
        String session = sessions.createSession(new AuthenticatedUser(studentId, "Reader", UserRole.STUDENT));

        assertEquals(200, get("/api/student/dashboard", session).statusCode());
        assertEquals(200, get("/api/student/issues", session).statusCode());
        assertEquals(200, get("/api/student/fines", session).statusCode());
        assertEquals(200, get("/api/student/notifications", session).statusCode());
        assertEquals(List.of(studentId, studentId, studentId, studentId, studentId),
                dashboard.scopedStudentIds);
    }

    @Test
    void profileResponseExposesOnlyStudentProfileFields() throws Exception {
        String session = sessions.createSession(new AuthenticatedUser(72, "Reader", UserRole.STUDENT));

        HttpResponse<String> response = get("/api/student/profile", session);

        assertEquals(200, response.statusCode());
        assertTrue(response.body().contains("\"usn\":\"USN072\""));
        assertFalse(response.body().contains("account_status"));
        assertFalse(response.body().contains("password_hash"));
    }

    @Test
    void appliesCatalogueSearchAndCategoryFilters() throws Exception {
        String session = sessions.createSession(new AuthenticatedUser(72, "Reader", UserRole.STUDENT));

        HttpResponse<String> response = get("/api/student/books?q=clean%20code&category=Technology", session);

        assertEquals(200, response.statusCode());
        assertEquals("clean code", dashboard.lastSearch);
        assertEquals("Technology", dashboard.lastCategory);
        assertTrue(response.body().contains("categories"));
    }

    @Test
    void profileUpdateAcceptsOnlyEditableFieldsAndPersistsUnderCurrentStudentId() throws Exception {
        String session = sessions.createSession(new AuthenticatedUser(72, "Reader", UserRole.STUDENT));

        HttpResponse<String> response = put(
                "/api/student/profile",
                session,
                """
                        {
                          "fullName": "Updated Reader",
                          "email": "reader@example.test",
                          "phoneNumber": "+1 (555) 010-2040",
                          "usn": "TAMPERED",
                          "accountStatus": "suspended",
                          "password": "not-accepted"
                        }
                        """
        );

        assertEquals(200, response.statusCode());
        assertEquals(72, dashboard.updatedStudentId);
        assertEquals("Updated Reader", dashboard.updatedFullName);
        assertEquals("reader@example.test", dashboard.updatedEmail);
        assertEquals("+1 (555) 010-2040", dashboard.updatedPhoneNumber);
    }

    @Test
    void validatesProfileEmailAndPhoneBeforeUpdating() throws Exception {
        String session = sessions.createSession(new AuthenticatedUser(72, "Reader", UserRole.STUDENT));

        HttpResponse<String> badEmail = put(
                "/api/student/profile", session,
                "{\"fullName\":\"Reader\",\"email\":\"not-an-email\",\"phoneNumber\":\"12345678\"}"
        );
        HttpResponse<String> badPhone = put(
                "/api/student/profile", session,
                "{\"fullName\":\"Reader\",\"email\":\"reader@example.test\",\"phoneNumber\":\"abc\"}"
        );

        assertEquals(400, badEmail.statusCode());
        assertEquals(400, badPhone.statusCode());
        assertEquals(0, dashboard.updatedStudentId);
    }

    @Test
    void reportsDuplicateEmailConflict() throws Exception {
        dashboard.rejectDuplicateEmail = true;
        String session = sessions.createSession(new AuthenticatedUser(72, "Reader", UserRole.STUDENT));

        HttpResponse<String> response = put(
                "/api/student/profile", session,
                "{\"fullName\":\"Reader\",\"email\":\"used@example.test\",\"phoneNumber\":\"12345678\"}"
        );

        assertEquals(409, response.statusCode());
        assertTrue(response.body().contains("already uses"));
    }

    private HttpResponse<String> get(String path, String sessionId) throws Exception {
        HttpRequest.Builder request = HttpRequest.newBuilder(URI.create(baseUrl + path)).GET();
        if (sessionId != null) {
            request.header("Cookie", SessionManager.COOKIE_NAME + "=" + sessionId);
        }
        return client.send(request.build(), HttpResponse.BodyHandlers.ofString());
    }

    private HttpResponse<String> put(String path, String sessionId, String json) throws Exception {
        HttpRequest.Builder request = HttpRequest.newBuilder(URI.create(baseUrl + path))
                .header("Content-Type", "application/json")
                .PUT(HttpRequest.BodyPublishers.ofString(json));
        if (sessionId != null) {
            request.header("Cookie", SessionManager.COOKIE_NAME + "=" + sessionId);
        }
        return client.send(request.build(), HttpResponse.BodyHandlers.ofString());
    }

    private static final class FakeStudentDashboard implements StudentDashboardRepository {
        private final List<Long> scopedStudentIds = new ArrayList<>();
        private String lastSearch;
        private String lastCategory;
        private long updatedStudentId;
        private String updatedFullName;
        private String updatedEmail;
        private String updatedPhoneNumber;
        private boolean rejectDuplicateEmail;

        @Override
        public Map<String, Object> summary(long studentId) {
            scopedStudentIds.add(studentId);
            return Map.of(
                    "availableBooks", 8,
                    "issuedBooks", 1,
                    "overdueBooks", 0,
                    "outstandingFines", new BigDecimal("0.00")
            );
        }

        @Override
        public List<Map<String, Object>> books(String search, String category) {
            lastSearch = search;
            lastCategory = category;
            return List.of();
        }

        @Override
        public List<String> bookCategories() {
            return List.of("Technology");
        }

        @Override
        public List<Map<String, Object>> issues(long studentId) {
            scopedStudentIds.add(studentId);
            return List.of();
        }

        @Override
        public List<Map<String, Object>> fines(long studentId) {
            scopedStudentIds.add(studentId);
            return List.of();
        }

        @Override
        public List<Map<String, Object>> notifications(long studentId) {
            scopedStudentIds.add(studentId);
            return List.of();
        }

        @Override
        public Map<String, Object> profile(long studentId) {
            scopedStudentIds.add(studentId);
            return Map.of(
                    "full_name", "Reader",
                    "usn", "USN072",
                    "email", "reader@example.test",
                    "phone_number", "1234567890"
            );
        }

        @Override
        public void updateProfile(long studentId, String fullName, String email, String phoneNumber) {
            if (rejectDuplicateEmail) {
                throw new AdminDashboardException(409, "Another student already uses that email address.");
            }
            updatedStudentId = studentId;
            updatedFullName = fullName;
            updatedEmail = email;
            updatedPhoneNumber = phoneNumber;
        }
    }
}
