document.querySelectorAll("[data-auth-form]").forEach((form) => {
    const formElement = form;
    const role = formElement.dataset.role;
    const message = formElement.querySelector("#login-message");
    const submitButton = formElement.querySelector("[data-submit-button]") || formElement.querySelector("button[type='submit']");
    const spinner = formElement.querySelector(".loading-spinner");
    const submitLabel = formElement.querySelector(".submit-label");

    formElement.querySelectorAll("[data-password-toggle]").forEach((toggle) => {
        toggle.addEventListener("click", () => {
            const passwordInput = formElement.querySelector(`#${toggle.getAttribute("aria-controls")}`);
            if (!passwordInput) {
                return;
            }

            const isVisible = passwordInput.type === "text";
            passwordInput.type = isVisible ? "password" : "text";
            toggle.textContent = isVisible ? "Show" : "Hide";
            toggle.setAttribute("aria-pressed", String(!isVisible));
            toggle.setAttribute("aria-label", isVisible ? "Show password" : "Hide password");
        });
    });

    formElement.addEventListener("input", () => {
        if (message) {
            message.textContent = "";
            message.classList.remove("is-success");
        }
    });

    formElement.addEventListener("submit", async (event) => {
        event.preventDefault();
        if (!role || !["admin", "student"].includes(role) || !submitButton || !message) {
            return;
        }

        message.textContent = "";
        message.classList.remove("is-success");
        submitButton.disabled = true;
        if (spinner) {
            spinner.hidden = false;
        }
        if (submitLabel) {
            submitLabel.textContent = "Signing in…";
        }

        let signedIn = false;
        try {
            const response = await fetch(formElement.action, {
                method: "POST",
                headers: {
                    "Accept": "application/json",
                    "Content-Type": "application/x-www-form-urlencoded;charset=UTF-8"
                },
                body: new URLSearchParams(new FormData(formElement)),
                credentials: "same-origin",
                cache: "no-store"
            });
            const result = await response.json();

            if (!response.ok) {
                message.textContent = result.message || "Sign-in failed. Check your account details and try again.";
                return;
            }

            const expectedPath = role === "admin" ? "/admin/dashboard" : "/student/dashboard";
            if (result.redirectUrl !== expectedPath) {
                message.textContent = "The server returned an unexpected sign-in response. Please try again.";
                return;
            }

            signedIn = true;
            message.textContent = "Sign-in successful. Opening your dashboard…";
            message.classList.add("is-success");
            window.setTimeout(() => window.location.assign(expectedPath), 350);
        } catch (error) {
            message.textContent = "Unable to reach the library server. Check your connection and try again.";
        } finally {
            if (!signedIn) {
                submitButton.disabled = false;
                if (spinner) {
                    spinner.hidden = true;
                }
                if (submitLabel) {
                    submitLabel.textContent = role === "admin" ? "Sign in as Admin" : "Sign in as Student";
                }
            }
        }
    });
});

document.querySelectorAll("[data-current-year]").forEach((year) => {
    year.textContent = String(new Date().getFullYear());
});
