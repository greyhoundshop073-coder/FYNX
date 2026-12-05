const VALID_DATABASE_STATES = new Set(["ready", "unavailable", "not-configured"]);
const VALID_MEDIA_PROVIDERS = new Set(["postgres", "neon", "r2"]);

/**
 * Secret-safe readiness snapshot for the core FYNX API.
 * Optional AI, email, payment and call providers remain independently fail-closed.
 */
export function assessFynxBackendReadiness({
  databaseStatus = "not-configured",
  jwtSecretConfigured = false,
  mediaStorageConfigured = false,
  mediaStorageProvider = "unknown"
} = {}) {
  const database = VALID_DATABASE_STATES.has(databaseStatus) ? databaseStatus : "unavailable";
  const providerConfigured = VALID_MEDIA_PROVIDERS.has(mediaStorageProvider);
  const provider = providerConfigured ? mediaStorageProvider : "unknown";
  const checks = {
    database,
    authentication: jwtSecretConfigured === true ? "ready" : "not-configured",
    mediaStorage: mediaStorageConfigured === true ? "ready" : "not-configured",
    mediaStorageProvider: provider
  };
  const ready = checks.database === "ready" &&
    checks.authentication === "ready" &&
    checks.mediaStorage === "ready" && providerConfigured;
  return Object.freeze({ ready, checks: Object.freeze(checks) });
}
