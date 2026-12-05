import { Buffer } from "node:buffer";
import { getCachedMediaPayload } from "./mediaPayloadCache.js";
import { redirectStoredMedia } from "./mediaStorage.js";
import { queueFynxNotification, notifySocialMentions } from "./notificationPush.js";
import { ensureMarketplaceShopProfileSchema } from "./marketplaceShopProfiles.js";
import { createPlatformAdminRoleResolver } from "./platformAdminRole.js";

export function registerSocialRoutes({ app, pool, auth, findUserByUsername }) {
  const resolvePlatformAdminRole = createPlatformAdminRoleResolver(pool);
  let marketplaceSchemaPromise;
  const ensureMarketplaceSchema = async () => {
    if (!marketplaceSchemaPromise) {
      marketplaceSchemaPromise = pool.query(`
        CREATE TABLE IF NOT EXISTS marketplace_listings (
          id BIGSERIAL PRIMARY KEY,
          seller_id BIGINT NOT NULL REFERENCES users(id) ON DELETE CASCADE,
          store_name TEXT NOT NULL DEFAULT '',
          title TEXT NOT NULL,
          description TEXT NOT NULL DEFAULT '',
          price NUMERIC(14,2) NOT NULL CHECK (price > 0),
          original_price NUMERIC(14,2),
          currency TEXT NOT NULL DEFAULT 'NGN',
          category TEXT NOT NULL,
          condition TEXT NOT NULL DEFAULT 'NEW' CHECK (condition IN ('NEW','USED','REFURBISHED')),
          quantity INTEGER NOT NULL DEFAULT 1 CHECK (quantity >= 0),
          location TEXT NOT NULL DEFAULT '',
          delivery_available BOOLEAN NOT NULL DEFAULT FALSE,
          pickup_available BOOLEAN NOT NULL DEFAULT TRUE,
          delivery_fee NUMERIC(14,2),
          media_ids JSONB NOT NULL DEFAULT '[]'::jsonb,
          active BOOLEAN NOT NULL DEFAULT TRUE,
          created_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
          updated_at TIMESTAMPTZ NOT NULL DEFAULT NOW()
        );
        CREATE INDEX IF NOT EXISTS marketplace_listings_active_idx ON marketplace_listings (active, created_at DESC);
        CREATE INDEX IF NOT EXISTS marketplace_listings_seller_idx ON marketplace_listings (seller_id, active, created_at DESC);
        ALTER TABLE marketplace_listings ADD COLUMN IF NOT EXISTS original_price NUMERIC(14,2);
        CREATE INDEX IF NOT EXISTS marketplace_listings_category_idx ON marketplace_listings (category, active, created_at DESC);
        CREATE TABLE IF NOT EXISTS marketplace_listing_price_history (
          id BIGSERIAL PRIMARY KEY, listing_id BIGINT NOT NULL REFERENCES marketplace_listings(id) ON DELETE CASCADE,
          previous_price NUMERIC(14,2) NOT NULL CHECK (previous_price > 0), current_price NUMERIC(14,2) NOT NULL CHECK (current_price > 0),
          currency TEXT NOT NULL, changed_by BIGINT REFERENCES users(id) ON DELETE SET NULL,
          changed_at TIMESTAMPTZ NOT NULL DEFAULT NOW(), CHECK (previous_price <> current_price)
        );
        CREATE INDEX IF NOT EXISTS marketplace_listing_price_history_listing_idx ON marketplace_listing_price_history (listing_id, changed_at DESC);
        CREATE TABLE IF NOT EXISTS marketplace_product_reviews (
          id UUID PRIMARY KEY, listing_id BIGINT NOT NULL REFERENCES marketplace_listings(id) ON DELETE CASCADE, order_id UUID NOT NULL,
          seller_id BIGINT NOT NULL REFERENCES users(id) ON DELETE CASCADE, buyer_id BIGINT NOT NULL REFERENCES users(id) ON DELETE CASCADE,
          rating INTEGER NOT NULL CHECK (rating BETWEEN 1 AND 5), comment TEXT NOT NULL DEFAULT '', created_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
          UNIQUE (order_id, buyer_id)
        );
        CREATE INDEX IF NOT EXISTS marketplace_product_reviews_listing_idx ON marketplace_product_reviews (listing_id, created_at DESC);
        CREATE TABLE IF NOT EXISTS marketplace_price_watches (
          user_id BIGINT NOT NULL REFERENCES users(id) ON DELETE CASCADE,
          listing_id BIGINT NOT NULL REFERENCES marketplace_listings(id) ON DELETE CASCADE,
          created_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
          PRIMARY KEY (user_id, listing_id)
        );
        CREATE INDEX IF NOT EXISTS marketplace_price_watches_listing_idx ON marketplace_price_watches (listing_id, created_at DESC);
        CREATE TABLE IF NOT EXISTS marketplace_saved_products (
          user_id BIGINT NOT NULL REFERENCES users(id) ON DELETE CASCADE,
          listing_id BIGINT NOT NULL REFERENCES marketplace_listings(id) ON DELETE CASCADE,
          created_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
          PRIMARY KEY (user_id, listing_id)
        );
        CREATE INDEX IF NOT EXISTS marketplace_saved_products_listing_idx ON marketplace_saved_products (listing_id, created_at DESC);
        CREATE TABLE IF NOT EXISTS marketplace_listing_likes (
          user_id BIGINT NOT NULL REFERENCES users(id) ON DELETE CASCADE,
          listing_id BIGINT NOT NULL REFERENCES marketplace_listings(id) ON DELETE CASCADE,
          created_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
          PRIMARY KEY (user_id, listing_id)
        );
        CREATE INDEX IF NOT EXISTS marketplace_listing_likes_listing_idx ON marketplace_listing_likes (listing_id, created_at DESC);
      `).catch((error) => {
        marketplaceSchemaPromise = undefined;
        throw error;
      });
    }
    return marketplaceSchemaPromise;
  };

  const marketplaceMediaTypesProjection = `ARRAY(
    SELECT COALESCE(mm.mime_type, '')
    FROM jsonb_array_elements_text(
      CASE WHEN jsonb_typeof(l.media_ids) = 'array' THEN l.media_ids ELSE '[]'::jsonb END
    ) WITH ORDINALITY AS listing_media(media_id, ord)
    LEFT JOIN message_media mm ON mm.id = CASE WHEN listing_media.media_id ~ '^[0-9]{1,18}$' THEN listing_media.media_id::bigint ELSE NULL END
    ORDER BY listing_media.ord
  ) AS media_types`;

  app.get("/api/users/search", auth, async (req, res) => {
    try {
      const query = typeof req.query?.q === "string" ? req.query.q.trim() : "";
      const mode = req.query?.mode === "phone" ? "phone" : "username";
      if (query.length < 2 || query.length > 80) return res.status(400).json({ error: "search query must be 2-80 characters" });
      if (mode === "phone") {
        const digits = query.replace(/[^0-9]/g, "");
        if (digits.length < 7 || digits.length > 15) return res.status(400).json({ error: "enter a valid phone number with country code" });
        const result = await pool.query(`SELECT id, username, display_name, created_at FROM users WHERE regexp_replace(phone, '[^0-9]', '', 'g') = $1 AND id <> $2 AND NOT EXISTS (SELECT 1 FROM blocks b WHERE (b.blocker_id = $2 AND b.blocked_id = users.id) OR (b.blocker_id = users.id AND b.blocked_id = $2)) LIMIT 5`, [digits, req.user.sub]);
        return res.json({ users: result.rows });
      }
      const normalized = query.replace(/^@+/, "").toLowerCase();
      if (normalized.length < 2 || normalized.length > 32) return res.status(400).json({ error: "username search must be 2-32 characters" });
      const result = await pool.query(`SELECT id, username, display_name, created_at FROM users WHERE (username ILIKE $1 OR display_name ILIKE $2) AND id <> $4 AND NOT EXISTS (SELECT 1 FROM blocks b WHERE (b.blocker_id = $4 AND b.blocked_id = users.id) OR (b.blocker_id = users.id AND b.blocked_id = $4)) ORDER BY CASE WHEN lower(username) = $3 THEN 0 ELSE 1 END, username LIMIT 20`, [`%${normalized}%`, `%${query.toLowerCase()}%`, normalized, req.user.sub]);
      return res.json({ users: result.rows });
    } catch (error) { console.error("user search", error); return res.status(500).json({ error: "user search failed" }); }
  });

  app.get("/api/users/recommendations", auth, async (req, res) => {
    try {
      res.set("Cache-Control", "private, no-store");
      const limit = Math.min(Math.max(Number.parseInt(req.query?.limit, 10) || 30, 1), 30);
      const offset = Math.min(Math.max(Number.parseInt(req.query?.offset, 10) || 0, 0), 10000);
      const result = await pool.query(`
        SELECT u.id,u.username,u.display_name,u.verified
        FROM users u
        LEFT JOIN privacy_settings ps ON ps.user_id=u.id
        WHERE u.id<>$1
          AND COALESCE(ps.profile_visibility,'My friends')='Everyone'
          AND NOT EXISTS (
            SELECT 1 FROM blocks b
            WHERE (b.blocker_id=$1 AND b.blocked_id=u.id)
               OR (b.blocker_id=u.id AND b.blocked_id=$1)
          )
          AND NOT EXISTS (
            SELECT 1 FROM friendships rel
            WHERE ((rel.user_id=$1 AND rel.friend_id=u.id) OR (rel.user_id=u.id AND rel.friend_id=$1))
              AND rel.status IN ('accepted','pending')
          )
          AND NOT EXISTS (
            SELECT 1 FROM social_follows sf
            WHERE sf.follower_id=$1 AND sf.followed_id=u.id
          )
        ORDER BY u.verified DESC,u.created_at DESC
        LIMIT $2 OFFSET $3
      `, [req.user.sub, limit, offset]);
      return res.json({ people: result.rows.map(row => ({
        id: String(row.id),
        username: row.username,
        displayName: row.display_name || "",
        verified: Boolean(row.verified),
        reason: row.verified ? "Verified account" : "Suggested for you"
      })) });
    } catch (error) {
      console.error("people recommendations", error);
      return res.status(500).json({ error: "people recommendations failed" });
    }
  });

  app.get("/api/friends", auth, async (req, res) => {
    try {
      res.set("Cache-Control", "no-store");
      const result = await pool.query(`SELECT u.id, u.username, u.display_name, u.phone, f.created_at FROM friendships f JOIN users u ON u.id = CASE WHEN f.user_id = $1 THEN f.friend_id ELSE f.user_id END WHERE (f.user_id = $1 OR f.friend_id = $1) AND f.status = 'accepted' ORDER BY u.username`, [req.user.sub]);
      return res.json({ friends: result.rows });
    } catch (error) { console.error("friends", error); return res.status(500).json({ error: "friends lookup failed" }); }
  });

  app.get("/api/friends/requests", auth, async (req, res) => {
    try {
      const result = await pool.query(`SELECT f.id, f.status, f.created_at, u.id AS user_id, u.username, u.display_name, CASE WHEN f.friend_id = $1 THEN 'incoming' ELSE 'outgoing' END AS direction FROM friendships f JOIN users u ON u.id = CASE WHEN f.user_id = $1 THEN f.friend_id ELSE f.user_id END WHERE (f.user_id = $1 OR f.friend_id = $1) AND f.status = 'pending' ORDER BY f.created_at DESC`, [req.user.sub]);
      return res.json({ requests: result.rows.map((row) => ({ ...row, status: row.direction })) });
    } catch (error) { console.error("friend requests", error); return res.status(500).json({ error: "friend requests lookup failed" }); }
  });

  app.post("/api/friends/request", auth, async (req, res) => {
    try {
      const username = typeof req.body?.username === "string" ? req.body.username.trim().toLowerCase().replace(/^@+/, "") : "";
      const target = await findUserByUsername(username);
      if (!target) return res.status(404).json({ error: "user not found" });
      if (String(target.id) === String(req.user.sub)) return res.status(400).json({ error: "cannot add yourself" });
      const blocked = await pool.query(`SELECT 1 FROM blocks WHERE (blocker_id = $1 AND blocked_id = $2) OR (blocker_id = $2 AND blocked_id = $1) LIMIT 1`, [req.user.sub, target.id]);
      if (blocked.rowCount) return res.status(403).json({ error: "friend request unavailable" });
      const existing = await pool.query(`SELECT id, user_id, friend_id, status FROM friendships WHERE (user_id = $1 AND friend_id = $2) OR (user_id = $2 AND friend_id = $1) LIMIT 1`, [req.user.sub, target.id]);
      if (existing.rows[0]?.status === "accepted") return res.status(409).json({ error: "already friends" });
      if (existing.rows[0]?.status === "pending") return res.status(409).json({ error: "friend request already pending" });
      const result = await pool.query(`INSERT INTO friendships (user_id, friend_id, status) VALUES ($1, $2, 'pending') RETURNING id, user_id, friend_id, status, created_at`, [req.user.sub, target.id]);
      return res.status(201).json({ request: result.rows[0] });
    } catch (error) { console.error("friend request", error); return res.status(500).json({ error: "friend request failed" }); }
  });

  app.post("/api/friends/requests/:id/accept", auth, async (req, res) => {
    try {
      const result = await pool.query(`UPDATE friendships SET status = 'accepted' WHERE id = $1 AND friend_id = $2 AND status = 'pending' RETURNING id, user_id, friend_id, status, created_at`, [req.params.id, req.user.sub]);
      if (!result.rows[0]) return res.status(404).json({ error: "request not found" });
      return res.json({ request: result.rows[0] });
    } catch (error) { console.error("accept friend", error); return res.status(500).json({ error: "accept failed" }); }
  });

  app.post("/api/friends/requests/:id/reject", auth, async (req, res) => {
    try {
      const result = await pool.query(`DELETE FROM friendships WHERE id = $1 AND friend_id = $2 AND status = 'pending' RETURNING id`, [req.params.id, req.user.sub]);
      if (!result.rows[0]) return res.status(404).json({ error: "request not found" });
      return res.json({ ok: true });
    } catch (error) { console.error("reject friend", error); return res.status(500).json({ error: "reject failed" }); }
  });

  app.delete("/api/friends/requests/:id", auth, async (req, res) => {
    try {
      const result = await pool.query(`DELETE FROM friendships WHERE id = $1 AND user_id = $2 AND status = 'pending' RETURNING id`, [req.params.id, req.user.sub]);
      if (!result.rows[0]) return res.status(404).json({ error: "outgoing request not found" });
      return res.json({ ok: true });
    } catch (error) { console.error("cancel friend request", error); return res.status(500).json({ error: "cancel request failed" }); }
  });

  app.delete("/api/friends/:username", auth, async (req, res) => {
    try {
      const target = await findUserByUsername(req.params.username.trim().toLowerCase().replace(/^@+/, ""));
      if (!target) return res.status(404).json({ error: "user not found" });
      await pool.query(`DELETE FROM friendships WHERE (user_id = $1 AND friend_id = $2) OR (user_id = $2 AND friend_id = $1)`, [req.user.sub, target.id]);
      return res.json({ ok: true });
    } catch (error) { console.error("remove friend", error); return res.status(500).json({ error: "remove friend failed" }); }
  });

  app.get("/api/blocks", auth, async (req, res) => {
    try {
      const result = await pool.query(`SELECT u.id, u.username, u.display_name, b.created_at FROM blocks b JOIN users u ON u.id = b.blocked_id WHERE b.blocker_id = $1 ORDER BY u.username`, [req.user.sub]);
      return res.json({ blocks: result.rows });
    } catch (error) { console.error("blocks", error); return res.status(500).json({ error: "blocks lookup failed" }); }
  });

  app.post("/api/blocks/:username", auth, async (req, res) => {
    try {
      const target = await findUserByUsername(req.params.username.trim().toLowerCase().replace(/^@+/, ""));
      if (!target) return res.status(404).json({ error: "user not found" });
      if (String(target.id) === String(req.user.sub)) return res.status(400).json({ error: "cannot block yourself" });
      await pool.query("INSERT INTO blocks (blocker_id, blocked_id) VALUES ($1, $2) ON CONFLICT DO NOTHING", [req.user.sub, target.id]);
      await pool.query("DELETE FROM friendships WHERE (user_id = $1 AND friend_id = $2) OR (user_id = $2 AND friend_id = $1)", [req.user.sub, target.id]);
      return res.status(201).json({ ok: true });
    } catch (error) { console.error("block", error); return res.status(500).json({ error: "block failed" }); }
  });

  app.delete("/api/blocks/:username", auth, async (req, res) => {
    try {
      const target = await findUserByUsername(req.params.username.trim().toLowerCase().replace(/^@+/, ""));
      if (!target) return res.status(404).json({ error: "user not found" });
      await pool.query("DELETE FROM blocks WHERE blocker_id = $1 AND blocked_id = $2", [req.user.sub, target.id]);
      return res.json({ ok: true });
    } catch (error) { console.error("unblock", error); return res.status(500).json({ error: "unblock failed" }); }
  });

  app.get("/api/marketplace/shops/:username/listing-engagement", auth, async (req, res) => {
    const username = typeof req.params?.username === "string" ? req.params.username.trim().replace(/^@+/, "") : "";
    if (!/^[a-zA-Z0-9_.-]{1,40}$/.test(username)) return res.status(400).json({ error: "invalid seller username" });
    try {
      await ensureMarketplaceSchema();
      const result = await pool.query(`
        SELECT l.id, COUNT(DISTINCT likes.user_id)::INTEGER AS like_count,
               COALESCE(BOOL_OR(likes.user_id = $2), FALSE) AS liked_by_current_user
        FROM marketplace_listings l
        JOIN users seller ON seller.id = l.seller_id
        LEFT JOIN marketplace_listing_likes likes ON likes.listing_id = l.id
        WHERE lower(seller.username) = lower($1)
          AND l.active = TRUE
          AND GREATEST(0, l.quantity - COALESCE(l.reserved_quantity, 0)) > 0
          AND NOT EXISTS (
            SELECT 1 FROM blocks b
            WHERE (b.blocker_id = $2 AND b.blocked_id = l.seller_id)
               OR (b.blocker_id = l.seller_id AND b.blocked_id = $2)
          )
        GROUP BY l.id
      `, [username, req.user.sub]);
      return res.json({ listings: result.rows.map((row) => ({
        listingId: String(row.id), likeCount: Number(row.like_count || 0),
        likedByCurrentUser: Boolean(row.liked_by_current_user)
      })) });
    } catch (error) {
      console.error("marketplace listing engagement", error);
      return res.status(500).json({ error: "product likes could not be loaded" });
    }
  });

  app.post("/api/marketplace/listings/:id/like", auth, async (req, res) => {
    const id = Number(req.params?.id);
    if (!Number.isSafeInteger(id) || id < 1) return res.status(400).json({ error: "invalid listing id" });
    if (typeof req.body?.liked !== "boolean") return res.status(400).json({ error: "liked must be true or false" });
    try {
      await ensureMarketplaceSchema();
      const listing = (await pool.query(
        "SELECT id, seller_id FROM marketplace_listings WHERE id = $1 AND active = TRUE AND GREATEST(0, quantity - COALESCE(reserved_quantity, 0)) > 0 LIMIT 1",
        [id]
      )).rows[0];
      if (!listing) return res.status(404).json({ error: "product is no longer available" });
      const blocked = await pool.query(
        "SELECT 1 FROM blocks WHERE (blocker_id = $1 AND blocked_id = $2) OR (blocker_id = $2 AND blocked_id = $1) LIMIT 1",
        [req.user.sub, listing.seller_id]
      );
      if (blocked.rowCount) return res.status(404).json({ error: "product is unavailable" });
      if (req.body.liked && String(listing.seller_id) === String(req.user.sub)) {
        return res.status(400).json({ error: "you cannot like your own product" });
      }
      if (req.body.liked) {
        await pool.query("INSERT INTO marketplace_listing_likes (user_id, listing_id) VALUES ($1, $2) ON CONFLICT (user_id, listing_id) DO NOTHING", [req.user.sub, id]);
      } else {
        await pool.query("DELETE FROM marketplace_listing_likes WHERE user_id = $1 AND listing_id = $2", [req.user.sub, id]);
      }
      const count = await pool.query(
        "SELECT COUNT(*)::INTEGER AS like_count, COALESCE(BOOL_OR(user_id = $2), FALSE) AS liked_by_current_user FROM marketplace_listing_likes WHERE listing_id = $1",
        [id, req.user.sub]
      );
      return res.json({ listingId: String(id), liked: Boolean(count.rows[0]?.liked_by_current_user), likeCount: Number(count.rows[0]?.like_count || 0) });
    } catch (error) {
      console.error("marketplace listing like", error);
      return res.status(500).json({ error: "product like could not be updated" });
    }
  });

  app.get("/api/marketplace/listings", auth, async (req, res) => {
    try {
      await ensureMarketplaceSchema();
      await ensureMarketplaceShopProfileSchema(pool);
      const q = typeof req.query?.q === "string" ? req.query.q.trim().slice(0, 80) : "";
      const category = typeof req.query?.category === "string" ? req.query.category.trim().slice(0, 40) : "";
      const seller = typeof req.query?.seller === "string" ? req.query.seller.trim().toLowerCase().replace(/^@+/, "") : "";
      const limit = Math.min(60, Math.max(1, Number.parseInt(req.query?.limit, 10) || 24));
      const offset = Math.max(0, Number.parseInt(req.query?.offset, 10) || 0);
      const params = [req.user.sub];
      const where = ["l.active = TRUE", "GREATEST(0, l.quantity - COALESCE(l.reserved_quantity,0)) > 0", "UPPER(COALESCE(l.currency,'')) IN ('NGN','USD')", "NOT EXISTS (SELECT 1 FROM blocks b WHERE (b.blocker_id=$1 AND b.blocked_id=l.seller_id) OR (b.blocked_id=$1 AND b.blocker_id=l.seller_id))"];
      if (q) { params.push(`%${q}%`); where.push(`(l.title ILIKE $${params.length} OR l.description ILIKE $${params.length} OR COALESCE(l.store_name, '') ILIKE $${params.length} OR COALESCE(shop.shop_name, '') ILIKE $${params.length} OR COALESCE(l.location, '') ILIKE $${params.length} OR COALESCE(l.category, '') ILIKE $${params.length} OR u.username ILIKE $${params.length} OR u.display_name ILIKE $${params.length})`); }
      if (category && category.toLowerCase() !== "all") { params.push(category); where.push(`l.category = $${params.length}`); }
      if (seller) { params.push(seller); where.push(`u.username = $${params.length}`); }
      params.push(limit + 1, offset);
      const result = await pool.query(`SELECT l.id, l.seller_id, u.username AS seller_username, u.display_name AS seller_display_name, COALESCE(NULLIF(shop.shop_name, ''), NULLIF(l.store_name, ''), '') AS store_name, l.title, l.description, l.price, l.original_price, l.currency, l.category, l.condition, l.quantity, GREATEST(0, l.quantity - COALESCE(l.reserved_quantity,0)) AS available_quantity, l.location, l.delivery_available, l.pickup_available, l.delivery_fee, l.media_ids, ${marketplaceMediaTypesProjection}, l.created_at,
        COALESCE((SELECT COUNT(*) FROM marketplace_product_reviews pr WHERE pr.listing_id=l.id),0)::INTEGER AS product_review_count,
        COALESCE((SELECT AVG(pr.rating) FROM marketplace_product_reviews pr WHERE pr.listing_id=l.id),0)::NUMERIC(4,2) AS product_average_rating,
        EXISTS (SELECT 1 FROM marketplace_listing_price_history ph WHERE ph.listing_id=l.id AND ph.current_price=l.price AND ph.previous_price>ph.current_price AND ph.changed_at>NOW()-INTERVAL '30 days') AS price_drop
        FROM marketplace_listings l JOIN users u ON u.id = l.seller_id LEFT JOIN marketplace_shop_profiles shop ON shop.seller_id = l.seller_id WHERE ${where.join(" AND ")} ORDER BY l.created_at DESC LIMIT ${"${params.length - 1}"} OFFSET ${"${params.length}"}`, params);
      const hasMore = result.rows.length > limit;
      const rows = hasMore ? result.rows.slice(0, limit) : result.rows;
      return res.json({ listings: rows.map((row) => ({ ...row, id: String(row.id), seller_id: String(row.seller_id), price: Number(row.price), original_price: row.original_price == null ? null : Number(row.original_price), product_review_count: Number(row.product_review_count || 0), product_average_rating: Number(row.product_average_rating || 0), price_drop: Boolean(row.price_drop), delivery_fee: row.delivery_fee == null ? null : Number(row.delivery_fee), media_ids: Array.isArray(row.media_ids) ? row.media_ids.map(String) : [], media_types: Array.isArray(row.media_types) ? row.media_types.map(String) : [] })), hasMore });
    } catch (error) { console.error("marketplace listings", error); return res.status(500).json({ error: "marketplace lookup failed" }); }
  });

  app.get("/api/marketplace/my-listings", auth, async (req, res) => {
    try {
      await ensureMarketplaceSchema();
      await ensureMarketplaceShopProfileSchema(pool);
      const result = await pool.query(`SELECT l.id, l.seller_id, u.username AS seller_username, u.display_name AS seller_display_name, COALESCE(NULLIF(shop.shop_name, ''), NULLIF(l.store_name, ''), '') AS store_name, l.title, l.description, l.price, l.original_price, l.currency, l.category, l.condition, l.quantity, GREATEST(0, l.quantity - COALESCE(l.reserved_quantity,0)) AS available_quantity, l.location, l.delivery_available, l.pickup_available, l.delivery_fee, l.media_ids, ${marketplaceMediaTypesProjection}, l.active, l.created_at,
        COALESCE((SELECT COUNT(*) FROM marketplace_product_reviews pr WHERE pr.listing_id=l.id),0)::INTEGER AS product_review_count,
        COALESCE((SELECT AVG(pr.rating) FROM marketplace_product_reviews pr WHERE pr.listing_id=l.id),0)::NUMERIC(4,2) AS product_average_rating,
        EXISTS (SELECT 1 FROM marketplace_listing_price_history ph WHERE ph.listing_id=l.id AND ph.current_price=l.price AND ph.previous_price>ph.current_price AND ph.changed_at>NOW()-INTERVAL '30 days') AS price_drop
        FROM marketplace_listings l JOIN users u ON u.id = l.seller_id LEFT JOIN marketplace_shop_profiles shop ON shop.seller_id = l.seller_id WHERE l.seller_id = $1 ORDER BY l.created_at DESC`, [req.user.sub]);
      return res.json({ listings: result.rows.map((row) => ({ ...row, id: String(row.id), seller_id: String(row.seller_id), price: Number(row.price), original_price: row.original_price == null ? null : Number(row.original_price), product_review_count: Number(row.product_review_count || 0), product_average_rating: Number(row.product_average_rating || 0), price_drop: Boolean(row.price_drop), delivery_fee: row.delivery_fee == null ? null : Number(row.delivery_fee), media_ids: Array.isArray(row.media_ids) ? row.media_ids.map(String) : [], media_types: Array.isArray(row.media_types) ? row.media_types.map(String) : [] })) });
    } catch (error) { console.error("my marketplace listings", error); return res.status(500).json({ error: "seller listings lookup failed" }); }
  });

  app.post("/api/marketplace/listings", auth, async (req, res) => {
    try {
      await ensureMarketplaceSchema();
      await ensureMarketplaceShopProfileSchema(pool);
      const title = typeof req.body?.title === "string" ? req.body.title.trim().slice(0, 120) : "";
      const description = typeof req.body?.description === "string" ? req.body.description.trim().slice(0, 4000) : "";
      const storeName = typeof req.body?.storeName === "string" ? req.body.storeName.trim().slice(0, 120) : "";
      const listingStoreName = storeName || String((await pool.query("SELECT shop_name FROM marketplace_shop_profiles WHERE seller_id = $1 LIMIT 1", [req.user.sub])).rows[0]?.shop_name || "").trim().slice(0, 120);
      const category = typeof req.body?.category === "string" ? req.body.category.trim().slice(0, 40) : "";
      const condition = typeof req.body?.condition === "string" ? req.body.condition.trim().toUpperCase() : "NEW";
      const currency = typeof req.body?.currency === "string" ? req.body.currency.trim().toUpperCase().slice(0, 8) : "NGN";
      const price = Number(req.body?.price);
      const originalPriceInput = req.body?.originalPrice == null || req.body.originalPrice === "" ? null : Number(req.body.originalPrice);
      const originalPrice = originalPriceInput != null && Number.isFinite(originalPriceInput) ? originalPriceInput : null;
      const quantity = Number(req.body?.quantity);
      const location = typeof req.body?.location === "string" ? req.body.location.trim().slice(0, 160) : "";
      const deliveryAvailable = Boolean(req.body?.deliveryAvailable);
      const pickupAvailable = req.body?.pickupAvailable == null ? true : Boolean(req.body.pickupAvailable);
      const deliveryFee = req.body?.deliveryFee == null || req.body.deliveryFee === "" ? null : Number(req.body.deliveryFee);
      const mediaIds = Array.isArray(req.body?.mediaIds) ? req.body.mediaIds.map(Number).filter((id) => Number.isInteger(id) && id > 0).slice(0, 12) : [];
      if (title.length < 2 || description.length < 5 || !category || !["NGN","USD"].includes(currency) || !Number.isFinite(price) || price <= 0 || (originalPriceInput != null && (!Number.isFinite(originalPriceInput) || originalPriceInput <= price)) || !Number.isInteger(quantity) || quantity < 0 || !["NEW","USED","REFURBISHED"].includes(condition) || (deliveryFee != null && (!Number.isFinite(deliveryFee) || deliveryFee < 0)) || !mediaIds.length) return res.status(400).json({ error: "complete listing details, a valid optional original price above the selling price, and at least one product photo or video are required" });
      const media = await pool.query("SELECT id FROM message_media WHERE id = ANY($1::bigint[]) AND owner_id = $2", [mediaIds, req.user.sub]);
      if (media.rowCount !== mediaIds.length) return res.status(403).json({ error: "one or more media files are not owned by this account" });
      const result = await pool.query(`INSERT INTO marketplace_listings (seller_id, store_name, title, description, price, original_price, currency, category, condition, quantity, location, delivery_available, pickup_available, delivery_fee, media_ids) VALUES ($1,$2,$3,$4,$5,$6,$7,$8,$9,$10,$11,$12,$13,$14,$15::jsonb) RETURNING id, created_at`, [req.user.sub, listingStoreName, title, description, price, originalPrice, currency, category, condition, quantity, location, deliveryAvailable, pickupAvailable, deliveryFee, JSON.stringify(mediaIds)]);
      return res.status(201).json({ listing: { id: String(result.rows[0].id), createdAt: result.rows[0].created_at } });
    } catch (error) { console.error("create marketplace listing", error); return res.status(500).json({ error: "listing creation failed" }); }
  });

  app.get("/api/marketplace/saved-products", auth, async (req, res) => {
    try {
      await ensureMarketplaceSchema();
      await ensureMarketplaceShopProfileSchema(pool);
      const result = await pool.query(`SELECT l.id, l.seller_id, u.username AS seller_username, u.display_name AS seller_display_name, COALESCE(NULLIF(shop.shop_name, ''), NULLIF(l.store_name, ''), '') AS store_name, l.title, l.description, l.price, l.original_price, l.currency, l.category, l.condition, l.quantity, GREATEST(0, l.quantity - COALESCE(l.reserved_quantity,0)) AS available_quantity, l.location, l.delivery_available, l.pickup_available, l.delivery_fee, l.media_ids, ${marketplaceMediaTypesProjection}, l.active, l.created_at, sp.created_at AS saved_at,
        COALESCE((SELECT COUNT(*) FROM marketplace_product_reviews pr WHERE pr.listing_id=l.id),0)::INTEGER AS product_review_count,
        COALESCE((SELECT AVG(pr.rating) FROM marketplace_product_reviews pr WHERE pr.listing_id=l.id),0)::NUMERIC(4,2) AS product_average_rating,
        EXISTS (SELECT 1 FROM marketplace_listing_price_history ph WHERE ph.listing_id=l.id AND ph.current_price=l.price AND ph.previous_price>ph.current_price AND ph.changed_at>NOW()-INTERVAL '30 days') AS price_drop
        FROM marketplace_saved_products sp JOIN marketplace_listings l ON l.id = sp.listing_id JOIN users u ON u.id = l.seller_id LEFT JOIN marketplace_shop_profiles shop ON shop.seller_id = l.seller_id WHERE sp.user_id = $1 AND NOT EXISTS (SELECT 1 FROM blocks b WHERE (b.blocker_id=$1 AND b.blocked_id=l.seller_id) OR (b.blocked_id=$1 AND b.blocker_id=l.seller_id)) ORDER BY sp.created_at DESC LIMIT 200`, [req.user.sub]);
      return res.json({ products: result.rows.map((row) => ({ ...row, id: String(row.id), seller_id: String(row.seller_id), price: Number(row.price), original_price: row.original_price == null ? null : Number(row.original_price), product_review_count: Number(row.product_review_count || 0), product_average_rating: Number(row.product_average_rating || 0), price_drop: Boolean(row.price_drop), delivery_fee: row.delivery_fee == null ? null : Number(row.delivery_fee), media_ids: Array.isArray(row.media_ids) ? row.media_ids.map(String) : [], media_types: Array.isArray(row.media_types) ? row.media_types.map(String) : [] })) });
    } catch (error) { console.error("marketplace saved products", error); return res.status(500).json({ error: "saved products lookup failed" }); }
  });

  app.get("/api/marketplace/listings/:id/saved", auth, async (req, res) => {
    try {
      await ensureMarketplaceSchema();
      const id = Number(req.params.id);
      if (!Number.isInteger(id) || id < 1) return res.status(400).json({ error: "invalid listing id" });
      const result = await pool.query("SELECT EXISTS (SELECT 1 FROM marketplace_saved_products WHERE user_id = $1 AND listing_id = $2) AS saved", [req.user.sub, id]);
      return res.json({ saved: Boolean(result.rows[0]?.saved) });
    } catch (error) { console.error("marketplace saved product state", error); return res.status(500).json({ error: "saved product state unavailable" }); }
  });

  app.post("/api/marketplace/listings/:id/saved", auth, async (req, res) => {
    try {
      await ensureMarketplaceSchema();
      const id = Number(req.params.id);
      if (!Number.isInteger(id) || id < 1) return res.status(400).json({ error: "invalid listing id" });
      const listing = (await pool.query("SELECT id FROM marketplace_listings WHERE id = $1 AND active = TRUE", [id])).rows[0];
      if (!listing) return res.status(404).json({ error: "listing not found" });
      await pool.query("INSERT INTO marketplace_saved_products(user_id, listing_id) VALUES ($1,$2) ON CONFLICT(user_id,listing_id) DO NOTHING", [req.user.sub, id]);
      return res.status(201).json({ saved: true, listingId: String(id) });
    } catch (error) { console.error("marketplace save product", error); return res.status(500).json({ error: "product could not be saved" }); }
  });

  app.delete("/api/marketplace/listings/:id/saved", auth, async (req, res) => {
    try {
      await ensureMarketplaceSchema();
      const id = Number(req.params.id);
      if (!Number.isInteger(id) || id < 1) return res.status(400).json({ error: "invalid listing id" });
      await pool.query("DELETE FROM marketplace_saved_products WHERE user_id = $1 AND listing_id = $2", [req.user.sub, id]);
      return res.json({ saved: false, listingId: String(id) });
    } catch (error) { console.error("marketplace unsave product", error); return res.status(500).json({ error: "saved product could not be removed" }); }
  });
  app.get("/api/marketplace/listings/:id/price-watch", auth, async (req, res) => {
    try {
      await ensureMarketplaceSchema();
      const id = Number(req.params.id);
      if (!Number.isInteger(id) || id < 1) return res.status(400).json({ error: "invalid listing id" });
      const result = await pool.query("SELECT EXISTS (SELECT 1 FROM marketplace_price_watches WHERE user_id = $1 AND listing_id = $2) AS watched", [req.user.sub, id]);
      return res.json({ watched: Boolean(result.rows[0]?.watched) });
    } catch (error) { console.error("marketplace price watch state", error); return res.status(500).json({ error: "price watch state unavailable" }); }
  });

  app.post("/api/marketplace/listings/:id/price-watch", auth, async (req, res) => {
    try {
      await ensureMarketplaceSchema();
      const id = Number(req.params.id);
      if (!Number.isInteger(id) || id < 1) return res.status(400).json({ error: "invalid listing id" });
      const listing = (await pool.query("SELECT id, seller_id, price FROM marketplace_listings WHERE id = $1 AND active = TRUE", [id])).rows[0];
      if (!listing) return res.status(404).json({ error: "listing not found" });
      if (String(listing.seller_id) === String(req.user.sub)) return res.status(400).json({ error: "you cannot price-watch your own listing" });
      await pool.query("INSERT INTO marketplace_price_watches(user_id, listing_id) VALUES ($1,$2) ON CONFLICT(user_id,listing_id) DO NOTHING", [req.user.sub, id]);
      return res.status(201).json({ watched: true, listingId: String(id), price: Number(listing.price) });
    } catch (error) { console.error("marketplace price watch add", error); return res.status(500).json({ error: "price watch could not be saved" }); }
  });

  app.delete("/api/marketplace/listings/:id/price-watch", auth, async (req, res) => {
    try {
      await ensureMarketplaceSchema();
      const id = Number(req.params.id);
      if (!Number.isInteger(id) || id < 1) return res.status(400).json({ error: "invalid listing id" });
      await pool.query("DELETE FROM marketplace_price_watches WHERE user_id = $1 AND listing_id = $2", [req.user.sub, id]);
      return res.json({ watched: false, listingId: String(id) });
    } catch (error) { console.error("marketplace price watch remove", error); return res.status(500).json({ error: "price watch could not be removed" }); }
  });

  app.post("/api/marketplace/listings/:id/update", auth, async (req, res) => {
    const client = await pool.connect();
    try {
      await ensureMarketplaceSchema();
      const id = Number(req.params.id);
      if (!Number.isInteger(id) || id < 1) return res.status(400).json({ error: "invalid listing id" });
      const title = typeof req.body?.title === "string" ? req.body.title.trim().slice(0, 160) : "";
      const price = Number(req.body?.price);
      const quantity = Number(req.body?.quantity);
      const descriptionInput = typeof req.body?.description === "string" ? req.body.description.trim().slice(0, 4000) : null;
      const categoryInput = typeof req.body?.category === "string" ? req.body.category.trim().slice(0, 40) : null;
      const conditionInput = typeof req.body?.condition === "string" ? req.body.condition.trim().toUpperCase() : null;
      const locationInput = typeof req.body?.location === "string" ? req.body.location.trim().slice(0, 160) : null;
      const mediaIdsProvided = Object.prototype.hasOwnProperty.call(req.body || {}, "mediaIds");
      let replacementMediaIds = null;
      if (mediaIdsProvided) {
        const rawMediaIds = req.body.mediaIds;
        if (!Array.isArray(rawMediaIds) || rawMediaIds.length < 1 || rawMediaIds.length > 12) {
          return res.status(400).json({ error: "choose between 1 and 12 replacement product photos or videos" });
        }
        replacementMediaIds = rawMediaIds.map((value) => {
          if (typeof value === "number" && Number.isSafeInteger(value) && value > 0) return value;
          if (typeof value === "string" && /^[0-9]{1,18}$/.test(value.trim())) {
            const parsed = Number(value.trim());
            return Number.isSafeInteger(parsed) && parsed > 0 ? parsed : null;
          }
          return null;
        });
        if (replacementMediaIds.some((value) => value == null) ||
            new Set(replacementMediaIds).size !== replacementMediaIds.length) {
          return res.status(400).json({ error: "replacement media identifiers are invalid or duplicated" });
        }
      }
      if (title.length < 2 || !Number.isFinite(price) || price <= 0 || !Number.isInteger(quantity) || quantity < 0) return res.status(400).json({ error: "valid product name, price and quantity are required" });

      await client.query("BEGIN");
      const existing = (await client.query("SELECT id, seller_id, price, original_price, currency, description, category, condition, location, reserved_quantity, media_ids FROM marketplace_listings WHERE id = $1 AND seller_id = $2 FOR UPDATE", [id, req.user.sub])).rows[0];
      if (!existing) { await client.query("ROLLBACK"); return res.status(404).json({ error: "listing not found" }); }
      const description = descriptionInput ?? String(existing.description || "");
      const category = categoryInput ?? String(existing.category || "");
      const condition = conditionInput ?? String(existing.condition || "NEW").toUpperCase();
      const location = locationInput ?? String(existing.location || "");
      const reservedQuantity = Math.max(0, Number(existing.reserved_quantity) || 0);
      if (quantity < reservedQuantity) {
        await client.query("ROLLBACK");
        return res.status(409).json({ error: `Total stock cannot be lower than ${reservedQuantity} item(s) already reserved by active orders.` });
      }
      if (description.length < 5 || !category || !["NEW", "USED", "REFURBISHED"].includes(condition) || !location) {
        await client.query("ROLLBACK");
        return res.status(400).json({ error: "valid product description, category, condition and location are required" });
      }
      if (replacementMediaIds != null) {
        const ownedMedia = await client.query(
          "SELECT id, mime_type FROM message_media WHERE id = ANY($1::bigint[]) AND owner_id = $2",
          [replacementMediaIds, req.user.sub]
        );
        if (ownedMedia.rowCount !== replacementMediaIds.length) {
          await client.query("ROLLBACK");
          return res.status(403).json({ error: "one or more replacement media files are not owned by this account" });
        }
        if (ownedMedia.rows.some((media) => !/^(image|video)\//i.test(String(media.mime_type || "")))) {
          await client.query("ROLLBACK");
          return res.status(400).json({ error: "Marketplace listing media must be images or videos" });
        }
      }
      const oldPrice = Number(existing.price);
      const originalPriceProvided = Object.prototype.hasOwnProperty.call(req.body || {}, "originalPrice");
      const originalPriceInput = originalPriceProvided
        ? (req.body.originalPrice == null || req.body.originalPrice === "" ? null : Number(req.body.originalPrice))
        : existing.original_price;
      let originalPrice = originalPriceInput == null ? null : Number(originalPriceInput);
      if (originalPriceProvided && originalPrice != null && (!Number.isFinite(originalPrice) || originalPrice <= price)) {
        await client.query("ROLLBACK");
        return res.status(400).json({ error: "original price must be greater than the current selling price" });
      }
      if (!originalPriceProvided && originalPrice != null && (!Number.isFinite(originalPrice) || originalPrice <= price)) {
        originalPrice = null;
      }
      const updated = (await client.query(
        "UPDATE marketplace_listings SET title = $1, price = $2, original_price = $3, quantity = $4, description = $5, category = $6, condition = $7, location = $8, media_ids = COALESCE($9::jsonb, media_ids), updated_at = NOW() WHERE id = $10 AND seller_id = $11 RETURNING id, title, price, original_price, quantity, description, category, condition, location, media_ids",
        [title, price, originalPrice, quantity, description, category, condition, location, replacementMediaIds == null ? null : JSON.stringify(replacementMediaIds), id, req.user.sub]
      )).rows[0];
      const priceChanged = oldPrice !== Number(updated.price);
      if (priceChanged) {
        await client.query("INSERT INTO marketplace_listing_price_history(listing_id,previous_price,current_price,currency,changed_by) VALUES($1,$2,$3,$4,$5)", [id, oldPrice, Number(updated.price), existing.currency || "NGN", req.user.sub]);
      }
      const watchers = priceChanged ? (await client.query("SELECT w.user_id FROM marketplace_price_watches w WHERE w.listing_id = $1 AND w.user_id <> $2", [id, req.user.sub])).rows : [];
      await client.query("COMMIT");

      if (priceChanged) {
        for (const watcher of watchers) {
          const direction = Number(updated.price) < oldPrice ? "dropped" : "changed";
          await queueFynxNotification(pool, {
            userId: watcher.user_id,
            type: "MARKETPLACE_PRICE",
            title: `Price ${direction} 📉`,
            message: `${updated.title} is now ${String(updated.price)}. Open FYNX Marketplace to see the new price.`,
            targetId: String(id),
            route: `fynx://marketplace/listing/${id}`,
            notificationId: `marketplace-price-${id}-${watcher.user_id}-${Number(updated.price).toFixed(2)}`
          });
        }
      }
      return res.json({ listing: { id: String(updated.id), title: updated.title, price: Number(updated.price), originalPrice: updated.original_price == null ? null : Number(updated.original_price), discountPercent: updated.original_price != null && Number(updated.original_price) > Number(updated.price) ? Math.round((1 - Number(updated.price) / Number(updated.original_price)) * 100) : 0, quantity: Number(updated.quantity), description: updated.description, category: updated.category, condition: updated.condition, location: updated.location, mediaIds: Array.isArray(updated.media_ids) ? updated.media_ids.map(String) : [] }, priceChanged, notifiedWatchers: watchers.length });
    } catch (error) {
      await client.query("ROLLBACK").catch(() => {});
      console.error("marketplace listing update", error);
      return res.status(500).json({ error: "listing update failed" });
    } finally { client.release(); }
  });

  app.post("/api/marketplace/listings/:id/reactivate", auth, async (req, res) => {
    const id = Number(req.params.id);
    if (!Number.isInteger(id) || id < 1) return res.status(400).json({ error: "invalid listing id" });
    const client = await pool.connect();
    try {
      await ensureMarketplaceSchema();
      await client.query("BEGIN");
      const existing = (await client.query(
        "SELECT id, seller_id, quantity, reserved_quantity FROM marketplace_listings WHERE id = $1 AND seller_id = $2 FOR UPDATE",
        [id, req.user.sub]
      )).rows[0];
      if (!existing) {
        await client.query("ROLLBACK");
        return res.status(404).json({ error: "listing not found" });
      }
      const quantity = Number(existing.quantity);
      const reservedQuantity = Math.max(0, Number(existing.reserved_quantity) || 0);
      const availableQuantity = quantity - reservedQuantity;
      if (!Number.isInteger(quantity) || quantity < 0 || !Number.isFinite(availableQuantity) || availableQuantity < 1) {
        await client.query("ROLLBACK");
        return res.status(409).json({
          error: "add at least one unreserved unit before republishing this listing",
          availableQuantity: Math.max(0, Number.isFinite(availableQuantity) ? availableQuantity : 0)
        });
      }
      const updated = (await client.query(
        "UPDATE marketplace_listings SET active = TRUE, updated_at = NOW() WHERE id = $1 AND seller_id = $2 RETURNING id, active",
        [id, req.user.sub]
      )).rows[0];
      await client.query("COMMIT");
      return res.json({ ok: true, listingId: String(updated.id), active: Boolean(updated.active), availableQuantity });
    } catch (error) {
      await client.query("ROLLBACK").catch(() => {});
      console.error("reactivate marketplace listing", error);
      return res.status(500).json({ error: "listing could not be republished" });
    } finally { client.release(); }
  });

  app.delete("/api/marketplace/listings/:id", auth, async (req, res) => {
    try {
      await ensureMarketplaceSchema();
      const id = Number(req.params.id);
      if (!Number.isInteger(id) || id < 1) return res.status(400).json({ error: "invalid listing id" });
      const result = await pool.query("UPDATE marketplace_listings SET active = FALSE, updated_at = NOW() WHERE id = $1 AND seller_id = $2 RETURNING id", [id, req.user.sub]);
      if (!result.rows[0]) return res.status(404).json({ error: "listing not found" });
      return res.json({ ok: true });
    } catch (error) { console.error("delete marketplace listing", error); return res.status(500).json({ error: "listing removal failed" });
    }
  });

  // FYNX Social Core — real posts, likes, comments, follows and protected post media.
  let socialSchemaPromise;
  const ensureSocialSchema = async () => {
    if (!socialSchemaPromise) socialSchemaPromise = pool.query(`
      CREATE TABLE IF NOT EXISTS social_posts (id BIGSERIAL PRIMARY KEY, author_id BIGINT NOT NULL REFERENCES users(id) ON DELETE CASCADE, text TEXT NOT NULL DEFAULT '', visibility TEXT NOT NULL DEFAULT 'PUBLIC' CHECK (visibility IN ('PUBLIC','FRIENDS_ONLY','SELECTED_PEOPLE','ONLY_ME')), media_id BIGINT REFERENCES message_media(id) ON DELETE SET NULL, media_type TEXT, music_media_id BIGINT REFERENCES message_media(id) ON DELETE SET NULL, music_title TEXT, music_artist TEXT, music_duration_ms BIGINT, text_background TEXT NOT NULL DEFAULT '', text_background_color BIGINT, text_foreground_color BIGINT, location TEXT, created_at TIMESTAMPTZ NOT NULL DEFAULT NOW());
      ALTER TABLE social_posts DROP CONSTRAINT IF EXISTS social_posts_visibility_check;
      ALTER TABLE social_posts ADD COLUMN IF NOT EXISTS text_background TEXT NOT NULL DEFAULT '';
      ALTER TABLE social_posts ADD COLUMN IF NOT EXISTS text_background_color BIGINT;
      ALTER TABLE social_posts ADD COLUMN IF NOT EXISTS text_foreground_color BIGINT;
      ALTER TABLE social_posts ADD COLUMN IF NOT EXISTS location TEXT;
      ALTER TABLE social_posts ADD COLUMN IF NOT EXISTS music_media_id BIGINT REFERENCES message_media(id) ON DELETE SET NULL;
      ALTER TABLE social_posts ADD COLUMN IF NOT EXISTS music_title TEXT;
      ALTER TABLE social_posts ADD COLUMN IF NOT EXISTS music_artist TEXT;
      ALTER TABLE social_posts ADD COLUMN IF NOT EXISTS music_duration_ms BIGINT;
      ALTER TABLE social_posts ADD COLUMN IF NOT EXISTS feeling_activity_type TEXT;
      ALTER TABLE social_posts ADD COLUMN IF NOT EXISTS feeling_activity TEXT;
      ALTER TABLE social_posts ADD COLUMN IF NOT EXISTS quoted_post_id BIGINT REFERENCES social_posts(id) ON DELETE SET NULL;
      ALTER TABLE social_posts ADD CONSTRAINT social_posts_visibility_check CHECK (visibility IN ('PUBLIC','FRIENDS_ONLY','SELECTED_PEOPLE','ONLY_ME'));
      CREATE TABLE IF NOT EXISTS social_post_audience (post_id BIGINT NOT NULL REFERENCES social_posts(id) ON DELETE CASCADE, user_id BIGINT NOT NULL REFERENCES users(id) ON DELETE CASCADE, created_at TIMESTAMPTZ NOT NULL DEFAULT NOW(), PRIMARY KEY(post_id,user_id));
      CREATE INDEX IF NOT EXISTS social_post_audience_user_idx ON social_post_audience(user_id, created_at DESC);
      CREATE INDEX IF NOT EXISTS social_posts_created_idx ON social_posts(created_at DESC);
      CREATE INDEX IF NOT EXISTS social_posts_created_id_idx ON social_posts(created_at DESC, id DESC);
      CREATE TABLE IF NOT EXISTS fynx_music_catalogue (
        id BIGSERIAL PRIMARY KEY,
        media_id BIGINT NOT NULL UNIQUE REFERENCES message_media(id) ON DELETE CASCADE,
        title TEXT NOT NULL,
        artist TEXT NOT NULL DEFAULT '',
        duration_ms BIGINT NOT NULL DEFAULT 0,
        category TEXT NOT NULL DEFAULT 'FYNX',
        active BOOLEAN NOT NULL DEFAULT TRUE,
        created_by BIGINT REFERENCES users(id) ON DELETE SET NULL,
        created_at TIMESTAMPTZ NOT NULL DEFAULT NOW()
      );
      CREATE INDEX IF NOT EXISTS fynx_music_catalogue_active_idx ON fynx_music_catalogue(active, created_at DESC);
      CREATE INDEX IF NOT EXISTS fynx_music_catalogue_search_idx ON fynx_music_catalogue(active, lower(title), lower(artist));
      CREATE TABLE IF NOT EXISTS social_post_likes (post_id BIGINT NOT NULL REFERENCES social_posts(id) ON DELETE CASCADE, user_id BIGINT NOT NULL REFERENCES users(id) ON DELETE CASCADE, created_at TIMESTAMPTZ NOT NULL DEFAULT NOW(), PRIMARY KEY(post_id,user_id));
      CREATE TABLE IF NOT EXISTS social_post_comments (id BIGSERIAL PRIMARY KEY, post_id BIGINT NOT NULL REFERENCES social_posts(id) ON DELETE CASCADE, author_id BIGINT NOT NULL REFERENCES users(id) ON DELETE CASCADE, text TEXT NOT NULL, created_at TIMESTAMPTZ NOT NULL DEFAULT NOW());
      CREATE INDEX IF NOT EXISTS social_post_comments_post_idx ON social_post_comments(post_id,created_at ASC);
      CREATE TABLE IF NOT EXISTS social_follows (follower_id BIGINT NOT NULL REFERENCES users(id) ON DELETE CASCADE, followed_id BIGINT NOT NULL REFERENCES users(id) ON DELETE CASCADE, created_at TIMESTAMPTZ NOT NULL DEFAULT NOW(), PRIMARY KEY(follower_id,followed_id), CHECK(follower_id<>followed_id));
      CREATE INDEX IF NOT EXISTS social_follows_followed_idx ON social_follows(followed_id,created_at DESC);
    `).catch(e=>{socialSchemaPromise=undefined;throw e});
    await socialSchemaPromise;
    await seedFynxBuiltinMusic();
    return socialSchemaPromise;
  };
  const FYNX_BUILTIN_MUSIC = [
    { title: "FYNX Rise", artist: "FYNX", category: "ENERGETIC", bpm: 110, notes: [261.63, 329.63, 392.00, 523.25] },
    { title: "FYNX Flow", artist: "FYNX", category: "CHILL", bpm: 95, notes: [220.00, 261.63, 329.63, 392.00] },
    { title: "FYNX Vibe", artist: "FYNX", category: "SOCIAL", bpm: 105, notes: [196.00, 246.94, 293.66, 392.00] },
    { title: "FYNX Night", artist: "FYNX", category: "AMBIENT", bpm: 80, notes: [174.61, 220.00, 261.63, 329.63] },
    { title: "FYNX Motion", artist: "FYNX", category: "MOTION", bpm: 118, notes: [146.83, 196.00, 246.94, 293.66] },
    { title: "FYNX Love", artist: "FYNX", category: "WARM", bpm: 88, notes: [220.00, 277.18, 329.63, 440.00] },
    { title: "FYNX Pulse", artist: "FYNX", category: "ENERGETIC", bpm: 124, notes: [164.81, 207.65, 246.94, 329.63] },
    { title: "FYNX Breeze", artist: "FYNX", category: "CHILL", bpm: 92, notes: [196.00, 233.08, 293.66, 349.23] },
    { title: "FYNX Spark", artist: "FYNX", category: "SOCIAL", bpm: 112, notes: [220.00, 261.63, 311.13, 369.99] },
    { title: "FYNX Horizon", artist: "FYNX", category: "AMBIENT", bpm: 76, notes: [185.00, 220.00, 277.18, 329.63] },
    { title: "FYNX Drive", artist: "FYNX", category: "MOTION", bpm: 120, notes: [174.61, 220.00, 261.63, 329.63] },
    { title: "FYNX Heartbeat", artist: "FYNX", category: "WARM", bpm: 84, notes: [207.65, 261.63, 311.13, 415.30] }
  ];
  const FYNX_MUSIC_SAMPLE_RATE = 11025;
  const FYNX_MUSIC_DURATION_SECONDS = 45;

  function createFynxBuiltinWav(track) {
    const sampleRate = FYNX_MUSIC_SAMPLE_RATE;
    const samples = sampleRate * FYNX_MUSIC_DURATION_SECONDS;
    const bytes = 44 + samples * 2;
    const data = Buffer.alloc(bytes);
    data.write("RIFF", 0);
    data.writeUInt32LE(36 + samples * 2, 4);
    data.write("WAVE", 8);
    data.write("fmt ", 12);
    data.writeUInt32LE(16, 16);
    data.writeUInt16LE(1, 20);
    data.writeUInt16LE(1, 22);
    data.writeUInt32LE(sampleRate, 24);
    data.writeUInt32LE(sampleRate * 2, 28);
    data.writeUInt16LE(2, 32);
    data.writeUInt16LE(16, 34);
    data.write("data", 36);
    data.writeUInt32LE(samples * 2, 40);

    const beat = 60 / track.bpm;
    const chordLength = beat * 4;
    const noteLength = beat / 2;
    const warm = track.category === "CHILL" || track.category === "AMBIENT" || track.category === "WARM";
    const energetic = !warm;
    for (let i = 0; i < samples; i += 1) {
      const t = i / sampleRate;
      const chordIndex = Math.floor(t / chordLength) % track.notes.length;
      const root = track.notes[chordIndex];
      const chordTime = t % chordLength;
      const fadeIn = Math.min(1, t / 0.8);
      const fadeOut = Math.min(1, (FYNX_MUSIC_DURATION_SECONDS - t) / 0.8);
      const padEnv = Math.max(0, Math.min(fadeIn, fadeOut));
      const chordThird = warm ? 2 ** (3 / 12) : 2 ** (4 / 12);
      const chordFifth = 2 ** (7 / 12);
      let sample = 0.10 * padEnv * Math.sin(2 * Math.PI * root * chordTime);
      sample += 0.07 * padEnv * Math.sin(2 * Math.PI * root * chordThird * chordTime);
      sample += 0.06 * padEnv * Math.sin(2 * Math.PI * root * chordFifth * chordTime);

      const noteIndex = Math.floor(t / noteLength);
      const melodyRoot = track.notes[noteIndex % track.notes.length] * 2;
      const noteTime = t % noteLength;
      const melodyEnv = Math.exp(-4 * noteTime / noteLength) * 0.12;
      sample += melodyEnv * Math.sin(2 * Math.PI * melodyRoot * noteTime);
      if (energetic) sample += melodyEnv * 0.25 * Math.sin(2 * Math.PI * melodyRoot * 2 * noteTime);

      const pulsePeriod = warm ? beat * 2 : beat;
      const pulseTime = t % pulsePeriod;
      if (pulseTime < 0.10) {
        const pulseEnv = Math.exp(-30 * pulseTime);
        sample += (energetic ? 0.07 : 0.045) * pulseEnv * Math.sin(2 * Math.PI * (energetic ? 70 : 55) * pulseTime);
      }

      const limiter = Math.max(-0.82, Math.min(0.82, sample));
      data.writeInt16LE(Math.round(limiter * 32767), 44 + i * 2);
    }
    return data;
  }

  let fynxBuiltinMusicSeedPromise;
  const seedFynxBuiltinMusic = async () => {
    if (!fynxBuiltinMusicSeedPromise) {
      fynxBuiltinMusicSeedPromise = (async () => {
        const owner = (await pool.query("SELECT id FROM users ORDER BY id ASC LIMIT 1")).rows[0];
        if (!owner) return;
        for (const track of FYNX_BUILTIN_MUSIC) {
          const existing = await pool.query(
            "SELECT id FROM fynx_music_catalogue WHERE title=$1 AND artist=$2 LIMIT 1",
            [track.title, track.artist]
          );
          if (existing.rows[0]) continue;
          const audio = createFynxBuiltinWav(track);
          const media = await pool.query(
            "INSERT INTO message_media (owner_id,mime_type,data,byte_size) VALUES ($1,'audio/wav',$2,$3) RETURNING id",
            [owner.id, audio, audio.length]
          );
          await pool.query(
            "INSERT INTO fynx_music_catalogue (media_id,title,artist,duration_ms,category,created_by) VALUES ($1,$2,$3,$4,$5,$6)",
            [media.rows[0].id, track.title, track.artist, FYNX_MUSIC_DURATION_SECONDS * 1000, track.category, owner.id]
          );
        }
      })().catch((error) => {
        fynxBuiltinMusicSeedPromise = undefined;
        throw error;
      });
    }
    return fynxBuiltinMusicSeedPromise;
  };

  const visibleSocialPost = async (id,userId) => { const r=await pool.query(`SELECT 1 FROM social_posts p WHERE p.id=$1 AND (p.author_id=$2 OR p.visibility='PUBLIC' OR (p.visibility='ONLY_ME' AND p.author_id=$2) OR (p.visibility='FRIENDS_ONLY' AND EXISTS(SELECT 1 FROM friendships f WHERE ((f.user_id=p.author_id AND f.friend_id=$2) OR (f.user_id=$2 AND f.friend_id=p.author_id)) AND f.status='accepted')) OR (p.visibility='SELECTED_PEOPLE' AND EXISTS(SELECT 1 FROM social_post_audience a WHERE a.post_id=p.id AND a.user_id=$2) AND EXISTS(SELECT 1 FROM friendships af WHERE ((af.user_id=p.author_id AND af.friend_id=$2) OR (af.user_id=$2 AND af.friend_id=p.author_id)) AND af.status='accepted'))) AND NOT EXISTS(SELECT 1 FROM blocks b WHERE (b.blocker_id=$2 AND b.blocked_id=p.author_id) OR (b.blocker_id=p.author_id AND b.blocked_id=$2))`,[id,userId]); return Boolean(r.rowCount); };

  let socialFeedRepostSchemaPromise;
  const ensureSocialFeedRepostSchema = async () => {
    if (!socialFeedRepostSchemaPromise) {
      socialFeedRepostSchemaPromise = pool.query(`
        CREATE TABLE IF NOT EXISTS social_post_reposts (
          post_id BIGINT NOT NULL REFERENCES social_posts(id) ON DELETE CASCADE,
          user_id BIGINT NOT NULL REFERENCES users(id) ON DELETE CASCADE,
          created_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
          PRIMARY KEY (post_id, user_id)
        );
        CREATE INDEX IF NOT EXISTS social_post_reposts_post_idx ON social_post_reposts(post_id, created_at DESC);
        CREATE INDEX IF NOT EXISTS social_post_reposts_user_idx ON social_post_reposts(user_id, created_at DESC);
      `).catch((error) => {
        socialFeedRepostSchemaPromise = undefined;
        throw error;
      });
    }
    return socialFeedRepostSchemaPromise;
  };

  app.get("/api/social/hashtags/:tag", auth, async (req, res) => {
    try {
      await ensureSocialSchema();
      const tag = typeof req.params?.tag === "string" ? req.params.tag.trim().replace(/^#/, "").toLowerCase() : "";
      if (!/^[a-z0-9_]{1,30}$/.test(tag)) return res.status(400).json({ error: "invalid hashtag" });
      const limit = Math.min(Math.max(Number.parseInt(req.query?.limit, 10) || 20, 1), 50);
      const offset = Math.min(Math.max(Number.parseInt(req.query?.offset, 10) || 0, 0), 10000);
      const result = await pool.query(\`
        SELECT p.id,p.author_id,u.username AS author_username,u.display_name AS author_display_name,
          p.text,p.visibility,p.media_id,p.media_type,p.created_at,
          COALESCE((SELECT COUNT(*)::int FROM social_post_likes l WHERE l.post_id=p.id),0) AS like_count,
          COALESCE((SELECT COUNT(*)::int FROM social_post_comments c WHERE c.post_id=p.id),0) AS comment_count
        FROM social_posts p JOIN users u ON u.id=p.author_id
        WHERE p.visibility='PUBLIC'
          AND p.text ~* ('(^|[^[:alnum:]_])#' || $1 || '([^[:alnum:]_]|$)')
          AND NOT EXISTS (SELECT 1 FROM blocks b WHERE (b.blocker_id=$2 AND b.blocked_id=p.author_id) OR (b.blocker_id=p.author_id AND b.blocked_id=$2))
        ORDER BY p.created_at DESC,p.id DESC LIMIT $3 OFFSET $4
      \`, [tag, req.user.sub, limit + 1, offset]);
      const hasMore = result.rows.length > limit;
      const rows = result.rows.slice(0, limit);
      return res.json({ posts: rows.map(row => ({
        id:String(row.id),authorId:String(row.author_id),authorUsername:row.author_username,
        authorDisplayName:row.author_display_name,text:row.text,visibility:row.visibility,
        mediaId:row.media_id==null?null:String(row.media_id),mediaType:row.media_type||null,
        mediaUrl:row.media_id==null?null:"/api/social/media/"+row.media_id,
        timestamp:new Date(row.created_at).getTime(),likeCount:Number(row.like_count||0),
        commentCount:Number(row.comment_count||0),likedByCurrentUser:false,followedByCurrentUser:false
      })),hasMore,nextCursor:null });
    } catch (error) {
      console.error("social hashtag search", error);
      return res.status(500).json({ error: "hashtag search failed" });
    }
  });

  app.get('/api/social/feed',auth,async(req,res)=>{
    try {
      await ensureSocialSchema();
      await ensureSocialFeedRepostSchema();
      const limit = Math.min(Math.max(Number(req.query?.limit) || 20, 1), 50);
      const offset = Math.min(Math.max(Number(req.query?.offset) || 0, 0), 1000000);
      const feedMode = req.query?.mode === "following" ? "following" : "for_you";
      const modeFilter = feedMode === "following"
        ? "AND (p.author_id=$1 OR EXISTS (SELECT 1 FROM social_follows sfm WHERE sfm.follower_id=$1 AND sfm.followed_id=p.author_id) OR repost.user_id IS NOT NULL)"
        : "";
      const rawCursor = typeof req.query?.before === 'string' ? req.query.before.trim().slice(0, 512) : '';
      let cursorCreatedAt = null;
      let cursorId = null;
      if (rawCursor) {
        try {
          const decoded = JSON.parse(Buffer.from(rawCursor, 'base64url').toString('utf8'));
          if (typeof decoded?.createdAt !== 'string' || !decoded.createdAt || !Number.isSafeInteger(Number(decoded.id)) || Number(decoded.id) < 1) throw new Error('invalid cursor');
          cursorCreatedAt = decoded.createdAt;
          cursorId = Number(decoded.id);
        } catch {
          return res.status(400).json({ error: 'invalid feed cursor' });
        }
      }
      const params = [req.user.sub, limit + 1];
      let pagination = '';
      if (cursorCreatedAt != null) {
        params.push(cursorCreatedAt, cursorId);
        pagination = ' AND (COALESCE(repost.created_at,p.created_at), p.id) < ($3::timestamptz, $4::bigint)';
      } else {
        params.push(offset);
        pagination = ' AND TRUE';
      }
      const r = await pool.query(`
        SELECT
          p.id, p.author_id, u.username author_username, u.display_name author_display_name,
          p.text, p.visibility, p.media_id, p.media_type, p.text_background,
          p.text_background_color, p.text_foreground_color, p.location,
          p.music_media_id, p.music_title, p.music_artist, p.music_duration_ms,
          p.feeling_activity_type, p.feeling_activity, p.quoted_post_id,
          qp.id quoted_original_id, qu.username quoted_author_username,
          qu.display_name quoted_author_display_name, qp.text quoted_text,
          qp.media_id quoted_media_id, qp.media_type quoted_media_type,
          COALESCE(repost.created_at,p.created_at)::text cursor_created_at,
          EXTRACT(EPOCH FROM COALESCE(repost.created_at,p.created_at))*1000 timestamp,
          (SELECT COUNT(*) FROM social_post_likes l WHERE l.post_id=p.id) like_count,
          (SELECT COUNT(*) FROM social_post_comments c WHERE c.post_id=p.id) comment_count,
          EXISTS(SELECT 1 FROM social_post_likes l WHERE l.post_id=p.id AND l.user_id=$1) liked_by_current_user,
          EXISTS(SELECT 1 FROM social_follows f WHERE f.follower_id=$1 AND f.followed_id=p.author_id) followed_by_current_user,
          repost.username reposted_by_username, repost.display_name reposted_by_display_name, repost.user_id reposted_by_user_id
        FROM social_posts p
        JOIN users u ON u.id=p.author_id
        LEFT JOIN LATERAL (
          SELECT ru.username, ru.display_name, sr.created_at, sr.user_id
          FROM social_post_reposts sr
          JOIN users ru ON ru.id=sr.user_id
          WHERE sr.post_id=p.id
            AND (
              sr.user_id=$1
              OR EXISTS (
                SELECT 1 FROM social_follows sf
                WHERE sf.follower_id=$1 AND sf.followed_id=sr.user_id
              )
            )
            AND NOT EXISTS (
              SELECT 1 FROM blocks rb
              WHERE (rb.blocker_id=$1 AND rb.blocked_id=sr.user_id)
                 OR (rb.blocker_id=sr.user_id AND rb.blocked_id=$1)
            )
          ORDER BY sr.created_at DESC, sr.user_id DESC
          LIMIT 1
        ) repost ON TRUE
        LEFT JOIN social_posts qp
          ON qp.id=p.quoted_post_id
         AND (
           qp.author_id=$1
           OR qp.visibility='PUBLIC'
           OR (qp.visibility='FRIENDS_ONLY' AND EXISTS (
             SELECT 1 FROM friendships qf
             WHERE ((qf.user_id=qp.author_id AND qf.friend_id=$1)
                 OR (qf.user_id=$1 AND qf.friend_id=qp.author_id))
               AND qf.status='accepted'
           ))
           OR (qp.visibility='SELECTED_PEOPLE' AND EXISTS (
             SELECT 1 FROM social_post_audience qa
             WHERE qa.post_id=qp.id AND qa.user_id=$1
           ) AND EXISTS (
             SELECT 1 FROM friendships qaf
             WHERE ((qaf.user_id=qp.author_id AND qaf.friend_id=$1) OR (qaf.user_id=$1 AND qaf.friend_id=qp.author_id))
               AND qaf.status='accepted'
           ))
         )
         AND NOT EXISTS(
           SELECT 1 FROM blocks qb
           WHERE (qb.blocker_id=$1 AND qb.blocked_id=qp.author_id)
              OR (qb.blocker_id=qp.author_id AND qb.blocked_id=$1)
         )
        LEFT JOIN users qu ON qu.id=qp.author_id
        WHERE (
          p.author_id=$1
          OR p.visibility='PUBLIC'
          OR (p.visibility='ONLY_ME' AND p.author_id=$1)
          OR (p.visibility='FRIENDS_ONLY' AND EXISTS (
            SELECT 1 FROM friendships f
            WHERE ((f.user_id=p.author_id AND f.friend_id=$1)
                OR (f.user_id=$1 AND f.friend_id=p.author_id))
              AND f.status='accepted'
          ))
          OR (p.visibility='SELECTED_PEOPLE' AND EXISTS (
            SELECT 1 FROM social_post_audience a
            WHERE a.post_id=p.id AND a.user_id=$1
          ) AND EXISTS (
            SELECT 1 FROM friendships af
            WHERE ((af.user_id=p.author_id AND af.friend_id=$1) OR (af.user_id=$1 AND af.friend_id=p.author_id))
              AND af.status='accepted'
          ))
        )
        AND NOT EXISTS(
          SELECT 1 FROM blocks b
          WHERE (b.blocker_id=$1 AND b.blocked_id=p.author_id)
             OR (b.blocker_id=p.author_id AND b.blocked_id=$1)
        )
        ${modeFilter}
        ${pagination}
        ORDER BY COALESCE(repost.created_at,p.created_at) DESC, p.id DESC
        LIMIT $2${rawCursor ? '' : ' OFFSET $3'}
      `, rawCursor ? params : [req.user.sub, limit + 1, offset]);
      const hasMore = r.rows.length > limit;
      const rows = hasMore ? r.rows.slice(0, limit) : r.rows;
      const last = rows[rows.length - 1];
      const nextCursor = hasMore && last ? Buffer.from(JSON.stringify({ createdAt: last.cursor_created_at, id: Number(last.id) })).toString('base64url') : null;
      res.set('Cache-Control', 'private, no-store');
      res.json({ posts: rows.map(x=>({id:String(x.id),authorId:String(x.author_id),authorUsername:x.author_username,authorDisplayName:x.author_display_name,text:x.text,visibility:x.visibility,mediaId:x.media_id==null?null:String(x.media_id),mediaType:x.media_type||null,mediaUrl:x.media_id==null?null:`/api/social/media/${x.media_id}`,textBackground:x.text_background||null,textBackgroundColor:x.text_background_color==null?null:Number(x.text_background_color),textForegroundColor:x.text_foreground_color==null?null:Number(x.text_foreground_color),location:x.location||null,musicMediaId:x.music_media_id==null?null:String(x.music_media_id),musicTitle:x.music_title||null,musicArtist:x.music_artist||null,musicDurationMs:x.music_duration_ms==null?0:Number(x.music_duration_ms),feelingActivityType:x.feeling_activity_type||null,feelingActivity:x.feeling_activity||null,quotedPostId:x.quoted_post_id==null?null:String(x.quoted_post_id),quotedOriginal:x.quoted_original_id==null?null:{id:String(x.quoted_original_id),authorUsername:x.quoted_author_username,authorDisplayName:x.quoted_author_display_name,text:x.quoted_text||'',mediaId:x.quoted_media_id==null?null:String(x.quoted_media_id),mediaType:x.quoted_media_type||null,mediaUrl:x.quoted_media_id==null?null:`/api/social/media/${x.quoted_media_id}`},timestamp:Number(x.timestamp),likeCount:Number(x.like_count),commentCount:Number(x.comment_count),likedByCurrentUser:Boolean(x.liked_by_current_user),followedByCurrentUser:Boolean(x.followed_by_current_user),repostedByUsername:x.reposted_by_username||null,repostedByDisplayName:x.reposted_by_display_name||null})), hasMore, nextCursor });
    } catch(e) { console.error('social feed',e); res.status(500).json({error:'social feed failed'}); }
  });
  // FYNX Music Library management is restricted to the existing OWNER/ADMIN role system.
  let fynxMusicAdminSchemaPromise;
  async function ensureFynxMusicAdminSchema() {
    if (!fynxMusicAdminSchemaPromise) {
      fynxMusicAdminSchemaPromise = (async () => {
        await pool.query("CREATE TABLE IF NOT EXISTS fynx_admin_roles (user_id BIGINT PRIMARY KEY REFERENCES users(id) ON DELETE CASCADE, role TEXT NOT NULL CHECK(role IN ('ADMIN')), created_at TIMESTAMPTZ NOT NULL DEFAULT NOW())");
        await pool.query(`CREATE TABLE IF NOT EXISTS fynx_admin_activity (
          id BIGSERIAL PRIMARY KEY,
          actor_user_id BIGINT REFERENCES users(id) ON DELETE SET NULL,
          actor_role TEXT NOT NULL,
          action TEXT NOT NULL,
          target_type TEXT NOT NULL DEFAULT '',
          target_id TEXT NOT NULL DEFAULT '',
          summary TEXT NOT NULL DEFAULT '',
          metadata JSONB NOT NULL DEFAULT '{}'::jsonb,
          created_at TIMESTAMPTZ NOT NULL DEFAULT NOW()
        )`);
        await pool.query("CREATE INDEX IF NOT EXISTS fynx_admin_activity_created_idx ON fynx_admin_activity(created_at DESC)");
        await pool.query("CREATE INDEX IF NOT EXISTS fynx_admin_activity_action_idx ON fynx_admin_activity(action,created_at DESC)");
      })().catch(error => { fynxMusicAdminSchemaPromise = null; throw error; });
    }
    return fynxMusicAdminSchemaPromise;
  }

  async function fynxMusicAdminRole(userId) {
    await ensureFynxMusicAdminSchema();
    return resolvePlatformAdminRole(userId);
  }

  async function recordMusicAdminActivity(actorUserId, actorRole, action, targetId, summary, metadata = {}, executor = pool) {
    await executor.query(
      `INSERT INTO fynx_admin_activity(actor_user_id,actor_role,action,target_type,target_id,summary,metadata)
       VALUES($1,$2,$3,'music_track',$4,$5,$6::jsonb)`,
      [actorUserId, actorRole, action, String(targetId || ''), String(summary || '').slice(0,500), JSON.stringify(metadata || {})]
    );
  }

  app.post('/api/admin/social/music/catalogue', auth, async (req, res) => {
    try {
      const role = await fynxMusicAdminRole(req.user.sub);
      if (role !== 'OWNER') return res.status(403).json({ error: 'FYNX owner access required for music management' });
      await ensureSocialSchema();
      const mediaId = Number(req.body?.mediaId);
      const title = typeof req.body?.title === 'string' ? req.body.title.trim().slice(0, 120) : '';
      const artist = typeof req.body?.artist === 'string' ? req.body.artist.trim().slice(0, 120) : '';
      const durationMs = req.body?.durationMs;
      const category = typeof req.body?.category === 'string' ? req.body.category.trim().slice(0, 60) || 'FYNX' : 'FYNX';
      if (!Number.isSafeInteger(mediaId) || mediaId < 1 || !title || !artist ||
          !Number.isSafeInteger(durationMs) || durationMs < 1 || durationMs > 86400000) {
        return res.status(400).json({ error: 'audio media, title, artist and a valid duration (1-86400000 ms) are required' });
      }
      const client = await pool.connect();
      let result;
      try {
        await client.query('BEGIN');
        const media = await client.query('SELECT id,mime_type,owner_id FROM message_media WHERE id=$1 FOR SHARE', [mediaId]);
        if (!media.rows[0] || String(media.rows[0].owner_id) !== String(req.user.sub) || !String(media.rows[0].mime_type || '').toLowerCase().startsWith('audio/')) {
          await client.query('ROLLBACK');
          return res.status(403).json({ error: 'music media must be an audio file owned by the authorized admin' });
        }
        result = await client.query(
          `INSERT INTO fynx_music_catalogue(media_id,title,artist,duration_ms,category,created_by)
           VALUES($1,$2,$3,$4,$5,$6)
           ON CONFLICT (media_id) DO UPDATE SET title=EXCLUDED.title,artist=EXCLUDED.artist,duration_ms=EXCLUDED.duration_ms,category=EXCLUDED.category,active=TRUE
           RETURNING id,media_id,title,artist,duration_ms,category,active`,
          [mediaId, title, artist, durationMs, category, req.user.sub]
        );
        await recordMusicAdminActivity(req.user.sub, role, "MUSIC_TRACK_PUBLISHED", result.rows[0].id, result.rows[0].title, {
          mediaId: String(result.rows[0].media_id),
          category: result.rows[0].category,
          durationMs: Number(result.rows[0].duration_ms || 0)
        }, client);
        await client.query('COMMIT');
      } catch (error) {
        await client.query('ROLLBACK');
        throw error;
      } finally {
        client.release();
      }
      return res.status(201).json({
        track: {
          id: String(result.rows[0].id),
          mediaId: String(result.rows[0].media_id),
          title: result.rows[0].title,
          artist: result.rows[0].artist,
          durationMs: Number(result.rows[0].duration_ms || 0),
          category: result.rows[0].category,
          active: Boolean(result.rows[0].active)
        }
      });
    } catch (error) {
      console.error('admin add music', error);
      return res.status(500).json({ error: 'music catalogue update failed' });
    }
  });

  app.get('/api/admin/social/music/catalogue', auth, async (req, res) => {
    try {
      const role = await fynxMusicAdminRole(req.user.sub);
      if (role !== 'OWNER') return res.status(403).json({ error: 'FYNX owner access required for music management' });
      await ensureSocialSchema();
      const result = await pool.query(`SELECT c.id,c.media_id,c.title,c.artist,c.duration_ms,c.category,c.active,c.created_at FROM fynx_music_catalogue c ORDER BY c.created_at DESC`);
      res.set("Cache-Control", "private, no-store");
      return res.json({ tracks: result.rows.map((row) => ({
        id: String(row.id),
        mediaId: String(row.media_id),
        title: row.title,
        artist: row.artist,
        durationMs: Number(row.duration_ms || 0),
        category: row.category,
        active: Boolean(row.active),
        createdAt: row.created_at
      })) });
    } catch (error) {
      console.error('admin music catalogue', error);
      return res.status(500).json({ error: 'music catalogue lookup failed' });
    }
  });

  app.patch('/api/admin/social/music/catalogue/:id', auth, async (req, res) => {
    try {
      const role = await fynxMusicAdminRole(req.user.sub);
      if (role !== 'OWNER') return res.status(403).json({ error: 'FYNX owner access required for music management' });
      await ensureSocialSchema();
      const id = Number(req.params.id);
      const active = req.body?.active === true;
      if (!Number.isSafeInteger(id) || id < 1) return res.status(400).json({ error: 'invalid music track' });
      const client = await pool.connect();
      let result;
      try {
        await client.query('BEGIN');
        result = await client.query('UPDATE fynx_music_catalogue SET active=$2 WHERE id=$1 RETURNING id,active,title', [id, active]);
        if (!result.rows[0]) {
          await client.query('ROLLBACK');
          return res.status(404).json({ error: 'music track not found' });
        }
        await recordMusicAdminActivity(req.user.sub, role, active ? "MUSIC_TRACK_ACTIVATED" : "MUSIC_TRACK_HIDDEN", id, result.rows[0].title, { active }, client);
        await client.query('COMMIT');
      } catch (error) {
        await client.query('ROLLBACK');
        throw error;
      } finally {
        client.release();
      }
      return res.json({ ok: true, active: Boolean(result.rows[0].active) });
    } catch (error) {
      console.error('admin music catalogue status', error);
      return res.status(500).json({ error: 'music catalogue status update failed' });
    }
  });

  app.delete('/api/admin/social/music/catalogue/:id', auth, async (req, res) => {
    try {
      const role = await fynxMusicAdminRole(req.user.sub);
      if (role !== 'OWNER') return res.status(403).json({ error: 'FYNX owner access required for music management' });
      await ensureSocialSchema();
      const id = Number(req.params.id);
      if (!Number.isSafeInteger(id) || id < 1) return res.status(400).json({ error: 'invalid music track' });
      const client = await pool.connect();
      try {
        await client.query('BEGIN');
        const result = await client.query('UPDATE fynx_music_catalogue SET active=FALSE WHERE id=$1 RETURNING id,title', [id]);
        if (!result.rows[0]) {
          await client.query('ROLLBACK');
          return res.status(404).json({ error: 'music track not found' });
        }
        await recordMusicAdminActivity(req.user.sub, role, "MUSIC_TRACK_REMOVED", id, result.rows[0].title, {}, client);
        await client.query('COMMIT');
      } catch (error) {
        await client.query('ROLLBACK');
        throw error;
      } finally {
        client.release();
      }
      return res.json({ ok: true });
    } catch (error) {
      console.error('admin remove music', error);
      return res.status(500).json({ error: 'music track removal failed' });
    }
  });

  // Controlled FYNX music catalogue: ordinary users can read published tracks only.
  app.get('/api/social/music/catalogue', auth, async (req, res) => {
    try {
      await ensureSocialSchema();
      const query = typeof req.query?.q === 'string' ? req.query.q.trim().slice(0, 80) : '';
      const result = await pool.query(
        `SELECT c.id,c.media_id,c.title,c.artist,c.duration_ms
           FROM fynx_music_catalogue c
          WHERE c.active = TRUE
            AND ($1 = '' OR c.title ILIKE '%' || $1 || '%' OR c.artist ILIKE '%' || $1 || '%')
          ORDER BY c.title ASC, c.artist ASC
          LIMIT 100`,
        [query]
      );
      return res.json(result.rows.map((row) => ({
        id: String(row.id),
        mediaId: String(row.media_id),
        title: row.title,
        artist: row.artist,
        durationMs: Number(row.duration_ms || 0)
      })));
    } catch (error) {
      console.error('music catalogue', error);
      return res.status(500).json({ error: 'music catalogue failed' });
    }
  });

  app.get('/api/social/music/media/:id', auth, async (req, res) => {
    try {
      await ensureSocialSchema();
      const mediaId = Number(req.params.id);
      if (!Number.isSafeInteger(mediaId) || mediaId < 1) return res.status(400).json({ error: 'invalid music media' });
      const result = await pool.query(
        `SELECT mm.mime_type,mm.storage_provider,mm.object_key
           FROM fynx_music_catalogue c
           JOIN message_media mm ON mm.id=c.media_id
          WHERE c.media_id=$1 AND c.active=TRUE`,
        [mediaId]
      );
      if (!result.rows[0] || !String(result.rows[0].mime_type || '').toLowerCase().startsWith('audio/')) {
        return res.status(404).json({ error: 'music track not found' });
      }
      if (await redirectStoredMedia(res, result.rows[0], { cacheControl: 'private, max-age=300' })) return;
      const payload = await getCachedMediaPayload(pool, mediaId);
      if (!payload) return res.status(404).json({ error: 'music track not found' });
      res.set('Cache-Control', 'private, max-age=300');
      res.type(payload.mimeType);
      return res.send(payload.data);
    } catch (error) {
      console.error('music catalogue media by id', error);
      return res.status(500).json({ error: 'music preview failed' });
    }
  });

  app.get('/api/social/music/catalogue/:id/media', auth, async (req, res) => {
    try {
      await ensureSocialSchema();
      const catalogueId = Number(req.params.id);
      if (!Number.isSafeInteger(catalogueId) || catalogueId < 1) return res.status(400).json({ error: 'invalid music track' });
      const result = await pool.query(
        `SELECT mm.id AS media_id,mm.mime_type,mm.storage_provider,mm.object_key
           FROM fynx_music_catalogue c
           JOIN message_media mm ON mm.id=c.media_id
          WHERE c.id=$1 AND c.active=TRUE`,
        [catalogueId]
      );
      if (!result.rows[0] || !String(result.rows[0].mime_type || '').toLowerCase().startsWith('audio/')) {
        return res.status(404).json({ error: 'music track not found' });
      }
      if (await redirectStoredMedia(res, result.rows[0], { cacheControl: 'private, max-age=300' })) return;
      const payload = await getCachedMediaPayload(pool, result.rows[0].media_id);
      if (!payload) return res.status(404).json({ error: 'music track not found' });
      res.set('Cache-Control', 'private, max-age=300');
      res.type(payload.mimeType);
      return res.send(payload.data);
    } catch (error) {
      console.error('music catalogue media', error);
      return res.status(500).json({ error: 'music preview failed' });
    }
  });

  // music catalogue selection is server-owned; client metadata is ignored when a track is selected.
  app.post('/api/social/posts',auth,async(req,res)=>{const client=await pool.connect();try{await ensureSocialSchema();const text=typeof req.body?.text==='string'?req.body.text.trim().slice(0,4000):'';const visibility=['PUBLIC','FRIENDS_ONLY','SELECTED_PEOPLE','ONLY_ME'].includes(String(req.body?.visibility||'').toUpperCase())?String(req.body.visibility).toUpperCase():'PUBLIC';const rawAudience=Array.isArray(req.body?.audienceUserIds)?req.body.audienceUserIds.map(String).map(v=>v.trim()).filter(Boolean).slice(0,100):[];const mediaId=req.body?.mediaId==null?null:Number(req.body.mediaId);const mediaType=typeof req.body?.mediaType==='string'?req.body.mediaType.trim().toLowerCase():null;const backgroundKey=typeof req.body?.textBackground==='string'?req.body.textBackground.trim().toUpperCase():'';const location=typeof req.body?.location==='string'?req.body.location.trim().slice(0,160):null;const musicMediaId=req.body?.musicMediaId==null?null:Number(req.body.musicMediaId);let musicTitle=typeof req.body?.musicTitle==='string'?req.body.musicTitle.trim().slice(0,120):null;let musicArtist=typeof req.body?.musicArtist==='string'?req.body.musicArtist.trim().slice(0,120):null;let musicDurationMs=req.body?.musicDurationMs==null?0:Math.max(0,Math.min(Number(req.body.musicDurationMs)||0,86400000));const feelingActivityType=typeof req.body?.feelingActivityType==='string'?req.body.feelingActivityType.trim().toUpperCase():null;const feelingActivity=typeof req.body?.feelingActivity==='string'?req.body.feelingActivity.trim().slice(0,80):null;const allowedFeelingActivityTypes=['FEELING','ACTIVITY'];if(feelingActivityType!=null&&!allowedFeelingActivityTypes.includes(feelingActivityType))return res.status(400).json({error:'invalid feeling or activity type'});if(feelingActivityType!=null&&!feelingActivity)return res.status(400).json({error:'feeling or activity label is required'});const backgroundStyles={OCEAN:[0xFF1565C0,0xFFFFFFFF],VIOLET:[0xFF6A1B9A,0xFFFFFFFF],EMERALD:[0xFF00695C,0xFFFFFFFF],SUNSET:[0xFFE65100,0xFFFFFFFF],CHARCOAL:[0xFF263238,0xFFFFFFFF]};const backgroundStyle=backgroundKey&&backgroundStyles[backgroundKey]?backgroundStyles[backgroundKey]:null;if(!text&&mediaId==null&&musicMediaId==null)return res.status(400).json({error:'post content is required'});if(visibility==='SELECTED_PEOPLE'&&rawAudience.length===0)return res.status(400).json({error:'select at least one person'});if(visibility!=='SELECTED_PEOPLE'&&rawAudience.length)return res.status(400).json({error:'invalid selected audience'});if(mediaId!=null){if(!Number.isInteger(mediaId)||mediaId<1||!['image','video','audio'].includes(mediaType))return res.status(400).json({error:'invalid post media'});const m=await pool.query('SELECT id FROM message_media WHERE id=$1 AND owner_id=$2',[mediaId,req.user.sub]);if(!m.rows[0])return res.status(403).json({error:'media is not owned by this account'})}if(musicMediaId!=null){if(!Number.isInteger(musicMediaId)||musicMediaId<1)return res.status(400).json({error:'invalid music selection'});const m=await pool.query(`SELECT c.id,c.media_id,c.title,c.artist,c.duration_ms,mm.mime_type FROM fynx_music_catalogue c JOIN message_media mm ON mm.id=c.media_id WHERE c.media_id=$1 AND c.active=TRUE`,[musicMediaId]);if(!m.rows[0]||!String(m.rows[0].mime_type||'').toLowerCase().startsWith('audio/'))return res.status(403).json({error:'music selection is not published in the FYNX catalogue'});musicTitle=m.rows[0].title;musicArtist=m.rows[0].artist;musicDurationMs=Number(m.rows[0].duration_ms||0)}if(visibility==='SELECTED_PEOPLE'){const friends=await pool.query(`SELECT CASE WHEN f.user_id=$1 THEN f.friend_id ELSE f.user_id END AS id FROM friendships f WHERE (f.user_id=$1 OR f.friend_id=$1) AND f.status='accepted' AND CASE WHEN f.user_id=$1 THEN f.friend_id ELSE f.user_id END = ANY($2::bigint[])`,[req.user.sub,rawAudience]);if(friends.rows.length!==rawAudience.length)return res.status(403).json({error:'selected audience must contain your accepted friends'});}await client.query('BEGIN');const r=await client.query('INSERT INTO social_posts(author_id,text,visibility,media_id,media_type,music_media_id,music_title,music_artist,music_duration_ms,feeling_activity_type,feeling_activity,text_background,text_background_color,text_foreground_color,location) VALUES($1,$2,$3,$4,$5,$6,$7,$8,$9,$10,$11,$12,$13,$14,$15) RETURNING id',[req.user.sub,text,visibility,mediaId,mediaType,musicMediaId,musicTitle,musicArtist,musicDurationMs,feelingActivityType,feelingActivity,backgroundStyle?.[0] ? backgroundKey : '',backgroundStyle?.[0] ?? null,backgroundStyle?.[1] ?? null,location]);const postId=r.rows[0].id;if(visibility==='SELECTED_PEOPLE')await client.query('INSERT INTO social_post_audience(post_id,user_id) SELECT $1,unnest($2::bigint[])',[postId,rawAudience]);await client.query('COMMIT');if(visibility==='PUBLIC')await notifySocialMentions(pool,{postId,contentId:postId,contentKind:'POST',authorId:req.user.sub,text}).catch(error=>console.error('post mention notification failed',error));res.status(201).json({postId:String(postId)})}catch(e){try{await client.query('ROLLBACK')}catch{}console.error('social create post',e);res.status(500).json({error:'post creation failed'})}finally{client.release()}});
  app.delete('/api/social/posts/:id',auth,async(req,res)=>{try{await ensureSocialSchema();const id=Number(req.params.id);const r=await pool.query('DELETE FROM social_posts WHERE id=$1 AND author_id=$2 RETURNING id',[id,req.user.sub]);if(!r.rows[0])return res.status(404).json({error:'post not found'});res.json({ok:true})}catch(e){res.status(500).json({error:'post deletion failed'})}});
  app.get('/api/social/posts/:id/audience',auth,async(req,res)=>{try{await ensureSocialSchema();const id=Number(req.params.id);const post=(await pool.query('SELECT id,visibility FROM social_posts WHERE id=$1 AND author_id=$2',[id,req.user.sub])).rows[0];if(!post)return res.status(404).json({error:'post not found'});const audience=await pool.query('SELECT user_id FROM social_post_audience WHERE post_id=$1 ORDER BY user_id',[id]);return res.json({visibility:post.visibility,userIds:audience.rows.map(r=>String(r.user_id))});}catch(e){return res.status(500).json({error:'post audience lookup failed'})}});
  app.patch('/api/social/posts/:id',auth,async(req,res)=>{const client=await pool.connect();try{await ensureSocialSchema();const id=Number(req.params.id);const visibility=String(req.body?.visibility||'').toUpperCase();const allowed=['PUBLIC','FRIENDS_ONLY','SELECTED_PEOPLE','ONLY_ME'];if(!allowed.includes(visibility))return res.status(400).json({error:'invalid post audience'});const rawAudience=Array.isArray(req.body?.audienceUserIds)?req.body.audienceUserIds.map(String).map(v=>v.trim()).filter(Boolean).slice(0,100):[];if(visibility==='SELECTED_PEOPLE'&&rawAudience.length===0)return res.status(400).json({error:'select at least one person'});if(visibility!=='SELECTED_PEOPLE'&&rawAudience.length)return res.status(400).json({error:'invalid selected audience'});const owned=(await client.query('SELECT id FROM social_posts WHERE id=$1 AND author_id=$2',[id,req.user.sub])).rows[0];if(!owned)return res.status(404).json({error:'post not found'});if(visibility==='SELECTED_PEOPLE'){const friends=await client.query('SELECT CASE WHEN f.user_id=$1 THEN f.friend_id ELSE f.user_id END AS id FROM friendships f WHERE (f.user_id=$1 OR f.friend_id=$1) AND f.status=\'accepted\' AND CASE WHEN f.user_id=$1 THEN f.friend_id ELSE f.user_id END = ANY($2::bigint[])',[req.user.sub,rawAudience]);if(friends.rows.length!==rawAudience.length)return res.status(403).json({error:'selected audience must contain your accepted friends'});}await client.query('BEGIN');await client.query('UPDATE social_posts SET visibility=$2 WHERE id=$1 AND author_id=$3',[id,visibility,req.user.sub]);await client.query('DELETE FROM social_post_audience WHERE post_id=$1',[id]);if(visibility==='SELECTED_PEOPLE')await client.query('INSERT INTO social_post_audience(post_id,user_id) SELECT $1,unnest($2::bigint[])',[id,rawAudience]);await client.query('COMMIT');return res.json({ok:true,postId:String(id),visibility});}catch(e){try{await client.query('ROLLBACK')}catch{}console.error('social update post audience',e);return res.status(500).json({error:'post audience update failed'});}finally{client.release();}});

  app.post('/api/social/posts/:id/like',auth,async(req,res)=>{try{await ensureSocialSchema();const id=Number(req.params.id);if(!Number.isInteger(id)||!(await visibleSocialPost(id,req.user.sub)))return res.status(404).json({error:'post not found'});const desired=typeof req.body?.liked==='boolean'?req.body.liked:null;const x=await pool.query('SELECT 1 FROM social_post_likes WHERE post_id=$1 AND user_id=$2',[id,req.user.sub]);if(desired===true)await pool.query('INSERT INTO social_post_likes(post_id,user_id) VALUES($1,$2) ON CONFLICT DO NOTHING',[id,req.user.sub]);else if(desired===false)await pool.query('DELETE FROM social_post_likes WHERE post_id=$1 AND user_id=$2',[id,req.user.sub]);else if(x.rowCount)await pool.query('DELETE FROM social_post_likes WHERE post_id=$1 AND user_id=$2',[id,req.user.sub]);else await pool.query('INSERT INTO social_post_likes(post_id,user_id) VALUES($1,$2) ON CONFLICT DO NOTHING',[id,req.user.sub]);const state=await pool.query('SELECT EXISTS(SELECT 1 FROM social_post_likes WHERE post_id=$1 AND user_id=$2) liked,(SELECT COUNT(*)::int FROM social_post_likes WHERE post_id=$1) like_count',[id,req.user.sub]);res.json({liked:Boolean(state.rows[0]?.liked),likeCount:Number(state.rows[0]?.like_count||0)})}catch(e){res.status(500).json({error:'like failed'})}});
  app.get('/api/social/posts/:id/likes',auth,async(req,res)=>{try{await ensureSocialSchema();const id=Number(req.params.id);if(!(await visibleSocialPost(id,req.user.sub)))return res.status(404).json({error:'post not found'});const r=await pool.query('SELECT u.id,u.username,u.display_name FROM social_post_likes l JOIN users u ON u.id=l.user_id WHERE l.post_id=$1 ORDER BY l.created_at DESC LIMIT 100',[id]);res.json({users:r.rows.map(x=>({id:String(x.id),username:x.username,displayName:x.display_name}))})}catch(e){res.status(500).json({error:'likes lookup failed'})}});
  app.get('/api/social/posts/:id/comments',auth,async(req,res)=>{try{await ensureSocialSchema();const id=Number(req.params.id);if(!(await visibleSocialPost(id,req.user.sub)))return res.status(404).json({error:'post not found'});const r=await pool.query('SELECT c.id,c.text,EXTRACT(EPOCH FROM c.created_at)*1000 timestamp,u.id author_id,u.username,u.display_name FROM social_post_comments c JOIN users u ON u.id=c.author_id WHERE c.post_id=$1 ORDER BY c.created_at ASC LIMIT 200',[id]);res.json({comments:r.rows.map(x=>({id:String(x.id),text:x.text,timestamp:Number(x.timestamp),authorId:String(x.author_id),authorUsername:x.username,authorDisplayName:x.display_name}))})}catch(e){res.status(500).json({error:'comments lookup failed'})}});
  app.post('/api/social/posts/:id/comments',auth,async(req,res)=>{try{await ensureSocialSchema();const id=Number(req.params.id);const text=typeof req.body?.text==='string'?req.body.text.trim().slice(0,1000):'';if(!text)return res.status(400).json({error:'comment text is required'});if(!(await visibleSocialPost(id,req.user.sub)))return res.status(404).json({error:'post not found'});const r=await pool.query('INSERT INTO social_post_comments(post_id,author_id,text) VALUES($1,$2,$3) RETURNING id,EXTRACT(EPOCH FROM created_at)*1000 timestamp',[id,req.user.sub,text]);const u=await pool.query('SELECT username,display_name FROM users WHERE id=$1',[req.user.sub]);await notifySocialMentions(pool,{postId:id,contentId:r.rows[0].id,contentKind:'COMMENT',authorId:req.user.sub,text}).catch(error=>console.error('comment mention notification failed',error));res.status(201).json({comment:{id:String(r.rows[0].id),text,timestamp:Number(r.rows[0].timestamp),authorId:String(req.user.sub),authorUsername:u.rows[0]?.username||'',authorDisplayName:u.rows[0]?.display_name||''}})}catch(e){res.status(500).json({error:'comment failed'})}});
  app.post('/api/social/follow/:username',auth,async(req,res)=>{try{await ensureSocialSchema();const u=await findUserByUsername(req.params.username.trim().toLowerCase().replace(/^@+/,''));if(!u)return res.status(404).json({error:'user not found'});if(String(u.id)===String(req.user.sub))return res.status(400).json({error:'cannot follow yourself'});const b=await pool.query('SELECT 1 FROM blocks WHERE (blocker_id=$1 AND blocked_id=$2) OR (blocker_id=$2 AND blocked_id=$1)',[req.user.sub,u.id]);if(b.rowCount)return res.status(403).json({error:'follow unavailable'});const inserted=await pool.query('INSERT INTO social_follows(follower_id,followed_id) VALUES($1,$2) ON CONFLICT DO NOTHING RETURNING follower_id,followed_id',[req.user.sub,u.id]);if(inserted.rowCount){const follower=await pool.query('SELECT username FROM users WHERE id=$1 LIMIT 1',[req.user.sub]);const sourceUsername=follower.rows[0]?.username||null;await queueFynxNotification(pool,{userId:u.id,type:'FOLLOW',title:`@${sourceUsername||'A FYNX user'} followed you`,message:'You have a new follower.',targetId:String(req.user.sub),sourceUsername,route:`fynx://profile/${encodeURIComponent(sourceUsername||'')}`,notificationId:`follow-${req.user.sub}-${u.id}`});}res.set('Cache-Control','no-store');res.status(201).json({following:true})}catch(e){res.status(500).json({error:'follow failed'})}});
  app.delete('/api/social/follow/:username',auth,async(req,res)=>{try{await ensureSocialSchema();const u=await findUserByUsername(req.params.username.trim().toLowerCase().replace(/^@+/,''));if(!u)return res.status(404).json({error:'user not found'});await pool.query('DELETE FROM social_follows WHERE follower_id=$1 AND followed_id=$2',[req.user.sub,u.id]);res.json({following:false})}catch(e){res.status(500).json({error:'unfollow failed'})}});
  app.get('/api/social/media/:id',auth,async(req,res)=>{try{await ensureSocialSchema();const id=Number(req.params.id);if(!Number.isInteger(id)||id<1)return res.status(400).json({error:'invalid media id'});const r=await pool.query(`SELECT mm.mime_type,mm.storage_provider,mm.object_key FROM message_media mm JOIN social_posts p ON p.media_id=mm.id WHERE mm.id=$1 AND (p.author_id=$2 OR p.media_id=$1 AND p.visibility='PUBLIC' OR p.music_media_id=$1 AND p.visibility='PUBLIC' OR p.visibility='PUBLIC' OR (p.visibility='ONLY_ME' AND p.author_id=$2) OR (p.visibility='FRIENDS_ONLY' AND EXISTS(SELECT 1 FROM friendships f WHERE ((f.user_id=p.author_id AND f.friend_id=$2) OR (f.user_id=$2 AND f.friend_id=p.author_id)) AND f.status='accepted')) OR (p.visibility='SELECTED_PEOPLE' AND EXISTS(SELECT 1 FROM social_post_audience a WHERE a.post_id=p.id AND a.user_id=$2) AND EXISTS(SELECT 1 FROM friendships af WHERE ((af.user_id=p.author_id AND af.friend_id=$2) OR (af.user_id=$2 AND af.friend_id=p.author_id)) AND af.status='accepted'))) AND NOT EXISTS(SELECT 1 FROM blocks b WHERE (b.blocker_id=$2 AND b.blocked_id=p.author_id) OR (b.blocker_id=p.author_id AND b.blocked_id=$2)) LIMIT 1`,[id,req.user.sub]);if(!r.rows[0])return res.status(404).json({error:'media not found'});if(await redirectStoredMedia(res,r.rows[0],{cacheControl:'private, max-age=300'}))return;const payload=await getCachedMediaPayload(pool,id);if(!payload)return res.status(404).json({error:'media not found'});res.set('Cache-Control','private,max-age=300');res.type(payload.mimeType);return res.send(payload.data)}catch(e){res.status(500).json({error:'social media fetch failed'})}});

}
