import { randomUUID } from "node:crypto";
import { Buffer } from "node:buffer";
import { createMediaStorage } from "./mediaStorage.js";

if (String(process.env.FYNX_R2_LIVE_SMOKE_TEST || "").trim().toLowerCase() !== "true") {
  console.log("FYNX R2 live smoke test: SKIPPED (feature flag is off)");
} else {
  let stored = null;
  let storage;
  let failure = null;
  try {
    storage = createMediaStorage({
      env: { ...process.env, FYNX_MEDIA_STORAGE_PROVIDER: "r2" }
    });
    if (!storage.isConfigured) throw new Error("R2 configuration is incomplete");
    const payload = Buffer.from("FYNX-R2-live-smoke:" + randomUUID(), "utf8");
    stored = await storage.putMediaObject({ data: payload, mimeType: "image/png" });
    if (stored.storageProvider !== "r2" || !stored.objectKey) {
      throw new Error("R2 upload did not return an R2 object reference");
    }
    const downloaded = await storage.getMediaObjectBytes(stored.objectKey, "r2");
    if (!downloaded || !downloaded.equals(payload)) {
      throw new Error("R2 read-after-write bytes did not match");
    }
    const signedUrl = await storage.createDownloadUrl(stored.objectKey, "r2");
    const parsedUrl = new URL(signedUrl);
    if (parsedUrl.protocol !== "https:" || !parsedUrl.hostname.endsWith(".eu.r2.cloudflarestorage.com")) {
      throw new Error("R2 signed URL did not use the configured EU endpoint");
    }
  } catch (error) {
    failure = error;
  } finally {
    if (stored?.objectKey && storage) {
      try {
        await storage.deleteMediaObject(stored.objectKey, "r2");
      } catch (error) {
        failure ??= error;
        console.error("FYNX R2 live smoke object cleanup: FAILED", String(error?.Code || error?.code || error?.message || "Unknown cleanup error").slice(0, 180));
      }
    }
  }

  if (failure) {
    console.error("FYNX R2 live smoke test: FAILED (non-blocking; Neon remains active)");
    console.error("R2 diagnostic:", String(failure?.name || "Error"), String(failure?.Code || failure?.code || failure?.message || "Unknown R2 error").slice(0, 240));
  } else {
    console.log("FYNX R2 live smoke test: GREEN");
    console.log("EU endpoint authentication, upload, read-after-write, signed URL and object cleanup: PASS");
  }
}
