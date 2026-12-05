import assert from "node:assert/strict";
import { createGiphySearchHandler, createGiphyMediaHandler, registerGiphyRoutes } from "./giphyRoutes.js";

function responseRecorder() {
  return {
    statusCode: 200,
    headers: {},
    body: null,
    status(code) { this.statusCode = code; return this; },
    set(name, value) { this.headers[name.toLowerCase()] = value; return this; },
    json(value) { this.body = value; return this; },
    send(value) { this.body = value; return this; }
  };
}

let requestedUrl = "";
const searchHandler = createGiphySearchHandler({
  apiKey: "test-secret-key",
  fetchImpl: async (url) => {
    requestedUrl = String(url);
    return new Response(JSON.stringify({
      data: [{ id: "proxy_123", title: "Test GIF", images: { original: { url: "https://media.giphy.com/media/proxy_123/giphy.gif", width: "320", height: "240" }, fixed_width: { url: "https://media.giphy.com/media/proxy_123/200w.gif" } } }],
      pagination: { offset: 0, total_count: 1 }
    }), { status: 200, headers: { "content-type": "application/json" } });
  }
});
const searchResponse = responseRecorder();
await searchHandler({ path: "/gifs", query: { q: "hello", limit: "24", offset: "0" } }, searchResponse);
assert.equal(searchResponse.statusCode, 200);
assert.equal(searchResponse.body.results[0].id, "proxy_123");
assert.equal(searchResponse.body.results[0].source, "GIPHY");
assert.match(requestedUrl, /api_key=test-secret-key/);
assert.doesNotMatch(JSON.stringify(searchResponse.body), /test-secret-key/);

const trendingResponse = responseRecorder();
await searchHandler({ path: "/gifs", query: { limit: "24", offset: "0" } }, trendingResponse);
assert.equal(trendingResponse.statusCode, 200);
assert.match(requestedUrl, /\/gifs\/trending/);

const invalidResponse = responseRecorder();
await searchHandler({ path: "/gifs", query: { q: "x".repeat(81) } }, invalidResponse);
assert.equal(invalidResponse.statusCode, 400);

const stickerResponse = responseRecorder();
await searchHandler({ path: "/api/stickers", originalUrl: "/api/stickers?q=celebrate", query: { q: "celebrate", limit: "12", offset: "0" } }, stickerResponse);
assert.equal(stickerResponse.statusCode, 200);
assert.match(requestedUrl, /\/stickers\/search/);

const missingKey = responseRecorder();
await createGiphySearchHandler({ apiKey: "" })({ path: "/gifs", query: {} }, missingKey);
assert.equal(missingKey.statusCode, 503);
assert.equal(missingKey.body.code, "GIPHY_NOT_CONFIGURED");

const mediaHandler = createGiphyMediaHandler({
  apiKey: "test-secret-key",
  fetchImpl: async (url) => {
    if (String(url).includes("/gifs/proxy_123?")) {
      return new Response(JSON.stringify({ data: { images: { original: { url: "https://media.giphy.com/media/proxy_123/giphy.gif" } } } }), { status: 200 });
    }
    return new Response(new Uint8Array([71, 73, 70, 56, 57, 97]), { status: 200, headers: { "content-type": "image/gif" } });
  }
});
const mediaResponse = responseRecorder();
await mediaHandler({ params: { id: "proxy_123" }, query: {} }, mediaResponse);
assert.equal(mediaResponse.statusCode, 200);
assert.equal(mediaResponse.headers["content-type"], "image/gif");

let stickerLookupUrl = "";
const stickerMediaHandler = createGiphyMediaHandler({
  apiKey: "test-secret-key",
  fetchImpl: async (url) => {
    const requested = String(url);
    if (requested.includes("/stickers/sticker_proxy_123?")) {
      stickerLookupUrl = requested;
      return new Response(JSON.stringify({ data: { images: { original: { url: "https://media.giphy.com/media/sticker_proxy_123/giphy.webp" }, fixed_width: { url: "https://media.giphy.com/media/sticker_proxy_123/200w.webp" } } } }), { status: 200 });
    }
    return new Response(new Uint8Array([82, 73, 70, 70]), { status: 200, headers: { "content-type": "image/webp" } });
  }
});
const stickerMediaResponse = responseRecorder();
await stickerMediaHandler({ params: { id: "sticker_proxy_123" }, originalUrl: "/api/stickers/media/sticker_proxy_123", query: {} }, stickerMediaResponse);
assert.equal(stickerMediaResponse.statusCode, 200);
assert.equal(stickerMediaResponse.headers["content-type"], "image/webp");
assert.match(stickerLookupUrl, /\/stickers\/sticker_proxy_123\?/);

const invalidMediaId = responseRecorder();
await mediaHandler({ params: { id: "../evil" }, query: {} }, invalidMediaId);
assert.equal(invalidMediaId.statusCode, 400);

const badHost = createGiphyMediaHandler({
  apiKey: "test-secret-key",
  fetchImpl: async (url) => String(url).includes("/gifs/bad_host_123?")
    ? new Response(JSON.stringify({ data: { images: { original: { url: "https://evil.example/tracker.gif" } } } }), { status: 200 })
    : new Response(new Uint8Array([1]), { status: 200, headers: { "content-type": "image/gif" } })
});
const badHostResponse = responseRecorder();
await badHost({ params: { id: "bad_host_123" }, query: {} }, badHostResponse);
assert.equal(badHostResponse.statusCode, 502);

const routes = [];
const app = { get(path, ...handlers) { routes.push({ path, handlers }); } };
const middleware = (_req, _res, next) => next?.();
registerGiphyRoutes({ app, auth: middleware, rateLimit: () => middleware });
assert.deepEqual(routes.map(route => route.path), ["/api/gifs", "/api/stickers", "/api/gifs/media/:id", "/api/stickers/media/:id"]);

console.log("GIPHY routes: authentication wiring, search/trending, input validation, secret handling and media-host allowlist passed.");
