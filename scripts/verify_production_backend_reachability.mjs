const BASE_URL = (process.env.FYNX_PRODUCTION_BACKEND_URL || "").trim().replace(/\/$/, "");
// Keep certification strict: require an explicitly configured production URL,
// then verify health and all core readiness dependencies without exposing secrets.
const TIMEOUT_MS = 120_000;
const RETRIES = 3;
const RETRY_DELAY_MS = 10_000;
const TESTING_HOSTS = new Set([
  "br-floral-shape-b5mbajl5-fynxapi.compute.c-7.us-east-2.aws.neon.tech",
  "fynx-backend-testing-testing.up.railway.app",
]);

if (!BASE_URL) throw new Error("FYNX_PRODUCTION_BACKEND_URL must be configured for the live production probe.");
if (!BASE_URL.startsWith("https://")) throw new Error(`Production backend URL must use HTTPS: ${BASE_URL}`);
const host = new URL(BASE_URL).hostname.toLowerCase();
if (TESTING_HOSTS.has(host)) throw new Error("A testing backend cannot be used for production reachability certification.");

function sleep(ms) {
  return new Promise(resolve => setTimeout(resolve, ms));
}

async function request(path) {
  let lastError = null;
  for (let attempt = 1; attempt <= RETRIES; attempt += 1) {
    const controller = new AbortController();
    const timer = setTimeout(() => controller.abort(), TIMEOUT_MS);
    try {
      const response = await fetch(`${BASE_URL}${path}`, {
        method: "GET",
        headers: { Accept: "application/json" },
        signal: controller.signal,
      });
      const text = await response.text();
      let body = {};
      try { body = JSON.parse(text); } catch { body = { raw: text.slice(0, 500) }; }
      if (!response.ok) throw new Error(`${path} returned HTTP ${response.status}: ${JSON.stringify(body)}`);
      return body;
    } catch (error) {
      lastError = error;
      if (attempt < RETRIES) await sleep(RETRY_DELAY_MS);
    } finally {
      clearTimeout(timer);
    }
  }
  throw lastError || new Error(`${path} request failed`);
}

const health = await request("/health");
if (health?.ok !== true || health?.service !== "fynx-backend" || health?.database !== "ready") {
  throw new Error(`Production /health is not ready: ${JSON.stringify(health)}`);
}

const ready = await request("/ready");
if (ready?.ok !== true || ready?.service !== "fynx-backend" ||
    ready?.database !== "ready" || ready?.authentication !== "ready" ||
    ready?.mediaStorage !== "ready" || !["postgres", "neon", "r2"].includes(ready?.mediaStorageProvider)) {
  throw new Error(`Production /ready is not ready: ${JSON.stringify(ready)}`);
}

console.log(`GREEN: production backend reachable at ${BASE_URL}; database, authentication and media readiness are confirmed.`);
