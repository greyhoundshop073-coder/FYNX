import assert from "node:assert/strict";
import { assessFynxBackendReadiness } from "./deploymentReadiness.js";

const healthy = assessFynxBackendReadiness({
  databaseStatus: "ready",
  jwtSecretConfigured: true,
  mediaStorageConfigured: true,
  mediaStorageProvider: "neon"
});
assert.equal(healthy.ready, true);
assert.deepEqual(healthy.checks, {
  database: "ready",
  authentication: "ready",
  mediaStorage: "ready",
  mediaStorageProvider: "neon"
});

for (const [name, input, expected] of [
  ["database unavailable", { databaseStatus: "unavailable", jwtSecretConfigured: true, mediaStorageConfigured: true, mediaStorageProvider: "neon" }, "unavailable"],
  ["database missing", { databaseStatus: "not-configured", jwtSecretConfigured: true, mediaStorageConfigured: true, mediaStorageProvider: "neon" }, "not-configured"]
]) {
  const result = assessFynxBackendReadiness(input);
  assert.equal(result.ready, false, name);
  assert.equal(result.checks.database, expected, name);
}

const noAuth = assessFynxBackendReadiness({ databaseStatus: "ready", mediaStorageConfigured: true, mediaStorageProvider: "postgres" });
assert.equal(noAuth.ready, false);
assert.equal(noAuth.checks.authentication, "not-configured");

const noMedia = assessFynxBackendReadiness({ databaseStatus: "ready", jwtSecretConfigured: true, mediaStorageProvider: "r2" });
assert.equal(noMedia.ready, false);
assert.equal(noMedia.checks.mediaStorage, "not-configured");

const unknownProvider = assessFynxBackendReadiness({
  databaseStatus: "ready", jwtSecretConfigured: true, mediaStorageConfigured: true, mediaStorageProvider: "other"
});
assert.equal(unknownProvider.ready, false);
assert.equal(unknownProvider.checks.mediaStorageProvider, "unknown");

const invalidDatabase = assessFynxBackendReadiness({
  databaseStatus: "connected-but-untrusted", jwtSecretConfigured: true, mediaStorageConfigured: true, mediaStorageProvider: "neon"
});
assert.equal(invalidDatabase.ready, false);
assert.equal(invalidDatabase.checks.database, "unavailable");

const serialized = JSON.stringify(healthy);
for (const marker of ["secret", "password", "key", "token"]) {
  assert.equal(serialized.toLowerCase().includes(marker), false, `readiness output must not expose ${marker}`);
}
assert.equal(serialized.includes("postgres://"), false, "readiness output must not expose a database URL");
console.log("FYNX backend readiness tests GREEN: database, JWT, media provider, unknown states and secret-safe output.");
