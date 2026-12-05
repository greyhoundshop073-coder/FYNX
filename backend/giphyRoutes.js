const GIPHY_API_BASE = "https://api.giphy.com/v1";
const MAX_LIMIT = 24;
const MAX_OFFSET = 500;
const REQUEST_TIMEOUT_MS = 10_000;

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
    url: mediaUrl,
    previewUrl,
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
    const kind = req.path?.startsWith("/stickers") ? "sticker" : "gif";
    const query = typeof req.query?.q === "string" ? req.query.q.trim().replace(/\\s+/g, " ") : "";
    if (query.length > 80) return res.status(400).json({ error: "search query is too long" });
    const rawOffset = req.query?.offset == null ? 0 : Number(req.query.offset);
    if (!Number.isInteger(rawOffset) || rawOffset < 0 || rawOffset > MAX_OFFSET) return res.status(400).json({ error: "invalid search offset" });
    const rawLimit = req.query?.limit == null ? 24 : Number(req.query.limit);
    if (!Number.isInteger(rawLimit) || rawLimit < 1 || rawLimit > MAX_LIMIT) return res.status(400).json({ error: "invalid result limit" });
    const collection = kind === "sticker" ? "stickers" : "gifs";
    const action = query ? "search" : "trending";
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
      const results = (Array.isArray(payload?.data) ? payload.data : [])
        .map(item => normalizeItem(item, kind))
        .filter(Boolean);
      return res.set("Cache-Control", "private, max-age=60").json({
        results,
        pagination: {
          offset: Number(payload?.pagination?.offset) || rawOffset,
          count: results.length,
          totalCount: Math.min(Number(payload?.pagination?.total_count) || results.length, 10_000)
        },
        attribution: "Powered by GIPHY"
      });
    } catch (error) {
      const timedOut = error?.name === "TimeoutError" || error?.name === "AbortError";
      console.warn("[giphy] provider request unavailable", { timedOut });
      return res.status(503).json({ error: timedOut ? "GIF provider timed out" : "GIF provider is temporarily unavailable", code: "GIPHY_UNAVAILABLE" });
    }
  };
}

export function registerGiphyRoutes({ app, auth, rateLimit }) {
  if (!app || typeof auth !== "function" || typeof rateLimit !== "function") {
    throw new TypeError("GIPHY routes require app, auth and rateLimit");
  }
  const handler = createGiphySearchHandler();
  const limiter = rateLimit("giphy", 60);
  app.get("/api/gifs", limiter, auth, handler);
  app.get("/api/stickers", limiter, auth, handler);
}
