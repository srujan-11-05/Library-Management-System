const studentApi = "/api/student";
const studentState = {
    profile: null,
    loaded: new Set(),
    alertTimeout: null,
    searchTimeout: null
};

const $ = (selector, root = document) => root.querySelector(selector);
const $$ = (selector, root = document) => Array.from(root.querySelectorAll(selector));

async function requestJson(path, options = {}) {
    const headers = new Headers(options.headers || {});
    headers.set("Accept", "application/json");
    if (options.body !== undefined) {
        headers.set("Content-Type", "application/json");
    }

    let response;
    try {
        response = await fetch(path, {
            ...options,
            headers,
            credentials: "same-origin",
            cache: "no-store"
        });
    } catch {
        throw new Error("Could not reach the library server. Check your connection and try again.");
    }

    let result = {};
    try {
        result = await response.json();
    } catch {
        if (response.ok) {
            throw new Error("The server returned an unreadable response.");
        }
    }
    if (response.status === 401) {
        window.location.replace("/login/student.html");
        throw new Error("Your session expired. Sign in again.");
    }
    if (!response.ok) {
        throw new Error(result.message || `The request failed (HTTP ${response.status}).`);
    }
    return result;
}

function showAlert(message, isError = false) {
    const alert = $("[data-dashboard-alert]");
    alert.textContent = message;
    alert.hidden = false;
    alert.classList.toggle("is-error", isError);
    window.clearTimeout(studentState.alertTimeout);
    studentState.alertTimeout = window.setTimeout(() => {
        alert.hidden = true;
    }, isError ? 7000 : 4500);
}

function textCell(value, className = "") {
    const cell = document.createElement("td");
    cell.textContent = value == null || value === "" ? "—" : String(value);
    if (className) {
        cell.className = className;
    }
    return cell;
}

function statusBadge(status) {
    const badge = document.createElement("span");
    const safeStatus = String(status || "unknown").toLowerCase();
    badge.className = `student-status student-status-${safeStatus.replace(/[^a-z0-9-]/g, "")}`;
    badge.textContent = safeStatus.replaceAll("_", " ");
    return badge;
}

function formatDate(value) {
    if (!value) {
        return "—";
    }
    const date = /^\d{4}-\d{2}-\d{2}$/.test(value)
        ? new Date(`${value}T00:00:00`)
        : new Date(value);
    return Number.isNaN(date.getTime())
        ? String(value)
        : new Intl.DateTimeFormat(undefined, { year: "numeric", month: "short", day: "numeric" }).format(date);
}

function formatMoney(value) {
    return new Intl.NumberFormat("en-IN", {
        style: "currency",
        currency: "INR",
        minimumFractionDigits: 2
    }).format(Number(value || 0));
}

async function checkSession() {
    const session = await requestJson("/api/auth/session");
    if (session.role !== "student") {
        window.location.replace("/");
        throw new Error("Student access is required.");
    }
}

async function loadDashboard() {
    const data = await requestJson(`${studentApi}/dashboard`);
    studentState.profile = data.profile;
    renderProfile(data.profile);
    $$("[data-heading-name]").forEach((item) => {
        item.textContent = data.profile.full_name;
    });
    $$("[data-student-name]").forEach((item) => {
        item.textContent = data.profile.full_name;
    });
    $$("[data-heading-usn], [data-student-usn]").forEach((item) => {
        item.textContent = data.profile.usn;
    });
    $$("[data-stat='availableBooks']").forEach((item) => {
        item.textContent = String(data.availableBooks ?? 0);
    });
    $$("[data-stat='issuedBooks']").forEach((item) => {
        item.textContent = String(data.issuedBooks ?? 0);
    });
    $$("[data-stat='overdueBooks']").forEach((item) => {
        item.textContent = String(data.overdueBooks ?? 0);
    });
    $$("[data-stat='outstandingFines']").forEach((item) => {
        item.textContent = formatMoney(data.outstandingFines);
    });
    studentState.loaded.add("overview");
    studentState.loaded.add("profile");
}

function renderProfile(profile) {
    const form = $("[data-profile-form]");
    form.elements.fullName.value = profile.full_name || "";
    form.elements.usn.value = profile.usn || "";
    form.elements.email.value = profile.email || "";
    form.elements.phoneNumber.value = profile.phone_number || "";
}

async function loadBooks() {
    const search = encodeURIComponent($("[data-book-search]").value.trim());
    const category = encodeURIComponent($("[data-category-filter]").value);
    const data = await requestJson(`${studentApi}/books?q=${search}&category=${category}`);
    const filter = $("[data-category-filter]");
    const selectedCategory = filter.value;
    const options = [new Option("All categories", "")];
    data.categories.forEach((value) => options.push(new Option(value, value)));
    filter.replaceChildren(...options);
    if (data.categories.includes(selectedCategory)) {
        filter.value = selectedCategory;
    }
    renderBooks(data.books);
    studentState.loaded.add("catalogue");
}

function renderBooks(books) {
    const container = $("[data-book-list]");
    const count = $("[data-book-count]");
    count.textContent = `${books.length} available ${books.length === 1 ? "title" : "titles"}`;
    if (books.length === 0) {
        container.replaceChildren(emptyMessage("No available books match your search."));
        return;
    }
    container.replaceChildren(...books.map((book) => {
        const card = document.createElement("article");
        card.className = "student-book-card";
        const category = document.createElement("span");
        category.className = "student-book-category";
        category.textContent = book.category || "Uncategorized";
        const title = document.createElement("h3");
        title.textContent = book.title;
        const author = document.createElement("p");
        author.className = "student-book-author";
        author.textContent = `by ${book.author}`;
        const metadata = document.createElement("dl");
        metadata.append(
            detailPair("Publisher", book.publisher || "Not listed"),
            detailPair("ISBN", book.isbn || "Not listed")
        );
        const available = document.createElement("p");
        available.className = "student-availability";
        available.textContent = `${book.available_copies} of ${book.total_copies} copies available`;
        card.append(category, title, author, metadata, available);
        return card;
    }));
}

function detailPair(label, value) {
    const group = document.createElement("div");
    const term = document.createElement("dt");
    term.textContent = label;
    const description = document.createElement("dd");
    description.textContent = value;
    group.append(term, description);
    return group;
}

async function loadIssues() {
    const data = await requestJson(`${studentApi}/issues`);
    const body = $("[data-issue-list]");
    if (data.issues.length === 0) {
        body.replaceChildren(emptyTableRow(4, "You do not have any books checked out."));
    } else {
        body.replaceChildren(...data.issues.map((issue) => {
            const row = document.createElement("tr");
            if (issue.overdue) {
                row.className = "student-overdue-row";
            }
            const book = document.createElement("td");
            const title = document.createElement("strong");
            title.textContent = issue.title;
            const author = document.createElement("small");
            author.textContent = issue.author;
            book.append(title, author);
            row.append(
                book,
                textCell(formatDate(issue.issue_date)),
                textCell(formatDate(issue.due_date)),
                statusCell(issue.overdue ? "Overdue" : issue.issue_status)
            );
            return row;
        }));
    }
    studentState.loaded.add("loans");
}

async function loadFines() {
    const data = await requestJson(`${studentApi}/fines`);
    const container = $("[data-fine-list]");
    if (data.fines.length === 0) {
        container.replaceChildren(emptyMessage("You have no fine records."));
    } else {
        container.replaceChildren(...data.fines.map(renderFine));
    }
    studentState.loaded.add("fines");
}

function renderFine(fine) {
    const card = document.createElement("article");
    card.className = "student-panel student-fine-card";
    const heading = document.createElement("div");
    heading.className = "student-fine-heading";
    const title = document.createElement("div");
    const bookTitle = document.createElement("h3");
    bookTitle.textContent = fine.book_title;
    const issueLabel = document.createElement("small");
    issueLabel.textContent = `Issue #${fine.issue_record_id} · ${fine.days_overdue} overdue day(s)`;
    title.append(bookTitle, issueLabel);
    heading.append(title, statusBadge(fine.payment_status));
    const totals = document.createElement("dl");
    totals.className = "student-fine-totals";
    totals.append(
        detailPair("Fine amount", formatMoney(fine.fine_amount)),
        detailPair("Amount paid", formatMoney(fine.paid_amount)),
        detailPair("Remaining balance", formatMoney(fine.remaining_balance))
    );
    card.append(heading, totals);
    const payments = document.createElement("details");
    payments.className = "student-payment-history";
    const summary = document.createElement("summary");
    const history = fine.payments || [];
    summary.textContent = `Payment history (${history.length})`;
    payments.append(summary);
    if (history.length === 0) {
        const none = document.createElement("p");
        none.textContent = "No payments recorded.";
        payments.append(none);
    } else {
        const tableWrap = document.createElement("div");
        tableWrap.className = "student-table-wrap";
        const table = document.createElement("table");
        table.className = "student-table student-payment-table";
        const header = document.createElement("thead");
        const headerRow = document.createElement("tr");
        ["Date", "Amount", "Method"].forEach((label) => {
            const cell = document.createElement("th");
            cell.textContent = label;
            headerRow.append(cell);
        });
        header.append(headerRow);
        const body = document.createElement("tbody");
        history.forEach((payment) => {
            const row = document.createElement("tr");
            row.append(
                textCell(formatDate(payment.payment_date)),
                textCell(formatMoney(payment.amount_paid)),
                textCell(String(payment.payment_method).replaceAll("_", " "))
            );
            body.append(row);
        });
        table.append(header, body);
        tableWrap.append(table);
        payments.append(tableWrap);
    }
    card.append(payments);
    return card;
}

async function loadNotifications() {
    const data = await requestJson(`${studentApi}/notifications`);
    const container = $("[data-notification-list]");
    if (data.notifications.length === 0) {
        container.replaceChildren(emptyMessage("There are no notifications for your account."));
    } else {
        container.replaceChildren(...data.notifications.map((notification) => {
            const card = document.createElement("article");
            card.className = "student-panel student-notification-card";
            const heading = document.createElement("div");
            heading.className = "student-notification-heading";
            const title = document.createElement("div");
            const subject = document.createElement("h3");
            subject.textContent = notification.subject;
            const meta = document.createElement("p");
            meta.textContent = `${String(notification.notification_type).replaceAll("_", " ")} · `
                + formatDate(notification.sent_at || notification.scheduled_at || notification.created_at);
            title.append(subject, meta);
            heading.append(title, statusBadge(notification.delivery_status));
            const message = document.createElement("p");
            message.className = "student-notification-body";
            message.textContent = notification.body;
            card.append(heading, message);
            return card;
        }));
    }
    studentState.loaded.add("notifications");
}

function statusCell(status) {
    const cell = document.createElement("td");
    cell.append(statusBadge(status));
    return cell;
}

function emptyMessage(message) {
    const item = document.createElement("p");
    item.className = "student-empty";
    item.textContent = message;
    return item;
}

function emptyTableRow(columnCount, message) {
    const row = document.createElement("tr");
    const cell = document.createElement("td");
    cell.className = "student-empty";
    cell.colSpan = columnCount;
    cell.textContent = message;
    row.append(cell);
    return row;
}

async function showSection(sectionName) {
    $$("[data-section]").forEach((section) => {
        section.hidden = section.dataset.section !== sectionName;
    });
    $$("[data-section-link]").forEach((button) => {
        if (button.dataset.sectionLink === sectionName) {
            button.setAttribute("aria-current", "page");
        } else {
            button.removeAttribute("aria-current");
        }
    });

    const loaders = {
        overview: loadDashboard,
        catalogue: loadBooks,
        loans: loadIssues,
        fines: loadFines,
        notifications: loadNotifications,
        profile: loadProfile
    };
    if (studentState.loaded.has(sectionName)) {
        return;
    }
    try {
        await loaders[sectionName]();
    } catch (error) {
        showAlert(error.message, true);
    }
}

async function loadProfile() {
    const profile = await requestJson(`${studentApi}/profile`);
    studentState.profile = profile;
    renderProfile(profile);
    $$("[data-student-name], [data-heading-name]").forEach((item) => {
        item.textContent = profile.full_name;
    });
    $$("[data-student-usn], [data-heading-usn]").forEach((item) => {
        item.textContent = profile.usn;
    });
    studentState.loaded.add("profile");
}

async function saveProfile(event) {
    event.preventDefault();
    const form = event.currentTarget;
    const submit = form.querySelector("button[type='submit']");
    const fullName = form.elements.fullName.value.trim();
    const email = form.elements.email.value.trim();
    const phoneNumber = form.elements.phoneNumber.value.trim();
    const digits = phoneNumber.replace(/\D/g, "");
    const feedback = $("[data-profile-message]");
    feedback.textContent = "";
    feedback.classList.remove("is-error");

    if (digits.length < 7 || !/^\+?[0-9\s().-]{7,30}$/.test(phoneNumber)) {
        feedback.textContent = "Enter a valid phone number with at least 7 digits.";
        feedback.classList.add("is-error");
        return;
    }

    submit.disabled = true;
    try {
        const result = await requestJson(`${studentApi}/profile`, {
            method: "PUT",
            body: JSON.stringify({ fullName, email, phoneNumber })
        });
        feedback.textContent = result.message || "Profile updated successfully.";
        studentState.loaded.delete("profile");
        await loadProfile();
        await loadDashboard();
    } catch (error) {
        feedback.textContent = error.message;
        feedback.classList.add("is-error");
    } finally {
        submit.disabled = false;
    }
}

async function signOut(button) {
    button.disabled = true;
    try {
        const response = await fetch("/api/auth/logout", {
            method: "POST",
            headers: { "Accept": "application/json" },
            credentials: "same-origin",
            cache: "no-store"
        });
        if (!response.ok) {
            throw new Error("Unable to sign out right now. Please try again.");
        }
        window.location.replace("/login/");
    } catch (error) {
        showAlert(error.message, true);
        button.disabled = false;
    }
}

function bindEvents() {
    $$("[data-section-link]").forEach((button) => {
        button.addEventListener("click", () => showSection(button.dataset.sectionLink));
    });
    $$("[data-go-section]").forEach((button) => {
        button.addEventListener("click", () => showSection(button.dataset.goSection));
    });
    $$("[data-logout]").forEach((button) => {
        button.addEventListener("click", () => signOut(button));
    });
    $("[data-profile-form]").addEventListener("submit", saveProfile);
    $("[data-category-filter]").addEventListener("change", () => {
        studentState.loaded.delete("catalogue");
        loadBooks().catch((error) => showAlert(error.message, true));
    });
    $("[data-book-search]").addEventListener("input", () => {
        window.clearTimeout(studentState.searchTimeout);
        studentState.searchTimeout = window.setTimeout(() => {
            studentState.loaded.delete("catalogue");
            loadBooks().catch((error) => showAlert(error.message, true));
        }, 250);
    });
    $$("[data-current-year]").forEach((item) => {
        item.textContent = String(new Date().getFullYear());
    });
}

async function initializeStudentDashboard() {
    bindEvents();
    try {
        await checkSession();
        await loadDashboard();
    } catch (error) {
        showAlert(error.message, true);
    }
}

initializeStudentDashboard();
