"use strict";

document.documentElement.classList.add("reveal-ready");

const menuToggle = document.querySelector(".menu-toggle");
const navigation = document.querySelector("#primary-navigation");
const navigationLinks = document.querySelectorAll(".site-nav .nav-link");
const yearLabel = document.querySelector("#current-year");

function closeNavigation(returnFocus = false) {
    if (!menuToggle || !navigation) {
        return;
    }

    const wasOpen = menuToggle.getAttribute("aria-expanded") === "true";
    menuToggle.setAttribute("aria-expanded", "false");
    menuToggle.setAttribute("aria-label", "Open navigation menu");
    navigation.classList.remove("is-open");

    if (returnFocus && wasOpen) {
        menuToggle.focus();
    }
}

if (menuToggle && navigation) {
    menuToggle.addEventListener("click", () => {
        const isExpanded = menuToggle.getAttribute("aria-expanded") === "true";
        menuToggle.setAttribute("aria-expanded", String(!isExpanded));
        menuToggle.setAttribute(
            "aria-label",
            isExpanded ? "Open navigation menu" : "Close navigation menu"
        );
        navigation.classList.toggle("is-open", !isExpanded);
    });

    navigation.querySelectorAll('a[href^="#"]').forEach((link) => {
        link.addEventListener("click", () => closeNavigation());
    });

    document.addEventListener("keydown", (event) => {
        if (event.key === "Escape") {
            closeNavigation(true);
        }
    });

    document.addEventListener("click", (event) => {
        if (
            navigation.classList.contains("is-open")
            && !navigation.contains(event.target)
            && !menuToggle.contains(event.target)
        ) {
            closeNavigation();
        }
    });

    window.addEventListener("resize", () => {
        if (window.matchMedia("(min-width: 761px)").matches) {
            closeNavigation();
        }
    });
}

if (yearLabel) {
    yearLabel.textContent = String(new Date().getFullYear());
}

const revealElements = document.querySelectorAll(".reveal");
const sections = document.querySelectorAll(".section-anchor[id]");
const reduceMotion = window.matchMedia("(prefers-reduced-motion: reduce)").matches;

if ("IntersectionObserver" in window && !reduceMotion) {
    const revealObserver = new IntersectionObserver((entries, observer) => {
        entries.forEach((entry) => {
            if (entry.isIntersecting) {
                entry.target.classList.add("is-visible");
                observer.unobserve(entry.target);
            }
        });
    }, { threshold: 0.12 });

    revealElements.forEach((element) => revealObserver.observe(element));

    const sectionObserver = new IntersectionObserver((entries) => {
        entries.forEach((entry) => {
            if (!entry.isIntersecting) {
                return;
            }

            navigationLinks.forEach((link) => {
                const isCurrent = link.hash === `#${entry.target.id}`;
                link.classList.toggle("is-current", isCurrent);
                if (isCurrent) {
                    link.setAttribute("aria-current", "location");
                } else {
                    link.removeAttribute("aria-current");
                }
            });
        });
    }, { rootMargin: "-30% 0px -55% 0px" });

    sections.forEach((section) => sectionObserver.observe(section));
} else {
    revealElements.forEach((element) => element.classList.add("is-visible"));
}
