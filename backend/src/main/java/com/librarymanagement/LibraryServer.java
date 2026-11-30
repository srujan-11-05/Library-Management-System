package com.librarymanagement;

import com.librarymanagement.auth.AuthenticationService;
import com.librarymanagement.auth.SessionManager;
import com.librarymanagement.dao.AdminDashboardDAO;
import com.librarymanagement.http.AuthHandler;
import com.librarymanagement.http.AdminApiHandler;
import com.librarymanagement.http.DashboardHandler;
import com.librarymanagement.http.StaticFileHandler;
import com.librarymanagement.http.StudentApiHandler;
import com.librarymanagement.model.UserRole;
import com.librarymanagement.scheduler.NotificationScheduler;
import com.librarymanagement.scheduler.OverdueFineScheduler;
import com.sun.net.httpserver.HttpServer;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;

public final class LibraryServer {

    private LibraryServer() {
    }

    public static void main(String[] args) throws IOException {

        int port = configuredPort();

        Path frontendRoot = frontendRoot();

        SessionManager sessionManager = new SessionManager();

        HttpServer server = createServer(port, frontendRoot, sessionManager);

        ExecutorService executor = Executors.newFixedThreadPool(8);

        ScheduledExecutorService fineScheduler =
                Executors.newSingleThreadScheduledExecutor();

        server.setExecutor(executor);

        Runtime.getRuntime().addShutdownHook(new Thread(() -> {
            server.stop(1);
            executor.shutdown();
            fineScheduler.shutdown();
        }));

        server.start();

        // Start automatic overdue fine generation
        new OverdueFineScheduler(new AdminDashboardDAO())
                .start(fineScheduler);

        // Start automatic email notification delivery
        new NotificationScheduler(new AdminDashboardDAO())
                .start(fineScheduler);

        System.out.println("Serving frontend files from " + frontendRoot);

        System.out.println(
                "Library Management System is running on port "
                        + server.getAddress().getPort()
        );

        System.out.println("Press Ctrl+C to stop the server.");
    }

    private static Path frontendRoot() throws IOException {

        String configuredDirectory = System.getenv("FRONTEND_DIR");

        if (configuredDirectory != null && !configuredDirectory.isBlank()) {

            Path configuredPath = Path.of(configuredDirectory)
                    .toAbsolutePath()
                    .normalize();

            if (!Files.isDirectory(configuredPath)) {
                throw new IOException(
                        "FRONTEND_DIR does not point to a frontend directory: "
                                + configuredPath
                );
            }

            return configuredPath;
        }

        Path workingDirectory = Path.of("")
                .toAbsolutePath()
                .normalize();

        Path projectFrontend = workingDirectory.resolve("frontend");

        if (Files.isDirectory(projectFrontend)) {
            return projectFrontend;
        }

        Path parentFrontend = workingDirectory
                .resolve("..")
                .resolve("frontend")
                .normalize();

        if (Files.isDirectory(parentFrontend)) {
            return parentFrontend;
        }

        throw new IOException(
                "Could not locate the frontend directory from "
                        + workingDirectory
                        + ". Set FRONTEND_DIR to the directory containing index.html."
        );
    }

    public static HttpServer createServer(
            int port,
            Path frontendRoot,
            SessionManager sessionManager
    ) throws IOException {

        // Listen on all network interfaces for cloud deployment
        HttpServer server = HttpServer.create(
                new InetSocketAddress("0.0.0.0", port),
                0
        );

        // Authentication API
        server.createContext(
                "/api/auth",
                new AuthHandler(
                        new AuthenticationService(),
                        sessionManager
                )
        );

        // Admin API
        server.createContext(
                "/api/admin",
                new AdminApiHandler(sessionManager)
        );

        // Student API
        server.createContext(
                "/api/student",
                new StudentApiHandler(sessionManager)
        );

        // Admin dashboard
        server.createContext(
                "/admin/dashboard",
                new DashboardHandler(
                        sessionManager,
                        UserRole.ADMIN,
                        "/admin/dashboard",
                        "/login/admin.html",
                        frontendRoot.resolve("dashboard/admin.html")
                )
        );

        // Student dashboard
        server.createContext(
                "/student/dashboard",
                new DashboardHandler(
                        sessionManager,
                        UserRole.STUDENT,
                        "/student/dashboard",
                        "/login/student.html",
                        frontendRoot.resolve("dashboard/student.html")
                )
        );

        // Frontend static files
        server.createContext(
                "/",
                new StaticFileHandler(frontendRoot)
        );

        return server;
    }

    private static int configuredPort() {

        String value = System.getenv().getOrDefault("PORT", "8080");

        try {

            int port = Integer.parseInt(value);

            if (port < 1 || port > 65535) {
                throw new IllegalArgumentException(
                        "PORT must be between 1 and 65535."
                );
            }

            return port;

        } catch (NumberFormatException exception) {

            throw new IllegalArgumentException(
                    "PORT must be a valid TCP port number.",
                    exception
            );
        }
    }
}