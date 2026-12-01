# Library Management System

A web-based Library Management System built with Core Java, JDBC, PostgreSQL, HTML, CSS, and JavaScript.

## Project structure

- `backend/` - Core Java HTTP server, application logic, tests, and database scripts.
- `backend/database/` - PostgreSQL database creation, schema, and optional sample records.
- `frontend/` - Browser interface and static assets.
- `database/` - Reserved from the initial project scaffold; Phase 2 SQL files are in `backend/database/`.
- `docs/` - Project and setup documentation.

## Backend database connection test

The backend uses Maven and requires JDK 25 or later. Set `JAVA_HOME` to a JDK 25 installation when running Maven, and verify it with `mvn -version`. Its JDBC URL is stored in `backend/src/main/resources/db.properties`; set `DB_USERNAME` and `DB_PASSWORD` in the process environment before running the database connection test. Keep credentials out of source files and version control.

## Phase 5: authentication

The Core Java `HttpServer` serves the frontend and authentication API from the same origin. Admin and student credentials are checked against the existing `admin` and `students` tables; the existing database schema is unchanged. Passwords use PBKDF2-HMAC-SHA256 hashes with individual random salts. Sessions are held server-side and use HttpOnly, SameSite cookies.

Set `DB_USERNAME` and `DB_PASSWORD` in the PowerShell terminal that will run the server. Keep the password in the environment only for that terminal session; do not put it in Java, SQL, or this README. Start the server from the project root:

```powershell
mvn -f backend\pom.xml compile exec:java -Dexec.mainClass=com.librarymanagement.LibraryServer
```

Open `http://localhost:8080` in a browser. The server binds to loopback only. To use HTTPS in a deployment, terminate TLS in a trusted reverse proxy and set `COOKIE_SECURE=true` for the Java process.

Create the first administrator only while `admin` is empty. With the same database environment variables set, run the following in an interactive terminal so the password can be entered without echo:

```powershell
mvn -f backend\pom.xml exec:java -Dexec.mainClass=com.librarymanagement.setup.AdminSetup
```

The setup utility collects the admin name, username, email, and a password of at least 12 characters. It hashes the password before saving it and refuses to create another initial admin. Student accounts must already exist in `students` with a compatible password hash and `account_status = 'active'`; no student or admin test accounts are inserted automatically.

Administrators can view and update the daily fine rate in **Admin Dashboard → Library Settings**. The rate is stored in `system_settings` under `fine_daily_rate` and is read by the overdue fine scheduler. A zero rate prevents new fine amounts from accruing; changing the setting itself does not alter existing fines or payment history.

## Progressive Web App

The frontend includes a root-scoped web manifest and service worker. The worker precaches only public static app-shell assets and the offline fallback; it does not cache page navigations, API responses, or non-GET requests. Increment the cache version in `frontend/sw.js` when changing the precached app-shell assets. Offline mode is informational only: sign-in and all library operations require a live connection.

On desktop, run the app at `http://localhost:8080` and use Chrome's **Install Library Management System** option when it appears. Android installation requires the app to be reachable over HTTPS; the development server binds to loopback, so use an HTTPS reverse proxy or equivalent secure deployment reachable by the phone. Installation and offline browser behavior must be confirmed in the target Chrome/browser environment.

## Student dashboard

Students sign in with their existing account and can view the available catalogue, their own active loans, fines and payment history, and notification history. The student API scopes personal data to the authenticated session; profile updates allow name, email and phone changes while keeping USN read-only. The dashboard uses the existing PostgreSQL tables and requires no schema migration.

## Resend email delivery

The notification delivery service sends email using the Resend HTTPS API. Configure `RESEND_API_KEY` and `RESEND_FROM_EMAIL` in the hosting environment; if no sender is configured, the service uses Resend's `onboarding@resend.dev` test sender. The test sender has recipient restrictions; use a verified sending domain for normal production delivery. Keep the API key out of source control and logs.

`LibraryServer` starts the notification generator on the existing scheduled executor. It performs an initial scan and then scans hourly for due-date reminders, overdue notices, and pending deliveries. Delivery remains disabled by default: leave `EMAIL_DELIVERY_ENABLED` unset or set it to `false` to queue notifications without sending them. Enable it only when Resend credentials and sender verification are configured. Registration confirmations, fine updates, and payment confirmations continue through the existing notification queue; status and history remain visible in the Admin Dashboard.

For Render, set these environment variables in the service's **Environment** settings:

- `RESEND_API_KEY` — your Resend API key.
- `RESEND_FROM_EMAIL` — `onboarding@resend.dev` for restricted test sending, or an address on your verified domain.
- `EMAIL_DELIVERY_ENABLED` — `true` to enable scheduled notification delivery.

Do not paste the API key into chat, source code, or Git-tracked files.

Run the focused authentication and session tests with:

```powershell
mvn -f backend\pom.xml test
```

These tests exercise authentication, account status checks, HTTP sessions, role-protected routes, expiry, and logout using isolated in-memory test accounts. They do not connect to or change the configured PostgreSQL database.
