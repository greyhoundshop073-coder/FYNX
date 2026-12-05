#!/usr/bin/env python3
"""Guard against shipping any FYNX testing API as the production backend."""
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]
gradle = (ROOT / "app/build.gradle.kts").read_text(encoding="utf-8")
client = (ROOT / "app/src/main/java/com/fynx/app/ui/FynxBackendClient.kt").read_text(encoding="utf-8")
workflow = (ROOT / ".github/workflows/android-build.yml").read_text(encoding="utf-8")

railway_testing_url = "https://fynx-backend-testing-testing.up.railway.app"
neon_testing_host = "br-floral-shape-b5mbajl5-fynxapi.compute.c-7.us-east-2.aws.neon.tech"
checks = {
    "production endpoint is build-time configurable": "FYNX_PRODUCTION_BACKEND_URL" in gradle and "FYNX_PRODUCTION_BASE_URL" in gradle,
    "production URL must use HTTPS": 'startsWith("https://")' in gradle,
    "release builds require an explicit production endpoint": 'require(!isReleaseTask || fynxProductionBackendUrl.isNotBlank())' in gradle,
    "both testing hosts are rejected in production Gradle configuration": neon_testing_host in gradle and "fynx-backend-testing-testing.up.railway.app" in gradle and "A testing backend host cannot be used as the production backend URL" in gradle,
    "debug builds use the active Railway testing endpoint": f'DEBUG_TEST_BASE_URL = "{railway_testing_url}"' in client,
    "release builds read the configured production URL": "BuildConfig.FYNX_PRODUCTION_BASE_URL" in client,
    "release runtime rejects both testing hosts including explicit stored URLs": "isKnownTestingBackendUrl" in client and "takeUnless(::isKnownTestingBackendUrl).orEmpty()" in client,
    "hardcoded production alias to a testing endpoint is removed": "PRODUCTION_BASE_URL = " not in client,
    "CI does not inject a testing URL as a production endpoint": "FYNX_PRODUCTION_BASE_URL: " not in workflow,
}
for name, ok in checks.items():
    print(("PASS: " if ok else "FAIL: ") + name)
if not all(checks.values()):
    raise SystemExit("Backend environment separation verification failed")
print("BACKEND_ENVIRONMENT_SEPARATION=GREEN")
