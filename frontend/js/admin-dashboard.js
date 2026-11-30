const adminApi = "/api/admin";
const state = {
    books: [],
    students: [],
    issues: [],
    fines: [],
    notifications: [],
    admin: null,
    alertTimeout: null
};

const sectionTitles = {
    overview: "Overview",
    books: "Books",
    students: "Students",
    circulation: "Issue & return",
    fines: "Fines",
    notifications: "Notifications",
    settings: "Library Settings",
    profile: "Admin profile"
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
    } catch (error) {
        throw new Error("Could not reach the library server. Check that it is running and try again.");
    }

    let result = {};
    try {
        result = await response.json();
    } catch (error) {
        if (response.ok) {
            throw new Error("The server returned an unreadable response.");
        }
    }

    if (response.status === 401) {
        window.location.replace("/login/admin.html");
        throw new Error("Your session expired. Sign in again.");
    }
    if (response.status === 403) {
        throw new Error(result.message || "Administrator access is required.");
    }
    if (!response.ok) {
        const message = response.status === 404
            ? "The dashboard API route was not found. Restart the backend using the updated project."
            : `The dashboard API request failed (HTTP ${response.status}). Please try again.`;
        throw new Error(result.message || message);
    }
    return result;
}

function showAlert(message, isError = false) {
    const alert = $("[data-dashboard-alert]");
    if (!alert) {
        return;
    }
    alert.textContent = message;
    alert.hidden = false;
    alert.classList.toggle("is-error", isError);
    window.clearTimeout(state.alertTimeout);
    state.alertTimeout = window.setTimeout(() => {
        alert.hidden = true;
    }, isError ? 7000 : 4200);
}

function cell(text, className = "") {
    const element = document.createElement("td");
    element.textContent = text == null || text === "" ? "—" : String(text);
    if (className) {
        element.className = className;
    }
    return element;
}

function textElement(tag, text, className = "") {
    const element = document.createElement(tag);
    element.textContent = text == null || text === "" ? "—" : String(text);
    if (className) {
        element.className = className;
    }
    return element;
}

function button(text, action, id, className = "table-action") {
    const control = document.createElement("button");
    control.type = "button";
    control.className = className;
    control.textContent = text;
    control.dataset.rowAction = action;
    control.dataset.recordId = String(id);
    return control;
}

function titleCell(title, subtitle) {
    const wrapper = document.createElement("div");
    wrapper.className = "cell-title";
    wrapper.append(textElement("strong", title), textElement("small", subtitle));
    const cellElement = document.createElement("td");
    cellElement.append(wrapper);
    return cellElement;
}

function badge(status) {
    const normalized = String(status || "unknown").toLowerCase();
    const label = normalized.replaceAll("_", " ");
    const element = textElement("span", label, `status-pill status-${normalized}`);
    return element;
}

function actionCell(...actions) {
    const td = document.createElement("td");
    const container = document.createElement("span");
    container.className = "row-actions";
    container.append(...actions);
    td.append(container);
    return td;
}

function emptyRow(body, columns, message) {
    const tr = document.createElement("tr");
    const td = cell(message, "table-empty");
    td.colSpan = columns;
    tr.append(td);
    body.replaceChildren(tr);
}

function formatDate(value) {
    if (value == null || value === "") {
        return "—";
    }
    if (typeof value === "string" && /^\d{4}-\d{2}-\d{2}/.test(value)) {
        return value.slice(0, 10);
    }
    const date = typeof value === "number" ? new Date(value) : new Date(String(value));
    return Number.isNaN(date.getTime()) ? String(value) : date.toLocaleDateString();
}

function formatMoney(value) {
    const amount = Number(value);
    if (!Number.isFinite(amount)) {
        return "—";
    }
    return new Intl.NumberFormat(undefined, {
        style: "currency",
        currency: "INR",
        minimumFractionDigits: 2
    }).format(amount);
}

function debounce(callback, wait = 250) {
    let timer;
    return (...args) => {
        window.clearTimeout(timer);
        timer = window.setTimeout(() => callback(...args), wait);
    };
}

function showSection(name) {
    if (!sectionTitles[name]) {
        return;
    }
    $$("[data-section]").forEach((section) => {
        const active = section.dataset.section === name;
        section.hidden = !active;
        section.classList.toggle("is-visible", active);
    });
    $$("[data-section-link]").forEach((link) => {
        link.classList.toggle("is-active", link.dataset.sectionLink === name);
        if (link.dataset.sectionLink === name && link.matches("button.admin-nav-link")) {
            link.setAttribute("aria-current", "page");
        } else {
            link.removeAttribute("aria-current");
        }
    });
    const title = $("[data-current-section-title]");
    if (title) {
        title.textContent = sectionTitles[name];
    }
    closeSidebar();
    const loaders = {
        overview: loadOverview,
        books: loadBooks,
        students: loadStudents,
        circulation: loadIssues,
        fines: loadFines,
        notifications: loadNotifications,
        settings: loadFineRateSettings,
        profile: loadProfile
    };
    loaders[name]().catch((error) => showAlert(error.message, true));
}

function openDialog(id) {
    const dialog = document.getElementById(id);
    if (dialog && typeof dialog.showModal === "function") {
        dialog.showModal();
    }
}

function closeDialog(element) {
    const dialog = element.closest("dialog");
    if (dialog) {
        dialog.close();
    }
}

function closeSidebar() {
    const sidebar = $("#admin-sidebar");
    const toggle = $("[data-sidebar-toggle]");
    sidebar?.classList.remove("is-open");
    $("[data-sidebar-overlay]")?.classList.remove("is-visible");
    toggle?.setAttribute("aria-expanded", "false");
    toggle?.setAttribute("aria-label", "Open dashboard menu");
}

async function loadOverview() {
    const statKeys = ["totalBooks", "availableBooks", "issuedBooks", "registeredStudents", "overdueBooks"];
    try {
        const summary = await requestJson(`${adminApi}/overview`);
        const values = statKeys.map((key) => {
            const value = Number(summary[key]);
            if (!Number.isSafeInteger(value) || value < 0) {
                throw new Error("The overview API returned incomplete or invalid statistics.");
            }
            return [key, value];
        });
        values.forEach(([key, value]) => {
            const target = $(`[data-stat="${key}"]`);
            if (target) {
                target.textContent = value.toLocaleString();
            }
        });
    } catch (error) {
        statKeys.forEach((key) => {
            const target = $(`[data-stat="${key}"]`);
            if (target) {
                target.textContent = "Unavailable";
            }
        });
        throw error;
    }
}

async function loadBooks() {
    const query = encodeURIComponent($("[data-book-search]")?.value.trim() || "");
    const includeArchived = Boolean($("[data-show-archived]")?.checked);
    const result = await requestJson(`${adminApi}/books?q=${query}&includeArchived=${includeArchived}`);
    state.books = result.books;
    renderBooks();
    populateBookSelect();
}

function renderBooks() {
    const body = $("[data-books-rows]");
    if (!body) {
        return;
    }
    if (state.books.length === 0) {
        emptyRow(body, 6, "No books match your search.");
        return;
    }
    const rows = state.books.map((book) => {
        const tr = document.createElement("tr");
        tr.dataset.bookId = String(book.book_id);
        tr.append(
            titleCell(book.title, book.author),
            cell(book.isbn),
            cell(book.total_copies),
            cell(book.available_copies)
        );
        const statusCell = document.createElement("td");
        statusCell.append(badge(book.book_status));
        tr.append(statusCell);
        const actions = [button("Edit", "edit-book", book.book_id)];
        if (book.book_status === "archived") {
            actions.push(button("Restore", "restore-book", book.book_id));
            actions.push(button("Delete", "delete-book", book.book_id, "table-action table-action-danger"));
        } else {
            actions.push(button("Archive", "archive-book", book.book_id, "table-action table-action-danger"));
        }
        tr.append(actionCell(...actions));
        return tr;
    });
    body.replaceChildren(...rows);
}

function populateBookSelect() {
    const select = $("#issue-book");
    if (!select) {
        return;
    }
    const previous = select.value;
    const options = [new Option("Select an available book", "")];
    state.books
        .filter((book) => book.book_status === "active" && Number(book.available_copies) > 0)
        .forEach((book) => options.push(new Option(
            `${book.title} — ${book.available_copies} available`,
            String(book.book_id)
        )));
    select.replaceChildren(...options);
    if (options.some((option) => option.value === previous)) {
        select.value = previous;
    }
}

function openBookForm(book = null) {
    const form = $("[data-book-form]");
    form.reset();
    form.elements.bookId.value = book ? String(book.book_id) : "";
    form.elements.title.value = book?.title || "";
    form.elements.author.value = book?.author || "";
    form.elements.isbn.value = book?.isbn || "";
    form.elements.publisher.value = book?.publisher || "";
    form.elements.category.value = book?.category || "";
    form.elements.publicationYear.value = book?.publication_year ?? "";
    form.elements.totalCopies.value = book?.total_copies ?? 1;
    $("[data-book-dialog-title]").textContent = book ? "Update book" : "Add a book";
    openDialog("book-dialog");
}

async function loadStudents() {
    const query = encodeURIComponent($("[data-student-search]")?.value.trim() || "");
    const result = await requestJson(`${adminApi}/students?q=${query}`);
    state.students = result.students;
    renderStudents();
    populateStudentSelects();
}

function renderStudents() {
    const body = $("[data-students-rows]");
    if (!body) {
        return;
    }
    if (state.students.length === 0) {
        emptyRow(body, 6, "No students match your search.");
        return;
    }
    body.replaceChildren(...state.students.map((student) => {
        const tr = document.createElement("tr");
        tr.append(
            titleCell(student.full_name, student.email),
            cell(student.usn),
            cell(student.email),
            cell(student.phone_number)
        );
        const statusCell = document.createElement("td");
        statusCell.append(badge(student.account_status));
        tr.append(statusCell, actionCell(
            button("Edit", "edit-student", student.student_id),
            button("Reset Password", "reset-student-password", student.student_id)
        ));
        return tr;
    }));
}

function populateStudentSelects() {
    const issueSelect = $("#issue-student");
    const notificationSelect = $("#notification-student");
    if (issueSelect) {
        issueSelect.replaceChildren(new Option("Select an active student", ""));
        state.students.filter((student) => student.account_status === "active").forEach((student) => {
            issueSelect.add(new Option(`${student.full_name} (${student.usn})`, String(student.student_id)));
        });
    }
    if (notificationSelect) {
        notificationSelect.replaceChildren(new Option("Select a student", ""));
        state.students.forEach((student) => {
            notificationSelect.add(new Option(`${student.full_name} (${student.usn})`, String(student.student_id)));
        });
    }
}

function openStudentForm(student) {
    const form = $("[data-student-form]");
    form.elements.studentId.value = String(student.student_id);
    form.elements.fullName.value = student.full_name;
    form.elements.usn.value = student.usn;
    form.elements.email.value = student.email;
    form.elements.phoneNumber.value = student.phone_number;
    form.elements.accountStatus.value = student.account_status;
    openDialog("student-dialog");
}

function openStudentPasswordReset(student) {
    const form = $("[data-student-password-reset-form]");
    form.reset();
    form.elements.studentId.value = String(student.student_id);
    openDialog("student-password-reset-dialog");
}

async function loadIssues() {
    const query = encodeURIComponent($("[data-issue-search]")?.value.trim() || "");
    const [issuesResult] = await Promise.all([
        requestJson(`${adminApi}/issues?q=${query}`),
        loadBooks(),
        loadStudents()
    ]);
    state.issues = issuesResult.issues;
    renderIssues();
    populateIssueSelect();
}

function renderIssues() {
    const body = $("[data-issues-rows]");
    if (!body) {
        return;
    }
    if (state.issues.length === 0) {
        emptyRow(body, 5, "No issue records found.");
        return;
    }
    body.replaceChildren(...state.issues.map((issue) => {
        const tr = document.createElement("tr");
        tr.append(
            titleCell(issue.book_title, `${issue.student_name} · ${issue.usn}`),
            cell(formatDate(issue.issue_date)),
            cell(formatDate(issue.due_date))
        );
        const statusCell = document.createElement("td");
        statusCell.append(badge(Number(issue.days_overdue) > 0 ? "overdue" : issue.issue_status));
        tr.append(statusCell);
        const actions = issue.issue_status === "issued"
            ? [button("Return", "return-book", issue.issue_record_id)]
            : [textElement("span", formatDate(issue.return_date), "cell-date")];
        tr.append(actionCell(...actions));
        return tr;
    }));
}

function populateIssueSelect() {
    const select = $("#notification-issue");
    if (!select) {
        return;
    }
    select.replaceChildren(new Option("No issue selected", ""));
    state.issues.forEach((issue) => {
        select.add(new Option(
            `#${issue.issue_record_id} · ${issue.book_title} · ${issue.student_name}`,
            String(issue.issue_record_id)
        ));
    });
}

async function loadFines() {
    const result = await requestJson(`${adminApi}/fines`);
    state.fines = result.fines;
    renderFines();
}

async function loadFineRateSettings() {
    const result = await requestJson(`${adminApi}/settings/fine-rate`);
    const input = $("#daily-fine-rate");
    const display = $("[data-daily-rate-display]");
    const rate = result.dailyRate;
    const configured = rate !== "" && rate !== null && rate !== undefined;
    input.value = configured ? String(rate) : "";
    display.textContent = configured ? `${formatMoney(rate)} per overdue day` : "Not configured";
}

function renderFines() {
    const body = $("[data-fines-rows]");
    if (!body) {
        return;
    }
    if (state.fines.length === 0) {
        emptyRow(body, 7, "There are no fine records yet.");
        return;
    }
    body.replaceChildren(...state.fines.map((fine) => {
        const tr = document.createElement("tr");
        tr.append(
            titleCell(fine.student_name, fine.book_title),
            cell(fine.days_overdue),
            cell(formatMoney(fine.fine_amount)),
            cell(formatMoney(fine.paid_amount)),
            cell(formatMoney(fine.balance))
        );
        const statusCell = document.createElement("td");
        statusCell.append(badge(fine.payment_status));
        tr.append(statusCell);
        const actions = [
            button("History", "fine-history", fine.fine_id)
        ];
        if (Number(fine.balance) > 0) {
            actions.push(button("Record payment", "record-payment", fine.fine_id));
        }
        tr.append(actionCell(...actions));
        return tr;
    }));
}

function openPaymentDialog(fine) {
    const form = $("[data-payment-form]");
    form.reset();
    form.elements.fineId.value = String(fine.fine_id);
    form.elements.amount.max = String(fine.balance);
    $("[data-payment-balance]").textContent = `Outstanding balance: ${formatMoney(fine.balance)}`;
    openDialog("payment-dialog");
}

function openPaymentHistory(fine) {
    const body = $("[data-payment-history]");
    if (!fine.payments || fine.payments.length === 0) {
        emptyRow(body, 5, "No individual ledger payments are recorded for this fine.");
    } else {
        body.replaceChildren(...fine.payments.map((payment) => {
            const tr = document.createElement("tr");
            tr.append(
                cell(payment.payment_id),
                cell(payment.fine_id),
                cell(formatMoney(payment.amount_paid)),
                cell(formatDate(payment.payment_date)),
                cell(payment.payment_method)
            );
            return tr;
        }));
    }
    openDialog("history-dialog");
}

async function loadNotifications() {
    const status = encodeURIComponent($("[data-notification-filter]")?.value || "");
    const result = await requestJson(`${adminApi}/notifications?status=${status}`);
    state.notifications = result.notifications;
    const banner = $("[data-smtp-status]");
    if (banner) {
        const title = banner.querySelector("strong");
        const text = banner.querySelector("small");
        if (title && typeof result.deliveryEnabled === "boolean") {
            title.textContent = result.deliveryEnabled
                ? "Automatic email delivery is enabled."
                : "Automatic email delivery is disabled.";
        }
        if (text) {
            text.textContent = result.deliveryMessage || "";
        }
    }
    renderNotifications();
}

function renderNotifications() {
    const body = $("[data-notifications-rows]");
    if (!body) {
        return;
    }
    if (state.notifications.length === 0) {
        emptyRow(body, 5, "No notifications match this status.");
        return;
    }
    body.replaceChildren(...state.notifications.map((notification) => {
        const tr = document.createElement("tr");
        tr.append(
            titleCell(notification.subject, notification.recipient_email),
            cell(String(notification.notification_type).replaceAll("_", " ")),
            cell(formatDate(notification.scheduled_at))
        );
        const statusCell = document.createElement("td");
        statusCell.append(badge(notification.delivery_status));
        tr.append(statusCell);
        const actions = [button("View", "view-notification", notification.notification_id)];
        if (notification.delivery_status === "failed") {
            actions.push(button("Queue", "requeue-notification", notification.notification_id));
        }
        tr.append(actionCell(...actions));
        return tr;
    }));
}

async function loadProfile() {
    const profile = await requestJson(`${adminApi}/profile`);
    state.admin = profile;
    $("#admin-full-name").value = profile.full_name;
    $("#admin-username").value = profile.username;
    $("#admin-email").value = profile.email;
    updateAdminName(profile.full_name);
}

function updateAdminName(name) {
    $$("[data-display-name]").forEach((element) => {
        element.textContent = name;
    });
    $$("[data-sidebar-name]").forEach((element) => {
        element.textContent = name;
    });
    const initials = String(name || "Admin")
        .trim()
        .split(/\s+/)
        .slice(0, 2)
        .map((part) => part.charAt(0).toUpperCase())
        .join("");
    $$("[data-avatar-initials]").forEach((element) => {
        element.textContent = initials || "AD";
    });
}

async function checkSession() {
    const session = await requestJson("/api/auth/session");
    if (session.role !== "admin") {
        window.location.replace("/");
        throw new Error("Administrator access is required.");
    }
    updateAdminName(session.displayName);
}

function showNotificationDetails(notification) {
    const dialog = $("#notification-detail-dialog");
    $("[data-notification-detail-subject]").textContent = notification.subject;
    $("[data-notification-detail-meta]").textContent =
        `${notification.recipient_email} · ${String(notification.delivery_status).replaceAll("_", " ")} · `
        + `${notification.attempt_count} attempt(s)`;
    $("[data-notification-detail-body]").textContent = notification.body;
    const sendButton = $("[data-send-notification]");
    sendButton.hidden = notification.delivery_status !== "pending";
    sendButton.disabled = false;
    sendButton.dataset.notificationId = String(notification.notification_id);
    if (!dialog.open) {
        openDialog("notification-detail-dialog");
    }
}

async function handleSendNotification() {
    const sendButton = $("[data-send-notification]");
    const notificationId = sendButton.dataset.notificationId;
    const notification = state.notifications.find(
        (item) => String(item.notification_id) === notificationId
    );
    if (!notification || notification.delivery_status !== "pending") {
        sendButton.hidden = true;
        return;
    }
    if (!window.confirm(`Send the pending notification "${notification.subject}" to ${notification.recipient_email}?`)) {
        return;
    }

    sendButton.disabled = true;
    let message;
    let isError = false;
    try {
        const result = await requestJson(
            `${adminApi}/notifications/${encodeURIComponent(notificationId)}/send`,
            { method: "POST", body: "{}" }
        );
        message = result.message || "The selected notification was sent.";
    } catch (error) {
        message = error.message;
        isError = true;
    }

    try {
        await loadNotifications();
        const updatedNotification = state.notifications.find(
            (item) => String(item.notification_id) === notificationId
        );
        if (updatedNotification) {
            showNotificationDetails(updatedNotification);
        }
    } catch (error) {
        message = error.message;
        isError = true;
    }
    sendButton.disabled = false;
    showAlert(message, isError);
}

function setFormMessage(form, message, isError = false) {
    let feedback = form.querySelector("[data-form-feedback]");
    if (!feedback) {
        feedback = document.createElement("p");
        feedback.className = "form-feedback";
        feedback.dataset.formFeedback = "";
        feedback.setAttribute("role", "status");
        form.append(feedback);
    }
    feedback.textContent = message;
    feedback.classList.toggle("is-error", isError);
}

function clearFormMessage(form) {
    const feedback = form.querySelector("[data-form-feedback]");
    if (feedback) {
        feedback.textContent = "";
        feedback.classList.remove("is-error");
    }
}

async function submitDialogForm(form, path, method, payload, successMessage, afterSuccess) {
    clearFormMessage(form);
    const submit = form.querySelector("button[type='submit']");
    if (submit) {
        submit.disabled = true;
    }
    try {
        await requestJson(path, { method, body: JSON.stringify(payload) });
        form.closest("dialog")?.close();
        showAlert(successMessage);
        if (afterSuccess) {
            await afterSuccess();
        }
    } catch (error) {
        setFormMessage(form, error.message, true);
    } finally {
        if (submit) {
            submit.disabled = false;
        }
    }
}

async function handleBookSubmit(event) {
    event.preventDefault();
    const form = event.currentTarget;
    const values = new FormData(form);
    const bookId = String(values.get("bookId") || "");
    const year = String(values.get("publicationYear") || "");
    const payload = {
        title: values.get("title"),
        author: values.get("author"),
        isbn: values.get("isbn"),
        publisher: values.get("publisher"),
        category: values.get("category"),
        publicationYear: year ? Number(year) : null,
        totalCopies: Number(values.get("totalCopies"))
    };
    await submitDialogForm(
        form,
        bookId ? `${adminApi}/books/${encodeURIComponent(bookId)}` : `${adminApi}/books`,
        bookId ? "PUT" : "POST",
        payload,
        bookId ? "Book details updated." : "Book added to the catalogue.",
        async () => {
            await Promise.all([loadBooks(), loadOverview()]);
        }
    );
}

async function handleStudentSubmit(event) {
    event.preventDefault();
    const form = event.currentTarget;
    const values = new FormData(form);
    const studentId = String(values.get("studentId"));
    await submitDialogForm(
        form,
        `${adminApi}/students/${encodeURIComponent(studentId)}`,
        "PUT",
        {
            fullName: values.get("fullName"),
            usn: values.get("usn"),
            email: values.get("email"),
            phoneNumber: values.get("phoneNumber"),
            accountStatus: values.get("accountStatus")
        },
        "Student account updated.",
        async () => {
            await Promise.all([loadStudents(), loadOverview()]);
        }
    );
}

async function handleStudentPasswordResetSubmit(event) {
    event.preventDefault();
    const form = event.currentTarget;
    const submit = form.querySelector("button[type='submit']");
    const newPassword = form.elements.newPassword.value;
    const confirmation = form.elements.confirmNewPassword.value;
    if (newPassword !== confirmation) {
        setFormMessage(form, "The new password and confirmation do not match.", true);
        return;
    }

    submit.disabled = true;
    try {
        const studentId = encodeURIComponent(form.elements.studentId.value);
        const result = await requestJson(`${adminApi}/students/${studentId}/reset-password`, {
            method: "POST",
            body: JSON.stringify({ newPassword, confirmNewPassword: confirmation })
        });
        closeDialog(submit);
        form.reset();
        showAlert(result.message || "Student password reset successfully.");
    } catch (error) {
        setFormMessage(form, error.message, true);
    } finally {
        submit.disabled = false;
        form.elements.newPassword.value = "";
        form.elements.confirmNewPassword.value = "";
    }
}

async function handleStudentCreateSubmit(event) {
    event.preventDefault();
    const form = event.currentTarget;
    await submitDialogForm(
        form,
        `${adminApi}/students`,
        "POST",
        {
            fullName: form.elements.fullName.value,
            usn: form.elements.usn.value,
            email: form.elements.email.value,
            phoneNumber: form.elements.phoneNumber.value,
            password: form.elements.password.value
        },
        "Student account created successfully.",
        async () => {
            form.reset();
            const search = $("[data-student-search]");
            if (search) {
                search.value = "";
            }
            try {
                await loadStudents();
            } catch (error) {
                showAlert(`Student registered, but the list could not be refreshed: ${error.message}`, true);
            }
        }
    );
}

async function handleIssueSubmit(event) {
    event.preventDefault();
    const form = event.currentTarget;
    const payload = {
        studentId: Number(form.elements.studentId.value),
        bookId: Number(form.elements.bookId.value),
        dueDate: form.elements.dueDate.value
    };
    const submit = form.querySelector("button[type='submit']");
    submit.disabled = true;
    try {
        const result = await requestJson(`${adminApi}/issues`, {
            method: "POST",
            body: JSON.stringify(payload)
        });
        form.reset();
        showAlert(`Book issued. Issue record #${result.issueId} created.`);
        await Promise.all([loadIssues(), loadOverview()]);
    } catch (error) {
        showAlert(error.message, true);
    } finally {
        submit.disabled = false;
    }
}

async function handlePaymentSubmit(event) {
    event.preventDefault();
    const form = event.currentTarget;
    const fineId = form.elements.fineId.value;
    await submitDialogForm(
        form,
        `${adminApi}/fines/${encodeURIComponent(fineId)}/payments`,
        "POST",
        {
            amount: Number(form.elements.amount.value),
            paymentMethod: form.elements.paymentMethod.value
        },
        "Payment recorded and fine balance updated.",
        loadFines
    );
}

async function handleNotificationSubmit(event) {
    event.preventDefault();
    const form = event.currentTarget;
    const issueValue = $("#notification-issue").value;
    const submit = form.querySelector("button[type='submit']");
    submit.disabled = true;
    try {
        const result = await requestJson(`${adminApi}/notifications`, {
            method: "POST",
            body: JSON.stringify({
                studentId: Number($("#notification-student").value),
                issueId: issueValue ? Number(issueValue) : null,
                notificationType: $("#notification-type").value,
                subject: $("#notification-subject").value,
                body: $("#notification-body").value
            })
        });
        form.reset();
        showAlert(result.message);
        await loadNotifications();
    } catch (error) {
        showAlert(error.message, true);
    } finally {
        submit.disabled = false;
    }
}

async function handleProfileSubmit(event) {
    event.preventDefault();
    const form = event.currentTarget;
    const submit = form.querySelector("button[type='submit']");
    submit.disabled = true;
    try {
        const result = await requestJson(`${adminApi}/profile`, {
            method: "PUT",
            body: JSON.stringify({
                fullName: $("#admin-full-name").value,
                username: $("#admin-username").value,
                email: $("#admin-email").value
            })
        });
        showAlert(result.message);
        updateAdminName($("#admin-full-name").value.trim());
    } catch (error) {
        showAlert(error.message, true);
    } finally {
        submit.disabled = false;
    }
}

async function handleFineRateSubmit(event) {
    event.preventDefault();
    const form = event.currentTarget;
    const submit = form.querySelector("button[type='submit']");
    submit.disabled = true;
    try {
        const result = await requestJson(`${adminApi}/settings/fine-rate`, {
            method: "PUT",
            body: JSON.stringify({ dailyRate: Number($("#daily-fine-rate").value) })
        });
        const display = $("[data-daily-rate-display]");
        display.textContent = `${formatMoney(result.dailyRate)} per overdue day`;
        showAlert(result.message);
    } catch (error) {
        showAlert(error.message, true);
    } finally {
        submit.disabled = false;
    }
}

async function handleLogout() {
    try {
        const response = await fetch("/api/auth/logout", {
            method: "POST",
            headers: { "Accept": "application/json" },
            credentials: "same-origin",
            cache: "no-store"
        });
        if (!response.ok) {
            throw new Error("Could not sign out. Please try again.");
        }
        window.location.replace("/login/");
    } catch (error) {
        showAlert(error.message, true);
    }
}

async function handleTableAction(event) {
    const control = event.target.closest("[data-row-action]");
    if (!control) {
        return;
    }
    const action = control.dataset.rowAction;
    const id = control.dataset.recordId;
    try {
        if (action === "edit-book") {
            openBookForm(state.books.find((book) => String(book.book_id) === id));
        } else if (action === "archive-book") {
            if (!window.confirm("Archive this book? It will disappear from normal searches, and its issue history will be preserved.")) {
                return;
            }
            await requestJson(`${adminApi}/books/${encodeURIComponent(id)}`, { method: "DELETE" });
            showAlert("Book archived. Previous issue and return records were preserved.");
            await Promise.all([loadBooks(), loadOverview()]);
        } else if (action === "restore-book") {
            await requestJson(`${adminApi}/books/${encodeURIComponent(id)}/restore`, { method: "POST" });
            showAlert("Book restored to the active catalogue.");
            await Promise.all([loadBooks(), loadOverview()]);
        } else if (action === "delete-book") {
            if (!window.confirm("Permanently delete this archived book only if it has no issue history?")) {
                return;
            }
            await requestJson(`${adminApi}/books/${encodeURIComponent(id)}?permanent=true`, { method: "DELETE" });
            showAlert("Archived book permanently deleted.");
            await Promise.all([loadBooks(), loadOverview()]);
        } else if (action === "edit-student") {
            openStudentForm(state.students.find((student) => String(student.student_id) === id));
        } else if (action === "reset-student-password") {
            openStudentPasswordReset(state.students.find((student) => String(student.student_id) === id));
        } else if (action === "return-book") {
            if (!window.confirm("Record this book as returned today?")) {
                return;
            }
            const result = await requestJson(`${adminApi}/issues/${encodeURIComponent(id)}/return`, {
                method: "POST",
                body: "{}"
            });
            showAlert(result.overdueDays > 0
                ? `Return recorded; ${result.overdueDays} overdue day(s), fine ${formatMoney(result.fineAmount)} created.`
                : "Return recorded. No overdue fine was due.");
            await Promise.all([loadIssues(), loadOverview(), loadFines()]);
        } else if (action === "record-payment") {
            openPaymentDialog(state.fines.find((fine) => String(fine.fine_id) === id));
        } else if (action === "fine-history") {
            openPaymentHistory(state.fines.find((fine) => String(fine.fine_id) === id));
        } else if (action === "view-notification") {
            showNotificationDetails(state.notifications.find((item) => String(item.notification_id) === id));
        } else if (action === "requeue-notification") {
            await requestJson(`${adminApi}/notifications/${encodeURIComponent(id)}/requeue`, { method: "POST" });
            showAlert("Notification returned to Pending. Automatic delivery follows the EMAIL_DELIVERY_ENABLED setting.");
            await loadNotifications();
        }
    } catch (error) {
        showAlert(error.message, true);
    }
}

function bindEvents() {
    $$("[data-section-link]").forEach((link) => {
        link.addEventListener("click", () => showSection(link.dataset.sectionLink));
    });
    $$("[data-go-section]").forEach((buttonElement) => {
        buttonElement.addEventListener("click", () => showSection(buttonElement.dataset.goSection));
    });
    $$("[data-open-book]").forEach((buttonElement) => {
        buttonElement.addEventListener("click", () => openBookForm());
    });
    $("[data-open-student]")?.addEventListener("click", () => {
        const form = $("[data-student-create-form]");
        form.reset();
        openDialog("student-create-dialog");
    });
    $$("[data-close-dialog]").forEach((buttonElement) => {
        buttonElement.addEventListener("click", () => closeDialog(buttonElement));
    });
    $$("[data-logout]").forEach((buttonElement) => {
        buttonElement.addEventListener("click", handleLogout);
    });

    const toggle = $("[data-sidebar-toggle]");
    toggle?.addEventListener("click", () => {
        const opened = $("#admin-sidebar").classList.toggle("is-open");
        $("[data-sidebar-overlay]").classList.toggle("is-visible", opened);
        toggle.setAttribute("aria-expanded", String(opened));
        toggle.setAttribute("aria-label", opened ? "Close dashboard menu" : "Open dashboard menu");
    });
    $("[data-sidebar-overlay]")?.addEventListener("click", closeSidebar);

    $("[data-book-form]")?.addEventListener("submit", handleBookSubmit);
    $("[data-student-form]")?.addEventListener("submit", handleStudentSubmit);
    $("[data-student-password-reset-form]")?.addEventListener("submit", handleStudentPasswordResetSubmit);
    $("[data-student-create-form]")?.addEventListener("submit", handleStudentCreateSubmit);
    $("[data-issue-form]")?.addEventListener("submit", handleIssueSubmit);
    $("[data-payment-form]")?.addEventListener("submit", handlePaymentSubmit);
    $("[data-notification-form]")?.addEventListener("submit", handleNotificationSubmit);
    $("[data-profile-form]")?.addEventListener("submit", handleProfileSubmit);
    $("[data-fine-rate-form]")?.addEventListener("submit", handleFineRateSubmit);

    $("[data-book-search]")?.addEventListener("input", debounce(() => {
        loadBooks().catch((error) => showAlert(error.message, true));
    }));
    $("[data-show-archived]")?.addEventListener("change", () => {
        loadBooks().catch((error) => showAlert(error.message, true));
    });
    $("[data-student-search]")?.addEventListener("input", debounce(() => {
        loadStudents().catch((error) => showAlert(error.message, true));
    }));
    $("[data-issue-search]")?.addEventListener("input", debounce(() => {
        loadIssues().catch((error) => showAlert(error.message, true));
    }));
    $("[data-notification-filter]")?.addEventListener("change", () => {
        loadNotifications().catch((error) => showAlert(error.message, true));
    });
    $("[data-send-notification]")?.addEventListener("click", handleSendNotification);

    ["[data-books-rows]", "[data-students-rows]", "[data-issues-rows]",
        "[data-fines-rows]", "[data-notifications-rows]"].forEach((selector) => {
        $(selector)?.addEventListener("click", handleTableAction);
    });
}

async function initializeDashboard() {
    const today = $("[data-today]");
    if (today) {
        today.textContent = new Date().toLocaleDateString(undefined, {
            weekday: "short", year: "numeric", month: "short", day: "numeric"
        });
    }
    const year = $("[data-current-year]");
    if (year) {
        year.textContent = String(new Date().getFullYear());
    }
    bindEvents();

    try {
        await checkSession();
        await Promise.all([
            loadOverview(),
            loadBooks(),
            loadStudents(),
            loadIssues(),
            loadFines(),
            loadNotifications(),
            loadFineRateSettings(),
            loadProfile()
        ]);
    } catch (error) {
        showAlert(error.message, true);
    }
}

initializeDashboard();
