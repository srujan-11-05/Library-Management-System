const dashboardRole = document.body.dataset.dashboardRole;
const displayName = document.querySelector("[data-display-name]");
const dashboardMessage = document.querySelector("[data-dashboard-message]");
const logoutButton = document.querySelector("[data-logout]");

async function loadCurrentUser() {
    if (!["admin", "student"].includes(dashboardRole)) {
        window.location.replace("/");
        return;
    }

    try {
        const response = await fetch("/api/auth/session", {
            headers: { "Accept": "application/json" },
            credentials: "same-origin",
            cache: "no-store"
        });

        if (response.status === 401) {
            window.location.replace(`/login/${dashboardRole}.html`);
            return;
        }
        if (!response.ok) {
            throw new Error("The current session could not be checked.");
        }

        const user = await response.json();
        if (user.role !== dashboardRole) {
            window.location.replace("/");
            return;
        }
        if (displayName) {
            displayName.textContent = user.displayName;
        }
    } catch (error) {
        if (dashboardMessage) {
            dashboardMessage.textContent = "We could not verify your session. Refresh the page or sign in again.";
            dashboardMessage.hidden = false;
        }
    }
}

if (logoutButton) {
    logoutButton.addEventListener("click", async () => {
        logoutButton.disabled = true;
        try {
            const response = await fetch("/api/auth/logout", {
                method: "POST",
                headers: { "Accept": "application/json" },
                credentials: "same-origin",
                cache: "no-store"
            });
            if (!response.ok) {
                throw new Error("The session could not be closed.");
            }
            window.location.replace("/login/");
        } catch (error) {
            if (dashboardMessage) {
                dashboardMessage.textContent = "Unable to sign out right now. Please try again.";
                dashboardMessage.hidden = false;
            }
            logoutButton.disabled = false;
        }
    });
}

loadCurrentUser();
