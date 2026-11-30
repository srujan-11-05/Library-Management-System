const CACHE_PREFIX = "library-management-static-";
// Bump the version when changing the precached app-shell files.
const CACHE_NAME = `${CACHE_PREFIX}v1`;
const PRECACHE_URLS = [
    "/manifest.json",
    "/offline.html",
    "/css/style.css",
    "/css/responsive.css",
    "/css/auth.css",
    "/css/admin-dashboard.css",
    "/css/student-dashboard.css",
    "/css/pwa.css",
    "/js/main.js",
    "/js/auth.js",
    "/js/admin-dashboard.js",
    "/js/student-dashboard.js",
    "/pwa.js",
    "/assets/icons/library-192.png",
    "/assets/icons/library-512.png",
    "/assets/icons/library-maskable-192.png",
    "/assets/icons/library-maskable-512.png"
];
const PRECACHE_PATHS = new Set(PRECACHE_URLS);

self.addEventListener("install", (event) => {
    event.waitUntil(
        caches.open(CACHE_NAME)
            .then((cache) => cache.addAll(PRECACHE_URLS))
            .then(() => self.skipWaiting())
    );
});

self.addEventListener("activate", (event) => {
    event.waitUntil(
        caches.keys()
            .then((cacheNames) => Promise.all(cacheNames
                .filter((cacheName) => cacheName.startsWith(CACHE_PREFIX) && cacheName !== CACHE_NAME)
                .map((cacheName) => caches.delete(cacheName))))
            .then(() => self.clients.claim())
    );
});

self.addEventListener("fetch", (event) => {
    const request = event.request;
    if (request.method !== "GET") {
        return;
    }

    const url = new URL(request.url);
    if (url.origin !== self.location.origin || url.pathname.startsWith("/api/")) {
        return;
    }

    if (request.mode === "navigate") {
        event.respondWith(
            fetch(request).catch(async () => {
                const cache = await caches.open(CACHE_NAME);
                return (await cache.match("/offline.html")) || Response.error();
            })
        );
        return;
    }

    if (!PRECACHE_PATHS.has(url.pathname)) {
        return;
    }

    event.respondWith(
        caches.open(CACHE_NAME).then(async (cache) => {
            const cached = await cache.match(request, { ignoreSearch: true });
            return cached || fetch(request);
        })
    );
});
