import crypto from "node:crypto";
import { ensureMarketplaceSchemaForPool } from "./marketplaceSchema.js";
import { ensureMarketplaceShopProfileSchema } from "./marketplaceShopProfiles.js";

export function registerDiscoveryRoutes({ app, pool, auth }) {
  let schemaPromise;
  const ensureSchema = async () => {
    if (!schemaPromise) schemaPromise = (async () => {
      // Discovery events reference marketplace_listings, so initialize listings first.
      await ensureMarketplaceSchemaForPool(pool);
      return pool.query(`
      CREATE TABLE IF NOT EXISTS fynx_discovery_events (
        id BIGSERIAL PRIMARY KEY,
        user_id BIGINT NOT NULL REFERENCES users(id) ON DELETE CASCADE,
        event_type TEXT NOT NULL CHECK (event_type IN ('VIEW','LIKE','COMMENT','SHARE','SAVE','FOLLOW','PROFILE_VIEW','PRODUCT_CLICK','MESSAGE','PURCHASE','INTERESTED','NOT_INTERESTED','REPORT')),
        post_id BIGINT REFERENCES social_posts(id) ON DELETE CASCADE,
        listing_id BIGINT REFERENCES marketplace_listings(id) ON DELETE CASCADE,
        target_user_id BIGINT REFERENCES users(id) ON DELETE SET NULL,
        session_id TEXT,
        metadata JSONB NOT NULL DEFAULT '{}'::jsonb,
        created_at TIMESTAMPTZ NOT NULL DEFAULT NOW()
      );
      ALTER TABLE fynx_discovery_events DROP CONSTRAINT IF EXISTS fynx_discovery_events_event_type_check;
      ALTER TABLE fynx_discovery_events ADD CONSTRAINT fynx_discovery_events_event_type_check
        CHECK (event_type IN ('VIEW','LIKE','COMMENT','SHARE','SAVE','FOLLOW','PROFILE_VIEW','PRODUCT_CLICK','MESSAGE','PURCHASE','INTERESTED','NOT_INTERESTED','REPORT','WATCH_TIME','VIDEO_COMPLETE','REPLAY'));
      CREATE INDEX IF NOT EXISTS fynx_discovery_events_user_idx ON fynx_discovery_events(user_id, created_at DESC);
      CREATE INDEX IF NOT EXISTS fynx_discovery_events_post_idx ON fynx_discovery_events(post_id, created_at DESC);
      CREATE INDEX IF NOT EXISTS fynx_discovery_events_listing_idx ON fynx_discovery_events(listing_id, created_at DESC);
      CREATE INDEX IF NOT EXISTS fynx_discovery_events_type_idx ON fynx_discovery_events(event_type, created_at DESC);
    `);
    })().catch((error) => { schemaPromise = undefined; throw error; });
    return schemaPromise;
  };

  const cleanText = (value, max) => typeof value === "string" ? value.trim().slice(0, max) : "";
  const validPostId = (value) => Number.isInteger(Number(value)) && Number(value) > 0 ? Number(value) : null;
  const validListingId = (value) => Number.isInteger(Number(value)) && Number(value) > 0 ? Number(value) : null;
  const marketplaceMediaTypesProjection = `ARRAY(
    SELECT COALESCE(mm.mime_type, '')
    FROM jsonb_array_elements_text(
      CASE WHEN jsonb_typeof(l.media_ids) = 'array' THEN l.media_ids ELSE '[]'::jsonb END
    ) WITH ORDINALITY AS listing_media(media_id, ord)
    LEFT JOIN message_media mm ON mm.id = CASE WHEN listing_media.media_id ~ '^[0-9]{1,18}$' THEN listing_media.media_id::bigint ELSE NULL END
    ORDER BY listing_media.ord
  ) AS media_types`;

  app.post("/api/discovery/events", auth, async (req, res) => {
    try {
      await ensureSchema();
      const allowed = new Set(['VIEW','LIKE','COMMENT','SHARE','SAVE','FOLLOW','PROFILE_VIEW','PRODUCT_CLICK','MESSAGE','PURCHASE','INTERESTED','NOT_INTERESTED','REPORT','WATCH_TIME','VIDEO_COMPLETE','REPLAY']);
      const eventType = cleanText(req.body?.eventType, 32).toUpperCase();
      if (!allowed.has(eventType)) return res.status(400).json({ error: "invalid discovery event" });
      const postId = req.body?.postId == null ? null : validPostId(req.body.postId);
      const listingId = req.body?.listingId == null ? null : validListingId(req.body.listingId);
      const targetUserId = req.body?.targetUserId == null ? null : validPostId(req.body.targetUserId);
      if (req.body?.postId != null && !postId) return res.status(400).json({ error: "invalid post id" });
      if (req.body?.listingId != null && !listingId) return res.status(400).json({ error: "invalid listing id" });
      if (req.body?.targetUserId != null && !targetUserId) return res.status(400).json({ error: "invalid target user id" });
      const sessionId = cleanText(req.body?.sessionId, 120) || crypto.randomUUID();
      const metadata = req.body?.metadata && typeof req.body.metadata === "object" && !Array.isArray(req.body.metadata) ? req.body.metadata : {};
      if (["WATCH_TIME", "VIDEO_COMPLETE", "REPLAY"].includes(eventType)) {
        await ensureSocialInteractionSchema();
        if (!postId || !(await visiblePost(postId, req.user.sub))) return res.status(404).json({ error: "post not found" });
        if (eventType === "WATCH_TIME") {
          const durationMs = Number(metadata.durationMs);
          if (!Number.isFinite(durationMs) || durationMs < 250 || durationMs > 10000) return res.status(400).json({ error: "invalid watch duration" });
          const recent = await pool.query("SELECT COUNT(*)::int AS count FROM fynx_discovery_events WHERE user_id=$1 AND post_id=$2 AND session_id=$3 AND event_type='WATCH_TIME' AND created_at>NOW()-INTERVAL '60 seconds'", [req.user.sub, postId, sessionId]);
          if (Number(recent.rows[0]?.count || 0) >= 8) return res.status(429).json({ error: "watch event rate exceeded" });
          metadata.durationMs = Math.round(durationMs);
        } else {
          const recent = await pool.query("SELECT COUNT(*)::int AS count FROM fynx_discovery_events WHERE user_id=$1 AND post_id=$2 AND session_id=$3 AND event_type=$4 AND created_at>NOW()-INTERVAL '24 hours'", [req.user.sub, postId, sessionId, eventType]);
          if (Number(recent.rows[0]?.count || 0) >= 20) return res.status(429).json({ error: "playback event rate exceeded" });
        }
      }
      await pool.query(
        `INSERT INTO fynx_discovery_events(user_id,event_type,post_id,listing_id,target_user_id,session_id,metadata) VALUES($1,$2,$3,$4,$5,$6,$7::jsonb)`,
        [req.user.sub, eventType, postId, listingId, targetUserId, sessionId, JSON.stringify(metadata)]
      );
      return res.status(201).json({ ok: true, sessionId });
    } catch (error) {
      console.error("discovery event", error);
      return res.status(500).json({ error: "discovery event failed" });
    }
  });

  app.get("/api/discovery/trending", auth, async (req, res) => {
    try {
      await ensureSchema();
      await ensureSocialInteractionSchema();
      const limit = Math.min(Math.max(Number(req.query?.limit) || 20, 1), 50);
      const offset = Math.min(Math.max(Number(req.query?.offset) || 0, 0), 1000000);
      const result = await pool.query(`
        SELECT p.id,
               p.author_id,
               u.username AS author_username,
               u.display_name AS author_display_name,
               p.text,
               p.visibility,
               COALESCE(discovery_video.media_id, p.media_id) AS media_id,
               CASE WHEN discovery_video.media_id IS NOT NULL THEN 'video' ELSE p.media_type END AS media_type,
               EXTRACT(EPOCH FROM p.created_at) * 1000 AS timestamp,
               COALESCE(l.likes,0) AS like_count,
               COALESCE(c.comments,0) AS comment_count,
               EXISTS (SELECT 1 FROM social_post_likes mine WHERE mine.post_id=p.id AND mine.user_id=$1) AS liked_by_current_user,
               EXISTS (SELECT 1 FROM social_saved_posts mine_saved WHERE mine_saved.post_id=p.id AND mine_saved.user_id=$1) AS saved_by_current_user,
               EXISTS (SELECT 1 FROM social_follows mine_follow WHERE mine_follow.follower_id=$1 AND mine_follow.followed_id=p.author_id) AS followed_by_current_user,
               COALESCE(e.shares,0) AS share_count,
               COALESCE(saved.saves,0) AS save_count,
               (COALESCE(l.likes,0) * 3 + COALESCE(c.comments,0) * 5 + COALESCE(e.shares,0) * 7 + COALESCE(saved.saves,0) * 6
                 + LEAST(COALESCE(watch.watch_seconds,0), 3600) * 0.08
                 + LEAST(COALESCE(watch.completions,0), 100) * 2
                 + LEAST(COALESCE(watch.replays,0), 100) * 0.5
                 - LEAST(COALESCE(report.reporters,0), 20) * 8)
                 * EXP(-GREATEST(EXTRACT(EPOCH FROM (NOW()-p.created_at))/3600.0,0)/48.0) AS discovery_score
        FROM social_posts p
        JOIN users u ON u.id=p.author_id
        LEFT JOIN LATERAL (
          SELECT spm.media_id
          FROM social_post_media spm
          WHERE spm.post_id=p.id AND spm.media_type='video'
          ORDER BY spm.position ASC
          LIMIT 1
        ) discovery_video ON TRUE
        LEFT JOIN (SELECT post_id,COUNT(*) likes FROM social_post_likes GROUP BY post_id) l ON l.post_id=p.id
        LEFT JOIN (SELECT post_id,COUNT(*) comments FROM social_post_comments GROUP BY post_id) c ON c.post_id=p.id
        LEFT JOIN (
          SELECT post_id,
                 COUNT(*) FILTER (WHERE event_type='SHARE') shares,
                 COUNT(*) FILTER (WHERE event_type='SAVE') saves
          FROM fynx_discovery_events GROUP BY post_id
        ) e ON e.post_id=p.id
        LEFT JOIN (SELECT post_id,COUNT(*)::int AS saves FROM social_saved_posts GROUP BY post_id) saved ON saved.post_id=p.id
        LEFT JOIN LATERAL (
          SELECT
            COALESCE((SELECT SUM(daily_user_watch_ms) / 1000.0 FROM (
              SELECT user_id, created_at::date AS watch_day,
                LEAST(SUM(CASE WHEN metadata->>'durationMs' ~ '^[0-9]{1,5}$' THEN (metadata->>'durationMs')::int ELSE 0 END), 120000) AS daily_user_watch_ms
              FROM fynx_discovery_events wt
              WHERE wt.post_id=p.id AND wt.event_type='WATCH_TIME' AND wt.created_at>NOW()-INTERVAL '7 days'
              GROUP BY user_id, created_at::date
            ) bounded_watch),0) AS watch_seconds,
            (SELECT COUNT(DISTINCT user_id) FROM fynx_discovery_events dc
              WHERE dc.post_id=p.id AND dc.event_type='VIDEO_COMPLETE' AND dc.created_at>NOW()-INTERVAL '7 days') AS completions,
            (SELECT COUNT(DISTINCT user_id) FROM fynx_discovery_events rp
              WHERE rp.post_id=p.id AND rp.event_type='REPLAY' AND rp.created_at>NOW()-INTERVAL '7 days') AS replays
        ) watch ON TRUE
        LEFT JOIN LATERAL (
          SELECT COUNT(DISTINCT user_id)::int AS reporters FROM fynx_discovery_events
          WHERE post_id=p.id AND event_type='REPORT' AND created_at>NOW()-INTERVAL '30 days'
        ) report ON TRUE
        WHERE p.visibility='PUBLIC'
          AND (p.media_type='video' OR discovery_video.media_id IS NOT NULL)
          AND NOT EXISTS (SELECT 1 FROM blocks b WHERE (b.blocker_id=$1 AND b.blocked_id=p.author_id) OR (b.blocker_id=p.author_id AND b.blocked_id=$1))
          AND p.author_id<>$1
          AND NOT EXISTS (SELECT 1 FROM fynx_discovery_events n WHERE n.user_id=$1 AND n.post_id=p.id AND n.event_type='NOT_INTERESTED' AND n.created_at > NOW()-INTERVAL '30 days')
        ORDER BY discovery_score DESC, p.created_at DESC, p.id DESC
        LIMIT $2 OFFSET $3
      `, [req.user.sub, limit + 1, offset]);
      const hasMore = result.rows.length > limit;
      const rows = hasMore ? result.rows.slice(0, limit) : result.rows;
      res.set('Cache-Control', 'private, max-age=15, stale-while-revalidate=30');
      return res.json({
        posts: rows.map((row) => ({
          id: String(row.id), authorId: String(row.author_id), authorUsername: row.author_username,
          authorDisplayName: row.author_display_name, text: row.text, visibility: row.visibility,
          mediaId: row.media_id == null ? null : String(row.media_id), mediaType: row.media_type || null,
          mediaUrl: row.media_id == null ? null : `/api/social/media/${row.media_id}`, timestamp: Number(row.timestamp), likeCount: Number(row.like_count),
          commentCount: Number(row.comment_count), shareCount: Number(row.share_count), saveCount: Number(row.save_count),
          likedByCurrentUser: Boolean(row.liked_by_current_user),
          savedByCurrentUser: Boolean(row.saved_by_current_user),
          followedByCurrentUser: Boolean(row.followed_by_current_user), isDiscovery: true,
          discoveryScore: Number(row.discovery_score || 0)
        })),
        hasMore
      });
    } catch (error) {
      console.error("trending feed", error);
      return res.status(500).json({ error: "trending feed unavailable" });
    }
  });

  app.get("/api/marketplace/discovery", auth, async (req, res) => {
    try {
      await ensureSchema();
      await ensureMarketplaceShopProfileSchema(pool);
      const limit = Math.min(Math.max(Number(req.query?.limit) || 30, 1), 60);
      const offset = Math.min(Math.max(Number(req.query?.offset) || 0, 0), 1000000);
      const q = cleanText(req.query?.q, 80);
      const category = cleanText(req.query?.category, 40);
      const location = cleanText(req.query?.location, 160);
      const params = [req.user.sub];
      const where = ["l.active=TRUE", "GREATEST(0,l.quantity-COALESCE(l.reserved_quantity,0))>0", "UPPER(COALESCE(l.currency,'')) IN ('NGN','USD')", "NOT EXISTS (SELECT 1 FROM blocks b WHERE (b.blocker_id=$1 AND b.blocked_id=l.seller_id) OR (b.blocked_id=$1 AND b.blocker_id=l.seller_id))"];
      if (q) { params.push(`%${q}%`); const n=params.length; where.push("(l.title ILIKE $" + n + " OR l.description ILIKE $" + n + " OR COALESCE(l.category,'') ILIKE $" + n + " OR COALESCE(l.store_name,'') ILIKE $" + n + " OR COALESCE(shop.shop_name,'') ILIKE $" + n + " OR u.username ILIKE $" + n + " OR u.display_name ILIKE $" + n + ")"); }
      if (category && category.toLowerCase() !== "all") { params.push(category); where.push("l.category=$" + params.length); }
      if (location) { params.push(`%${location}%`); where.push("l.location ILIKE $" + params.length); }
      params.push(limit + 1, offset);
      const limitPlaceholder = "$" + (params.length - 1);
      const offsetPlaceholder = "$" + params.length;
      const result = await pool.query(`
        SELECT l.id,l.seller_id,u.username seller_username,u.display_name seller_display_name,COALESCE(NULLIF(shop.shop_name, ''), NULLIF(l.store_name, ''), '') AS store_name,l.title,l.description,l.price,l.original_price,l.currency,l.category,l.condition,l.quantity,GREATEST(0,l.quantity-COALESCE(l.reserved_quantity,0)) AS available_quantity,l.location,l.delivery_available,l.pickup_available,l.delivery_fee,l.media_ids,${marketplaceMediaTypesProjection},l.created_at,
          COALESCE(product_reviews.review_count,0)::INTEGER AS product_review_count,
          COALESCE(product_reviews.average_rating,0)::NUMERIC(4,2) AS product_average_rating,
          EXISTS (SELECT 1 FROM marketplace_listing_price_history ph WHERE ph.listing_id=l.id AND ph.current_price=l.price AND ph.previous_price>ph.current_price AND ph.changed_at>NOW()-INTERVAL '30 days') AS price_drop,
          (COALESCE((SELECT COUNT(*) FROM marketplace_orders o WHERE o.listing_id=l.id AND o.status IN ('PAID','SHIPPED','DELIVERED','INSPECTION','COMPLETED')),0)*8
           + COALESCE((SELECT COUNT(*) FROM fynx_discovery_events e WHERE e.listing_id=l.id AND e.event_type='PRODUCT_CLICK' AND e.created_at>NOW()-INTERVAL '14 days'),0)*2
           + GREATEST(0, 72-EXTRACT(EPOCH FROM (NOW()-l.created_at))/3600.0)) AS discovery_score
        FROM marketplace_listings l JOIN users u ON u.id=l.seller_id
        LEFT JOIN marketplace_shop_profiles shop ON shop.seller_id=l.seller_id
        LEFT JOIN LATERAL (SELECT COUNT(*)::INTEGER AS review_count,COALESCE(AVG(r.rating),0)::NUMERIC(4,2) AS average_rating FROM marketplace_product_reviews r WHERE r.listing_id=l.id) product_reviews ON TRUE
        WHERE ${where.join(" AND ")}
        ORDER BY discovery_score DESC,l.created_at DESC,l.id DESC LIMIT ${limitPlaceholder} OFFSET ${offsetPlaceholder}
      `, params);
      const hasMore = result.rows.length > limit;
      const rows = hasMore ? result.rows.slice(0, limit) : result.rows;
      return res.json({ listings: rows.map((row) => ({ ...row, id:String(row.id), seller_id:String(row.seller_id), price:Number(row.price), original_price:row.original_price==null?null:Number(row.original_price), product_average_rating:Number(row.product_average_rating||0), product_review_count:Number(row.product_review_count||0), price_drop:Boolean(row.price_drop), delivery_fee:row.delivery_fee==null?null:Number(row.delivery_fee), media_ids:Array.isArray(row.media_ids)?row.media_ids.map(String):[], media_types:Array.isArray(row.media_types)?row.media_types.map(String):[], discovery_score:Number(row.discovery_score||0) })), hasMore });
    } catch (error) {
      console.error("marketplace discovery", error);
      return res.status(500).json({ error: "marketplace discovery unavailable" });
    }
  });

  app.get("/api/marketplace/listing/:id", auth, async (req, res) => {
    try {
      await ensureMarketplaceShopProfileSchema(pool);
      const listingId = validListingId(req.params?.id);
      if (!listingId) return res.status(400).json({ error: "invalid listing id" });
      const result = await pool.query(`
        SELECT l.id,l.seller_id,u.username seller_username,u.display_name seller_display_name,COALESCE(NULLIF(shop.shop_name, ''), NULLIF(l.store_name, ''), '') AS store_name,l.title,l.description,l.price,l.original_price,l.currency,l.category,l.condition,l.quantity,GREATEST(0,l.quantity-COALESCE(l.reserved_quantity,0)) AS available_quantity,l.location,l.delivery_available,l.pickup_available,l.delivery_fee,l.media_ids,${marketplaceMediaTypesProjection},l.active,l.created_at,
          COALESCE(product_reviews.review_count,0)::INTEGER AS product_review_count,
          COALESCE(product_reviews.average_rating,0)::NUMERIC(4,2) AS product_average_rating,
          EXISTS (SELECT 1 FROM marketplace_listing_price_history ph WHERE ph.listing_id=l.id AND ph.current_price=l.price AND ph.previous_price>ph.current_price AND ph.changed_at>NOW()-INTERVAL '30 days') AS price_drop
        FROM marketplace_listings l
        JOIN users u ON u.id=l.seller_id
        LEFT JOIN marketplace_shop_profiles shop ON shop.seller_id=l.seller_id
        LEFT JOIN LATERAL (SELECT COUNT(*)::INTEGER AS review_count,COALESCE(AVG(r.rating),0)::NUMERIC(4,2) AS average_rating FROM marketplace_product_reviews r WHERE r.listing_id=l.id) product_reviews ON TRUE
        WHERE l.id=$1 AND UPPER(COALESCE(l.currency,'')) IN ('NGN','USD')
          AND NOT EXISTS (SELECT 1 FROM blocks b WHERE (b.blocker_id=$2 AND b.blocked_id=l.seller_id) OR (b.blocker_id=l.seller_id AND b.blocked_id=$2))
        LIMIT 1
      `, [listingId, req.user.sub]);
      if (!result.rows[0]) return res.status(404).json({ error: "listing not found" });
      const row = result.rows[0];
      if (!row.active || Number(row.quantity) <= 0) return res.status(404).json({ error: "listing unavailable" });
      return res.json({ listing: {
        id:String(row.id), seller_id:String(row.seller_id), seller_username:row.seller_username,
        seller_display_name:row.seller_display_name, store_name:row.store_name, title:row.title,
        description:row.description, price:Number(row.price), original_price:row.original_price==null?null:Number(row.original_price), product_average_rating:Number(row.product_average_rating||0), product_review_count:Number(row.product_review_count||0), price_drop:Boolean(row.price_drop), currency:row.currency,
        condition:row.condition, quantity:Number(row.quantity), location:row.location,
        delivery_available:Boolean(row.delivery_available), pickup_available:Boolean(row.pickup_available),
        delivery_fee:row.delivery_fee == null ? null : Number(row.delivery_fee),
        media_ids:Array.isArray(row.media_ids) ? row.media_ids.map(String) : [], media_types:Array.isArray(row.media_types) ? row.media_types.map(String) : [], active:Boolean(row.active)
      }});
    } catch (error) {
      console.error("marketplace exact listing", error);
      return res.status(500).json({ error: "marketplace listing unavailable" });
    }
  });

  // Home Batch 4: durable save/repost state. Unlike discovery analytics, these
  // tables represent actual user intent and are idempotent per account/post.
  const ensureSocialInteractionSchema = async () => {
    await pool.query(`
      CREATE TABLE IF NOT EXISTS social_saved_posts (
        post_id BIGINT NOT NULL REFERENCES social_posts(id) ON DELETE CASCADE,
        user_id BIGINT NOT NULL REFERENCES users(id) ON DELETE CASCADE,
        created_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
        PRIMARY KEY (post_id, user_id)
      );
      CREATE INDEX IF NOT EXISTS social_saved_posts_user_idx ON social_saved_posts(user_id, created_at DESC);
      CREATE TABLE IF NOT EXISTS social_post_audience (
        post_id BIGINT NOT NULL REFERENCES social_posts(id) ON DELETE CASCADE,
        user_id BIGINT NOT NULL REFERENCES users(id) ON DELETE CASCADE,
        created_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
        PRIMARY KEY (post_id, user_id)
      );
      CREATE INDEX IF NOT EXISTS social_post_audience_user_idx ON social_post_audience(user_id, created_at DESC);
      CREATE TABLE IF NOT EXISTS social_post_reposts (
        post_id BIGINT NOT NULL REFERENCES social_posts(id) ON DELETE CASCADE,
        user_id BIGINT NOT NULL REFERENCES users(id) ON DELETE CASCADE,
        created_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
        PRIMARY KEY (post_id, user_id)
      );
      CREATE INDEX IF NOT EXISTS social_post_reposts_post_idx ON social_post_reposts(post_id, created_at DESC);
      CREATE INDEX IF NOT EXISTS social_post_reposts_user_idx ON social_post_reposts(user_id, created_at DESC);
      ALTER TABLE social_posts ADD COLUMN IF NOT EXISTS quoted_post_id BIGINT REFERENCES social_posts(id) ON DELETE SET NULL;
    `);
  };

  const visiblePost = async (postId, userId) => {
    await ensureSchema();
    const result = await pool.query(`
      SELECT 1 FROM social_posts p
       WHERE p.id=$1
         AND (p.author_id=$2 OR p.visibility='PUBLIC'
           OR (p.visibility='ONLY_ME' AND p.author_id=$2)
           OR (p.visibility='FRIENDS_ONLY' AND EXISTS (SELECT 1 FROM friendships f WHERE ((f.user_id=p.author_id AND f.friend_id=$2) OR (f.user_id=$2 AND f.friend_id=p.author_id)) AND f.status='accepted'))
           OR (p.visibility='SELECTED_PEOPLE'
             AND EXISTS (SELECT 1 FROM social_post_audience a WHERE a.post_id=p.id AND a.user_id=$2)
             AND EXISTS (SELECT 1 FROM friendships af WHERE ((af.user_id=p.author_id AND af.friend_id=$2) OR (af.user_id=$2 AND af.friend_id=p.author_id)) AND af.status='accepted')))
         AND NOT EXISTS (SELECT 1 FROM blocks b WHERE (b.blocker_id=$2 AND b.blocked_id=p.author_id) OR (b.blocker_id=p.author_id AND b.blocked_id=$2))
       LIMIT 1
    `, [postId, userId]);
    return Boolean(result.rows[0]);
  };

  app.post("/api/social/posts/:id/save", auth, async (req, res) => {
    try {
      await ensureSocialInteractionSchema();
      const postId = validPostId(req.params?.id);
      if (!postId || !(await visiblePost(postId, req.user.sub))) return res.status(404).json({ error: "post not found" });
      await pool.query("INSERT INTO social_saved_posts(post_id,user_id) VALUES($1,$2) ON CONFLICT DO NOTHING", [postId, req.user.sub]);
      const count = await pool.query("SELECT COUNT(*)::int AS count FROM social_saved_posts WHERE post_id=$1", [postId]);
      return res.json({ saved: true, savedCount: Number(count.rows[0]?.count || 0) });
    } catch (error) { console.error("save social post", error); return res.status(500).json({ error: "save failed" }); }
  });

  app.delete("/api/social/posts/:id/save", auth, async (req, res) => {
    try {
      await ensureSocialInteractionSchema();
      const postId = validPostId(req.params?.id);
      if (!postId || !(await visiblePost(postId, req.user.sub))) return res.status(404).json({ error: "post not found" });
      await pool.query("DELETE FROM social_saved_posts WHERE post_id=$1 AND user_id=$2", [postId, req.user.sub]);
      const count = await pool.query("SELECT COUNT(*)::int AS count FROM social_saved_posts WHERE post_id=$1", [postId]);
      return res.json({ saved: false, savedCount: Number(count.rows[0]?.count || 0) });
    } catch (error) { console.error("unsave social post", error); return res.status(500).json({ error: "unsave failed" }); }
  });

  app.get("/api/social/saved", auth, async (req, res) => {
    try {
      await ensureSocialInteractionSchema();
      const limit = Math.min(Math.max(Number(req.query?.limit) || 30, 1), 100);
      const offset = Math.max(Number(req.query?.offset) || 0, 0);
      const result = await pool.query(`
        SELECT p.id,p.author_id,u.username author_username,u.display_name author_display_name,p.text,p.visibility,p.media_id,p.media_type,EXTRACT(EPOCH FROM p.created_at)*1000 timestamp,sp.created_at saved_at,
               COALESCE(l.likes,0) AS like_count, COALESCE(c.comments,0) AS comment_count,
               EXISTS (SELECT 1 FROM social_post_likes mine WHERE mine.post_id=p.id AND mine.user_id=$1) AS liked_by_current_user
        FROM social_saved_posts sp JOIN social_posts p ON p.id=sp.post_id JOIN users u ON u.id=p.author_id
        LEFT JOIN (SELECT post_id,COUNT(*)::int AS likes FROM social_post_likes GROUP BY post_id) l ON l.post_id=p.id
        LEFT JOIN (SELECT post_id,COUNT(*)::int AS comments FROM social_post_comments GROUP BY post_id) c ON c.post_id=p.id
        WHERE sp.user_id=$1 AND (${`p.author_id=$1 OR p.visibility='PUBLIC'`} OR (p.visibility='FRIENDS_ONLY' AND EXISTS (SELECT 1 FROM friendships f WHERE ((f.user_id=p.author_id AND f.friend_id=$1) OR (f.user_id=$1 AND f.friend_id=p.author_id)) AND f.status='accepted')))
          AND NOT EXISTS (SELECT 1 FROM blocks b WHERE (b.blocker_id=$1 AND b.blocked_id=p.author_id) OR (b.blocker_id=p.author_id AND b.blocked_id=$1))
        ORDER BY sp.created_at DESC LIMIT $2 OFFSET $3
      `, [req.user.sub, limit + 1, offset]);
      const hasMore = result.rows.length > limit;
      const rows = hasMore ? result.rows.slice(0, limit) : result.rows;
      return res.json({ posts: rows.map(row => ({ id:String(row.id), authorId:String(row.author_id), authorUsername:row.author_username, authorDisplayName:row.author_display_name, text:row.text, visibility:row.visibility, mediaId:row.media_id==null?null:String(row.media_id), mediaType:row.media_type||null, timestamp:Number(row.timestamp), savedAtMillis:new Date(row.saved_at).getTime(), likeCount:Number(row.like_count||0), commentCount:Number(row.comment_count||0), likedByCurrentUser:Boolean(row.liked_by_current_user), followedByCurrentUser:false })), hasMore });
    } catch (error) { console.error("saved social posts", error); return res.status(500).json({ error: "saved posts lookup failed" }); }
  });

  app.post("/api/social/posts/:id/repost", auth, async (req, res) => {
    try {
      await ensureSocialInteractionSchema();
      const postId = validPostId(req.params?.id);
      if (!postId) return res.status(404).json({ error: "post not found" });
      const original = await pool.query("SELECT author_id,visibility FROM social_posts WHERE id=$1 LIMIT 1", [postId]);
      if (!original.rows[0] || !(await visiblePost(postId, req.user.sub))) return res.status(404).json({ error: "post not found" });
      if (String(original.rows[0].author_id) !== String(req.user.sub) && original.rows[0].visibility !== "PUBLIC") {
        return res.status(404).json({ error: "only public posts from other accounts can be reposted" });
      }
      await pool.query("INSERT INTO social_post_reposts(post_id,user_id) VALUES($1,$2) ON CONFLICT DO NOTHING", [postId, req.user.sub]);
      const count = await pool.query("SELECT COUNT(*)::int AS count FROM social_post_reposts WHERE post_id=$1", [postId]);
      return res.json({ reposted: true, repostCount: Number(count.rows[0]?.count || 0) });
    } catch (error) { console.error("repost social post", error); return res.status(500).json({ error: "repost failed" }); }
  });

  app.post("/api/social/posts/:id/quote", auth, async (req, res) => {
    const client = await pool.connect();
    try {
      await ensureSocialInteractionSchema();
      const postId = validPostId(req.params?.id);
      const text = typeof req.body?.text === "string" ? req.body.text.trim().slice(0, 4000) : "";
      if (!postId || !text) return res.status(400).json({ error: "quote text is required" });
      if (!(await visiblePost(postId, req.user.sub))) return res.status(404).json({ error: "post not found" });
      const original = await pool.query("SELECT id,author_id,visibility FROM social_posts WHERE id=$1 LIMIT 1", [postId]);
      const isOwnPost = original.rows[0] && String(original.rows[0].author_id) === String(req.user.sub);
      if (!original.rows[0] || (!isOwnPost && original.rows[0].visibility !== "PUBLIC")) {
        return res.status(404).json({ error: "only public posts from other accounts can be quoted" });
      }
      // A quote of your own protected post must retain the original audience.
      // Other people's protected posts are never made shareable by a quote.
      const quoteVisibility = isOwnPost ? original.rows[0].visibility : "PUBLIC";
      await client.query("BEGIN");
      const created = await client.query(
        "INSERT INTO social_posts(author_id,text,visibility,quoted_post_id) VALUES($1,$2,$3,$4) RETURNING id",
        [req.user.sub, text, quoteVisibility, postId]
      );
      if (quoteVisibility === "SELECTED_PEOPLE") {
        await client.query(
          "INSERT INTO social_post_audience(post_id,user_id) SELECT $1,user_id FROM social_post_audience WHERE post_id=$2 ON CONFLICT DO NOTHING",
          [created.rows[0].id, postId]
        );
      }
      await client.query("INSERT INTO social_post_reposts(post_id,user_id) VALUES($1,$2) ON CONFLICT DO NOTHING", [postId, req.user.sub]);
      await client.query("COMMIT");
      return res.status(201).json({ postId: String(created.rows[0].id), quotedPostId: String(postId) });
    } catch (error) {
      try { await client.query("ROLLBACK"); } catch {}
      console.error("quote social post", error);
      return res.status(500).json({ error: "quote post failed" });
    } finally {
      client.release();
    }
  });

  app.delete("/api/social/posts/:id/repost", auth, async (req, res) => {
    try {
      await ensureSocialInteractionSchema();
      const postId = validPostId(req.params?.id);
      if (!postId || !(await visiblePost(postId, req.user.sub))) return res.status(404).json({ error: "post not found" });
      await pool.query("DELETE FROM social_post_reposts WHERE post_id=$1 AND user_id=$2", [postId, req.user.sub]);
      const count = await pool.query("SELECT COUNT(*)::int AS count FROM social_post_reposts WHERE post_id=$1", [postId]);
      return res.json({ reposted: false, repostCount: Number(count.rows[0]?.count || 0) });
    } catch (error) { console.error("unrepost social post", error); return res.status(500).json({ error: "unrepost failed" }); }
  });

  app.get("/api/social/posts/:id/interaction-state", auth, async (req, res) => {
    try {
      await ensureSocialInteractionSchema();
      const postId = validPostId(req.params?.id);
      if (!postId || !(await visiblePost(postId, req.user.sub))) return res.status(404).json({ error: "post not found" });
      const result = await pool.query(`SELECT EXISTS(SELECT 1 FROM social_saved_posts WHERE post_id=$1 AND user_id=$2) saved, EXISTS(SELECT 1 FROM social_post_reposts WHERE post_id=$1 AND user_id=$2) reposted, (SELECT COUNT(*) FROM social_saved_posts WHERE post_id=$1)::int saved_count, (SELECT COUNT(*) FROM social_post_reposts WHERE post_id=$1)::int repost_count`, [postId, req.user.sub]);
      const row=result.rows[0];
      return res.json({ saved:Boolean(row.saved), reposted:Boolean(row.reposted), savedCount:Number(row.saved_count||0), repostCount:Number(row.repost_count||0) });
    } catch (error) { console.error("social interaction state", error); return res.status(500).json({ error: "interaction state failed" }); }
  });
}
