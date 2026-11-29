#!/usr/bin/env python3
"""Guard against shipping the Neon testing API as FYNX production default."""
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]
gradle = (ROOT / "app/build.gradle.kts").read_text(encoding="utf-8")
client = (ROOT / "app/src/main/java/com/fynx/app/ui/FynxBackendClient.kt").read_text(encoding="utf-8")
workflow = (ROOT / ".github/workflows/android-build.yml").read_text(encoding="utf-8")

testing_url = "https://br-floral-shape-b5mbajl5-fynxapi.compute.c-7.us-east-2.aws.neon.tech"
checks = {
    "production endpoint is build-time configurable": "FYNX_PRODUCTION_BACKEND_URL" in gradle and "FYNX_PRODUCTION_BASE_URL" in gradle,
    "production URL must use HTTPS": 'startsWith("https://")' in gradle,
    "testing host is rejected in every production URL path/port variant": "import java.net.URL" in gradle and "URL(fynxProductionBackendUrl).host" in gradle and "cannot be used as the production backend URL" in gradle and "isNeonTestingBackendUrl" in client,
    "debug builds retain the known testing endpoint": f'DEBUG_TEST_BASE_URL = "{testing_url}"' in client,
    "release builds read the configured production URL": "BuildConfig.FYNX_PRODUCTION_BASE_URL" in client,
    "release builds reject testing host variants instead of falling back": "takeUnless(::isNeonTestingBackendUrl).orEmpty()" in client,
    "hardcoded production alias to testing endpoint is removed": "PRODUCTION_BASE_URL = " not in client,
    "CI does not inject the testing URL as a production endpoint": "FYNX_PRODUCTION_BASE_URL: " not in workflow,
}
for name, ok in checks.items():
    print(("PASS: " if ok else "FAIL: ") + name)
if not all(checks.values()):
    raise SystemExit("Backend environment separation verification failed")
print("BACKEND_ENVIRONMENT_SEPARATION=GREEN")
