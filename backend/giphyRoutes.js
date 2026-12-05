const GIPHY_API_BASE = "https://api.giphy.com/v1";
const MAX_LIMIT = 24;
const MAX_OFFSET = 500;
const REQUEST_TIMEOUT_MS = 10_000;
const PROVIDER_HOURLY_BUDGET = Math.min(10_000, Math.max(60, Number(process.env.GIPHY_REQUESTS_PER_HOUR) || 600));
const SEARCH_CACHE_TTL_MS = 30_000;
const MEDIA_SOURCE_CACHE_TTL_MS = 60 * 60 * 1000;
const searchCache = new Map();
const mediaSourceCache = new Map();
let providerWindowStartedAt = Date.now();
let providerRequestCount = 0;

function takeProviderBudget() {
  const now = Date.now();
  if (now - providerWindowStartedAt >= 60 * 60 * 1000) {
    providerWindowStartedAt = now;
    providerRequestCount = 0;
  }
  if (providerRequestCount >= PROVIDER_HOURLY_BUDGET) return false;
  providerRequestCount += 1;
  return true;
}

function normalizeItem(item, kind) {
  const images = item?.images || {};
  const preview = images.fixed_width_small || images.fixed_width || images.preview_gif || images.downsized;
  const original = images.original || images.fixed_width || preview;
  const mediaUrl = original?.url || "";
  const previewUrl = preview?.webp || preview?.url || preview?.url;
  if (!item?.id || !mediaUrl || !previewUrl) return null;
  return {
    id: String(item.id),
    title: String(item.title || (kind === "sticker" ? "GIPHY sticker" : "GIPHY GIF")).slice(0, 160),
    width: Math.min(Number(original?.width) || 0, 4096),
    height: Math.min(Number(original?.height) || 0, 4096),
    source: "GIPHY",
    attribution: "Powered by GIPHY"
  };
}

export function createGiphySearchHandler({ apiKey = () => process.env.GIPHY_API_KEY, fetchImpl = globalThis.fetch } = {}) {
  return async function giphySearch(req, res) {
    const key = typeof apiKey === "function" ? apiKey() : apiKey;
    if (!key || typeof key !== "string" || key.trim().length < 8) {
      return res.status(503).json({ error: "GIF search is not configured", code: "GIPHY_NOT_CONFIGURED" });
    }
    const requestPath = String(req.originalUrl || req.path || "");
    const kind = requestPath.startsWith("/api/stickers") || requestPath.startsWith("/stickers") ? "sticker" : "gif";
    const query = typeof req.query?.q === "string" ? req.query.q.trim().replace(/\s+/g, " ") : "";
    if (query.length > 80) return res.status(400).json({ error: "search query is too long" });
    const rawOffset = req.query?.offset == null ? 0 : Number(req.query.offset);
    if (!Number.isInteger(rawOffset) || rawOffset < 0 || rawOffset > MAX_OFFSET) return res.status(400).json({ error: "invalid search offset" });
    const rawLimit = req.query?.limit == null ? 24 : Number(req.query.limit);
    if (!Number.isInteger(rawLimit) || rawLimit < 1 || rawLimit > MAX_LIMIT) return res.status(400).json({ error: "invalid result limit" });
    const collection = kind === "sticker" ? "stickers" : "gifs";
    const action = query ? "search" : "trending";
    const cacheKey = `${collection}:${action}:${query.toLowerCase()}:${rawOffset}:${rawLimit}`;
    const cached = searchCache.get(cacheKey);
    if (cached && cached.expiresAt > Date.now()) return res.set("Cache-Control", "private, max-age=30").json(cached.value);
    if (searchCache.size >= 500) {
      const firstKey = searchCache.keys().next().value;
      if (firstKey) searchCache.delete(firstKey);
    }
    if (mediaSourceCache.size > 1_000) {
      for (const [mediaId, entry] of mediaSourceCache) if (entry.expiresAt <= Date.now()) mediaSourceCache.delete(mediaId);
    }
    if (!takeProviderBudget()) return res.status(503).json({ error: "GIF provider quota is temporarily exhausted", code: "GIPHY_QUOTA_EXHAUSTED" });
    const params = new URLSearchParams({
      api_key: key.trim(),
      limit: String(rawLimit),
      offset: String(rawOffset),
      rating: "g",
      lang: "en"
    });
    if (query) params.set("q", query);
    try {
      const response = await fetchImpl(`${GIPHY_API_BASE}/${collection}/${action}?${params}`, {
        method: "GET",
        headers: { Accept: "application/json" },
        signal: AbortSignal.timeout(REQUEST_TIMEOUT_MS)
      });
      if (response.status === 429) return res.status(503).json({ error: "GIF provider is busy; try again shortly", code: "GIPHY_RATE_LIMITED" });
      if (!response.ok) {
        console.warn("[giphy] provider request failed", { status: response.status, collection, action });
        return res.status(502).json({ error: "GIF provider request failed", code: "GIPHY_UPSTREAM_ERROR" });
      }
      const payload = await response.json();
      const sourceItems = Array.isArray(payload?.data) ? payload.data : [];
      for (const item of sourceItems) {
        const images = item?.images || {};
        const original = images.original?.url || images.fixed_width?.url || "";
        const previewUrl = images.fixed_width?.url || images.preview_gif?.url || original;
        if (item?.id && original) mediaSourceCache.set(`${collection}:${String(item.id)}`, {
          original,
          preview: previewUrl,
          expiresAt: Date.now() + MEDIA_SOURCE_CACHE_TTL_MS
        });
      }
      const results = sourceItems.map(item => normalizeItem(item, kind)).filter(Boolean);
      const value = {
        results,
        pagination: {
          offset: Number(payload?.pagination?.offset) || rawOffset,
          count: results.length,
          totalCount: Math.min(Number(payload?.pagination?.total_count) || results.length, 10_000)
        },
        attribution: "Powered by GIPHY"
      };
      searchCache.set(cacheKey, { value, expiresAt: Date.now() + SEARCH_CACHE_TTL_MS });
      return res.set("Cache-Control", "private, max-age=30").json(value);
    } catch (error) {
      const timedOut = error?.name === "TimeoutError" || error?.name === "AbortError";
      console.warn("[giphy] provider request unavailable", { timedOut });
      return res.status(503).json({ error: timedOut ? "GIF provider timed out" : "GIF provider is temporarily unavailable", code: "GIPHY_UNAVAILABLE" });
    }
  };
}


export function createGiphyMediaHandler({ apiKey = () => process.env.GIPHY_API_KEY, fetchImpl = globalThis.fetch } = {}) {
  return async function giphyMedia(req, res) {
    const key = typeof apiKey === "function" ? apiKey() : apiKey;
    const id = String(req.params?.id || "");
    if (!key || typeof key !== "string" || key.trim().length < 8) return res.status(503).json({ error: "GIF search is not configured", code: "GIPHY_NOT_CONFIGURED" });
    if (!/^[A-Za-z0-9_-]{1,80}$/.test(id)) return res.status(400).json({ error: "invalid GIPHY media id" });
    const requestPath = String(req.originalUrl || req.path || "");
    const kind = requestPath.startsWith("/api/stickers/media/") ? "sticker" : "gif";
    const collection = kind === "sticker" ? "stickers" : "gifs";
    const preview = req.query?.preview === "1";
    const cacheKey = `${collection}:${id}`;
    try {
      let cached = mediaSourceCache.get(cacheKey);
      if (!cached || cached.expiresAt <= Date.now()) {
        if (!takeProviderBudget()) return res.status(503).json({ error: "GIF provider quota is temporarily exhausted", code: "GIPHY_QUOTA_EXHAUSTED" });
        const lookup = await fetchImpl(`${GIPHY_API_BASE}/${collection}/${encodeURIComponent(id)}?${new URLSearchParams({ api_key: key.trim() })}`, {
          headers: { Accept: "application/json" }, signal: AbortSignal.timeout(REQUEST_TIMEOUT_MS)
        });
        if (!lookup.ok) return res.status(lookup.status === 404 ? 404 : 502).json({ error: "GIF could not be found" });
        const payload = await lookup.json();
        const images = payload?.data?.images || {};
        const original = images.original?.url || "";
        const previewUrl = images.fixed_width?.url || images.preview_gif?.url || original;
        if (!original) return res.status(404).json({ error: "GIF media is unavailable" });
        cached = { original, preview: previewUrl, expiresAt: Date.now() + MEDIA_SOURCE_CACHE_TTL_MS };
        mediaSourceCache.set(cacheKey, cached);
      }
      const source = preview ? cached.preview : cached.original;
      if (!source) return res.status(404).json({ error: "GIF media is unavailable" });
      const parsed = new URL(source);
      if (parsed.protocol !== "https:" || !/(^|\.)giphy\.com$/i.test(parsed.hostname)) return res.status(502).json({ error: "GIF provider returned an invalid media host" });
      const media = await fetchImpl(source, { signal: AbortSignal.timeout(REQUEST_TIMEOUT_MS) });
      if (!media.ok) return res.status(502).json({ error: "GIF media could not be downloaded" });
      const contentType = (media.headers.get("content-type") || "").split(";")[0].toLowerCase();
      if (contentType !== "image/gif" && contentType !== "image/webp") return res.status(502).json({ error: "GIF provider returned unsupported media" });
      const declaredLength = Number(media.headers.get("content-length") || 0);
      if (declaredLength > 12 * 1024 * 1024) return res.status(413).json({ error: "GIF media exceeds the supported size" });
      if (!media.body) return res.status(502).json({ error: "GIF provider returned an empty media response" });
      const reader = media.body.getReader();
      const chunks = [];
      let totalBytes = 0;
      while (true) {
        const { done, value } = await reader.read();
        if (done) break;
        totalBytes += value.byteLength;
        if (totalBytes > 12 * 1024 * 1024) {
          await reader.cancel().catch(() => {});
          return res.status(413).json({ error: "GIF media exceeds the supported size" });
        }
        chunks.push(Buffer.from(value));
      }
      const bytes = Buffer.concat(chunks);
      if (!bytes.length) return res.status(502).json({ error: "GIF provider returned empty media" });
      res.set("Content-Type", contentType);
      res.set("Content-Length", String(bytes.length));
      res.set("Cache-Control", "private, max-age=3600");
      res.set("X-Content-Type-Options", "nosniff");
      return res.status(200).send(bytes);
    } catch (error) {
      console.warn("[giphy] media proxy unavailable", { timeout: error?.name === "TimeoutError" });
      return res.status(503).json({ error: "GIF media is temporarily unavailable" });
    }
  };
}

export function registerGiphyRoutes({ app, auth, rateLimit }) {
  if (!app || typeof auth !== "function" || typeof rateLimit !== "function") {
    throw new TypeError("GIPHY routes require app, auth and rateLimit");
  }
  const handler = createGiphySearchHandler();
  const mediaHandler = createGiphyMediaHandler();
  const searchLimiter = rateLimit("giphy-search", 30);
  const mediaLimiter = rateLimit("giphy-media", 120);
  app.get("/api/gifs", searchLimiter, auth, handler);
  app.get("/api/stickers", searchLimiter, auth, handler);
  app.get("/api/gifs/media/:id", mediaLimiter, auth, mediaHandler);
  app.get("/api/stickers/media/:id", mediaLimiter, auth, mediaHandler);
}
