import { access } from "node:fs/promises";

// The full-repository verifier cross-checks Android UI contracts as well as
// backend routes. Railway's monorepo service builds only /backend, so those
// Android files are intentionally absent from that build context. Keep the
// full check enabled in CI/full-repository runs and skip only the cross-app
// source verifier in a backend-only deployment context.
const androidSource = new URL("../app/src/main/java/com/fynx/app/ui/FynxMarketplaceSellerCenterPanel.kt", import.meta.url);

try {
  await access(androidSource);
} catch (error) {
  if (error?.code !== "ENOENT") throw error;
  console.log("SKIP: Marketplace Android source verifier is unavailable in this backend-only build context; full-repository CI runs it.");
  process.exit(0);
}

await import("./verify-marketplace-shop-profile.mjs");
