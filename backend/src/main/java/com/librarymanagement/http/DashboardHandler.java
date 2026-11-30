package com.librarymanagement.http;

import com.librarymanagement.auth.SessionManager;
import com.librarymanagement.model.UserRole;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpHandler;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Optional;
import java.util.logging.Level;
import java.util.logging.Logger;

public final class DashboardHandler implements HttpHandler {
    private static final Logger LOGGER = Logger.getLogger(DashboardHandler.class.getName());

    private final SessionManager sessionManager;
    private final UserRole requiredRole;
    private final String route;
    private final String loginPath;
    private final Path dashboardFile;

    public DashboardHandler(
            SessionManager sessionManager,
            UserRole requiredRole,
            String route,
            String loginPath,
            Path dashboardFile
    ) {
        this.sessionManager = sessionManager;
        this.requiredRole = requiredRole;
        this.route = route;
        this.loginPath = loginPath;
        this.dashboardFile = dashboardFile;
    }

    @Override
    public void handle(HttpExchange exchange) throws IOException {
        HttpResponses.setSecurityHeaders(exchange);
        if (!"GET".equals(exchange.getRequestMethod())) {
            exchange.getResponseHeaders().set("Allow", "GET");
            HttpResponses.sendText(exchange, 405, "Method not allowed.");
            return;
        }
        if (!route.equals(exchange.getRequestURI().getPath())) {
            HttpResponses.sendText(exchange, 404, "Page not found.");
            return;
        }

        Optional<com.librarymanagement.model.AuthenticatedUser> user =
                sessionManager.getAuthenticatedUser(exchange);
        if (user.isEmpty()) {
            HttpResponses.redirect(exchange, 303, loginPath);
            return;
        }
        if (user.get().role() != requiredRole) {
            HttpResponses.sendText(exchange, 403, "You do not have permission to access this page.");
            return;
        }

        try {
            HttpResponses.sendHtml(exchange, Files.readAllBytes(dashboardFile));
        } catch (IOException exception) {
            LOGGER.log(Level.SEVERE, "Could not read the protected dashboard page.", exception);
            HttpResponses.sendText(exchange, 500, "Dashboard is temporarily unavailable.");
        }
    }
}
