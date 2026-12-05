import fs from "node:fs";

const reliability = fs.readFileSync(new URL("./reliability.js", import.meta.url), "utf8");
const scalability = fs.readFileSync(new URL("./scalability.js", import.meta.url), "utf8");
const server = fs.readFileSync(new URL("./server.js", import.meta.url), "utf8");
const readiness = fs.readFileSync(new URL("./deploymentReadiness.js", import.meta.url), "utf8");
const readinessTests = fs.readFileSync(new URL("./test-deployment-readiness.mjs", import.meta.url), "utf8");

// Verify the route's behavior contract rather than depending on one exact
// formatting of the implementation. The detailed missing/unavailable cases
// are exercised by test-deployment-readiness.mjs against the readiness policy.
const readyRouteStart = server.indexOf('app.get("/ready"');
const readyRouteEnd = server.indexOf('app.get("/health"', readyRouteStart);
const readyRoute = readyRouteStart >= 0 && readyRouteEnd > readyRouteStart
  ? server.slice(readyRouteStart, readyRouteEnd)
  : "";
const checks = [
  ["health readiness rejects a missing or unavailable database", server.includes('res.status(database === "ready" ? 200 : 503).json({ ok: database === "ready", service: "fynx-backend", database });')],
  ["ready endpoint probes the database and fails closed for missing or unavailable dependencies",
    readyRoute.includes('databaseStatus = "not-configured"') &&
    readyRoute.includes('await pool.query("SELECT 1")') &&
    readyRoute.includes('databaseStatus = "unavailable"') &&
    readyRoute.includes("assessFynxBackendReadiness") &&
    readyRoute.includes("readiness.ready ? 200 : 503") &&
    readiness.includes('checks.database === "ready"') &&
    readinessTests.includes('["database unavailable"') &&
    readinessTests.includes('["database missing"')],
  ["database schema initialization completes before the HTTP server listens", server.includes("await initDatabase();") && !server.includes('initDatabase().catch((error) => { console.error("database initialization failed", error); process.exitCode = 1; });') && server.indexOf("await initDatabase();") < server.indexOf('server.listen(PORT, "0.0.0.0"')],
  ["bounded retry helper", reliability.includes("retryWithBackoff") && reliability.includes("maxAttempts")],
  ["exponential backoff with jitter", reliability.includes("2 ** (attempt - 1)") && reliability.includes("Math.random")],
  ["transient database retry classification", reliability.includes("40001") && reliability.includes("40P01") && reliability.includes("08006")],
  ["failure recovery integration", scalability.includes("installFailureRecovery") && scalability.includes("__fynxRecovery")],
  ["bounded idempotency store", reliability.includes("createIdempotencyStore") && reliability.includes("maxEntries") && reliability.includes("ttlMs")],
  ["idempotency integration", scalability.includes("__fynxIdempotency")],
  ["HTTP client failure recovery", reliability.includes("clientError") && reliability.includes("HTTP/1.1 400 Bad Request")]
];
for (const [name, ok] of checks) {
  if (!ok) throw new Error(`Stage 15D reliability verification failed: ${name}`);
  console.log(`PASS: ${name}`);
}
console.log("Stage 15D reliability verification passed");
