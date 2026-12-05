const CACHE_NAME = 'our-home-shell-v3';
const APP_ASSETS = ['./index.html'];
const SUPABASE_CDN_PREFIX = 'https://cdn.jsdelivr.net/npm/@supabase/supabase-js@2';

self.addEventListener('install', (event) => {
  event.waitUntil((async () => {
    const cache = await caches.open(CACHE_NAME);
    await cache.addAll(APP_ASSETS);
    // Warm the browser SDK cache on the first online launch; ignore failure so
    // an offline-only first launch can still install the local app shell.
    try {
      const sdkRequest = new Request(SUPABASE_CDN_PREFIX, { mode: 'no-cors' });
      const sdkResponse = await fetch(sdkRequest);
      if (sdkResponse && (sdkResponse.ok || sdkResponse.type === 'opaque')) {
        await cache.put(sdkRequest, sdkResponse.clone());
      }
    } catch (_) {}
    self.skipWaiting();
  })());
});

self.addEventListener('activate', (event) => {
  event.waitUntil((async () => {
    const keys = await caches.keys();
    await Promise.all(keys.filter((key) => key.startsWith('our-home-shell-') && key !== CACHE_NAME).map((key) => caches.delete(key)));
    await self.clients.claim();
  })());
});

self.addEventListener('fetch', (event) => {
  const request = event.request;
  if (request.method !== 'GET') return;
  const url = new URL(request.url);

  // Keep the Supabase browser SDK available after the first successful online load.
  if (request.url.startsWith(SUPABASE_CDN_PREFIX)) {
    event.respondWith((async () => {
      const cache = await caches.open(CACHE_NAME);
      const cached = await cache.match(request);
      if (cached) return cached;
      const response = await fetch(request);
      if (response && (response.ok || response.type === 'opaque')) {
        await cache.put(request, response.clone());
      }
      return response;
    })());
    return;
  }

  if (url.origin === self.location.origin && url.pathname.startsWith('/assets/')) {
    event.respondWith((async () => {
      const cache = await caches.open(CACHE_NAME);
      const cached = await cache.match(request);
      if (cached) return cached;
      const response = await fetch(request);
      if (response && response.ok) cache.put(request, response.clone());
      return response;
    })());
  }
});
