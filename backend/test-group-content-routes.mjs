import assert from "node:assert/strict";
import pg from "pg";
import jwt from "jsonwebtoken";
import { randomUUID } from "node:crypto";

const { Client } = pg;
const host = process.env.PGHOST || "localhost";
const port = Number(process.env.PGPORT || 5432);
const user = process.env.PGUSER || "fynx_test";
const password = process.env.PGPASSWORD || "fynx_test";
const database = process.env.PGDATABASE || "fynx_media_test";
process.env.DATABASE_URL ||= "postgresql://" + encodeURIComponent(user) + ":" + encodeURIComponent(password) + "@" + host + ":" + port + "/" + database;
process.env.JWT_SECRET ||= "fynx-group-content-test-secret";

const { registerGroupContentRoutes } = await import("./groupContentRoutes.js");
const { registerGroupRoutes } = await import("./groupRoutes.js");
const { registerTrustSafetyRoutes } = await import("./trustSafety.js");
const { getFynxDatabasePool } = await import("./databasePool.js");
const client = new Client({ host, port, user, password, database });
const suffix = randomUUID().replaceAll("-", "");
const base = BigInt(Date.now()) * 10000n;
const adminId = base + 1n;
const memberId = base + 2n;
const outsiderId = base + 3n;
const adminUsername = "content_owner_" + suffix.slice(0, 12);
const memberUsername = "content_member_" + suffix.slice(0, 12);
const outsiderUsername = "content_outsider_" + suffix.slice(0, 12);
const groupId = "content_" + suffix.slice(0, 24);
const routes = new Map();
const app = {
  get: (path, ...handlers) => routes.set("GET " + path, handlers),
  post: (path, ...handlers) => routes.set("POST " + path, handlers),
  patch: (path, ...handlers) => routes.set("PATCH " + path, handlers),
  delete: (path, ...handlers) => routes.set("DELETE " + path, handlers)
};
const token = id => jwt.sign({ sub: String(id) }, process.env.JWT_SECRET);
const auth = (req, res, next) => {
  try {
    const authorization = req.get("Authorization") || "";
    const bearer = authorization.replace(/^Bearer\s+/i, "");
    req.user = jwt.verify(bearer, process.env.JWT_SECRET);
    return next();
  } catch {
    return res.status(401).json({ error: "unauthorized" });
  }
};

async function call(method, path, params, userId, body = {}, query = {}) {
  const handlers = routes.get(method + " " + path);
  assert.ok(handlers, "registered " + method + " " + path);
  const req = { params, body, query, get: () => "Bearer " + token(userId) };
  const res = {
    statusCode: 200,
    body: null,
    status(code) { this.statusCode = code; return this; },
    json(value) { this.body = value; return this; },
    set() { return this; }
  };
  await handlers[0](req, res, () => handlers[1](req, res));
  return res;
}

async function runContentReportIntegration() {
  const schema = "content_report_" + suffix.slice(0, 16);
  const quotedSchema = '"' + schema + '"';
  const contentClient = new Client({ host, port, user, password, database });
  const contentRoutes = new Map();
  const contentApp = {
    get: (path, ...handlers) => contentRoutes.set("GET " + path, handlers),
    post: (path, ...handlers) => contentRoutes.set("POST " + path, handlers),
    patch: (path, ...handlers) => contentRoutes.set("PATCH " + path, handlers),
    delete: (path, ...handlers) => contentRoutes.set("DELETE " + path, handlers)
  };
  const contentCall = async (method, path, params, userId, body = {}, query = {}) => {
    const handlers = contentRoutes.get(method + " " + path);
    assert.ok(handlers, "registered " + method + " " + path);
    const req = { params, body, query, get: () => "Bearer " + token(userId) };
    const res = {
      statusCode: 200, body: null,
      status(code) { this.statusCode = code; return this; },
      json(value) { this.body = value; return this; },
      set() { return this; }
    };
    await handlers[0](req, res, () => handlers[1](req, res));
    return res;
  };
  const adminId = 1n, memberId = 2n, outsiderId = 3n;
  const publicPostId = 101n, selectedPostId = 102n, commentId = 201n;
  const activeListingId = 301n, inactiveListingId = 302n;
  try {
    await contentClient.connect();
    await contentClient.query("CREATE SCHEMA " + quotedSchema + "; SET search_path TO " + quotedSchema);
    await contentClient.query(`
      CREATE TABLE users (id BIGINT PRIMARY KEY, username TEXT NOT NULL UNIQUE);
      CREATE TABLE social_posts (id BIGINT PRIMARY KEY, author_id BIGINT NOT NULL REFERENCES users(id) ON DELETE CASCADE, text TEXT NOT NULL DEFAULT '', visibility TEXT NOT NULL DEFAULT 'PUBLIC', created_at TIMESTAMPTZ NOT NULL DEFAULT NOW());
      CREATE TABLE social_post_comments (id BIGINT PRIMARY KEY, post_id BIGINT NOT NULL REFERENCES social_posts(id) ON DELETE CASCADE, author_id BIGINT NOT NULL REFERENCES users(id) ON DELETE CASCADE, text TEXT NOT NULL DEFAULT '', created_at TIMESTAMPTZ NOT NULL DEFAULT NOW());
      CREATE TABLE social_post_audience (post_id BIGINT NOT NULL REFERENCES social_posts(id) ON DELETE CASCADE, user_id BIGINT NOT NULL REFERENCES users(id) ON DELETE CASCADE, PRIMARY KEY(post_id,user_id));
      CREATE TABLE friendships (user_id BIGINT NOT NULL REFERENCES users(id) ON DELETE CASCADE, friend_id BIGINT NOT NULL REFERENCES users(id) ON DELETE CASCADE, status TEXT NOT NULL DEFAULT 'pending', PRIMARY KEY(user_id,friend_id));
      CREATE TABLE marketplace_listings (id BIGINT PRIMARY KEY, seller_id BIGINT NOT NULL REFERENCES users(id) ON DELETE CASCADE, title TEXT NOT NULL, description TEXT NOT NULL DEFAULT '', price NUMERIC(14,2) NOT NULL CHECK (price > 0), category TEXT NOT NULL, active BOOLEAN NOT NULL DEFAULT TRUE);
    `);
    await contentClient.query("INSERT INTO users(id,username) VALUES(1,'content_owner'),(2,'content_member'),(3,'content_outsider')");
    await contentClient.query("INSERT INTO social_posts(id,author_id,text,visibility) VALUES(101,1,'Public post for content reporting','PUBLIC'),(102,1,'Selected audience post','SELECTED_PEOPLE')");
    await contentClient.query("INSERT INTO social_post_comments(id,post_id,author_id,text) VALUES(201,101,1,'Comment for content reporting')");
    await contentClient.query("INSERT INTO social_post_audience(post_id,user_id) VALUES(102,2)");
    await contentClient.query("INSERT INTO marketplace_listings(id,seller_id,title,description,price,category,active) VALUES(301,1,'Active test listing','A listing used for moderation tests',100,'Test',TRUE),(302,1,'Inactive test listing','Not available to buyers',100,'Test',FALSE)");
    registerTrustSafetyRoutes({ app: contentApp, pool: contentClient, auth });
    const contentReportPath = "/api/social/content-reports";
    const postReport = await contentCall("POST", contentReportPath, {}, memberId, {
      targetType: "SOCIAL_POST", targetId: publicPostId.toString(), reason: "Scam or fraud", details: "This post advertises a suspicious offer."
    });
    assert.equal(postReport.statusCode, 201, "a member must be able to report a public social post");
    assert.equal(postReport.body?.report?.targetType, "SOCIAL_POST");
    const duplicatePostReport = await contentCall("POST", contentReportPath, {}, memberId, {
      targetType: "SOCIAL_POST", targetId: publicPostId.toString(), reason: "Scam or fraud"
    });
    assert.equal(duplicatePostReport.statusCode, 409, "duplicate open content reports must be rejected");
    const selfReport = await contentCall("POST", contentReportPath, {}, adminId, {
      targetType: "SOCIAL_POST", targetId: publicPostId.toString(), reason: "Scam or fraud"
    });
    assert.equal(selfReport.statusCode, 400, "users must not report their own content");
    const commentReport = await contentCall("POST", contentReportPath, {}, memberId, {
      targetType: "SOCIAL_COMMENT", targetId: commentId.toString(), reason: "Harassment or bullying"
    });
    assert.equal(commentReport.statusCode, 201, "a member must be able to report a social comment");
    const listingReport = await contentCall("POST", contentReportPath, {}, memberId, {
      targetType: "MARKETPLACE_LISTING", targetId: activeListingId.toString(), reason: "Misleading product information"
    });
    assert.equal(listingReport.statusCode, 201, "a buyer must be able to report an active Marketplace listing");
    const inactiveListingReport = await contentCall("POST", contentReportPath, {}, memberId, {
      targetType: "MARKETPLACE_LISTING", targetId: inactiveListingId.toString(), reason: "Spam or duplicate listing"
    });
    assert.equal(inactiveListingReport.statusCode, 404, "inactive listings must not be reportable through the public content endpoint");
    const hiddenAudienceReport = await contentCall("POST", contentReportPath, {}, memberId, {
      targetType: "SOCIAL_POST", targetId: selectedPostId.toString(), reason: "Spam or misleading content"
    });
    assert.equal(hiddenAudienceReport.statusCode, 404, "selected-audience content must not be reportable by non-friends");
    await contentClient.query("INSERT INTO friendships(user_id,friend_id,status) VALUES($1,$2,'accepted')", [adminId.toString(), memberId.toString()]);
    const visibleAudienceReport = await contentCall("POST", contentReportPath, {}, memberId, {
      targetType: "SOCIAL_POST", targetId: selectedPostId.toString(), reason: "Spam or misleading content"
    });
    assert.equal(visibleAudienceReport.statusCode, 201, "selected-audience content is reportable only when the viewer is also an accepted friend");
    const myContentReports = await contentCall("GET", "/api/social/content-reports/mine", {}, memberId);
    assert.equal(myContentReports.statusCode, 200);
    assert.equal(myContentReports.body?.reports?.length, 4, "report history must contain the reporter's four accepted content reports");
    const outsiderContentReports = await contentCall("GET", "/api/social/content-reports/mine", {}, outsiderId);
    assert.equal(outsiderContentReports.statusCode, 200);
    assert.equal(outsiderContentReports.body?.reports?.length, 0, "report history must be private to the authenticated reporter");

      console.log("USER CONTENT REPORTING POSTGRESQL ROUTE INTEGRATION: GREEN (post/comment/listing reports, selected-audience visibility, duplicate/self-report protection and private report history)");
  } finally {
    await contentClient.query("DROP SCHEMA IF EXISTS " + quotedSchema + " CASCADE").catch(() => {});
    await contentClient.end().catch(() => {});
  }
}

await client.connect();
try {
  await client.query(
    "CREATE TABLE IF NOT EXISTS users (id BIGINT PRIMARY KEY, username TEXT NOT NULL UNIQUE, password_hash TEXT NOT NULL DEFAULT '', display_name TEXT NOT NULL DEFAULT '', phone TEXT NOT NULL DEFAULT '', verified BOOLEAN NOT NULL DEFAULT FALSE, created_at TIMESTAMPTZ NOT NULL DEFAULT NOW()); " +
    "CREATE TABLE IF NOT EXISTS fynx_groups (id TEXT PRIMARY KEY, owner_id BIGINT NOT NULL REFERENCES users(id) ON DELETE CASCADE, name TEXT NOT NULL, description TEXT NOT NULL DEFAULT '', visibility TEXT NOT NULL DEFAULT 'PRIVATE', created_at TIMESTAMPTZ NOT NULL DEFAULT NOW(), updated_at TIMESTAMPTZ NOT NULL DEFAULT NOW()); " +
    "ALTER TABLE fynx_groups ADD COLUMN IF NOT EXISTS send_messages BOOLEAN NOT NULL DEFAULT TRUE; " +
    "ALTER TABLE fynx_groups ADD COLUMN IF NOT EXISTS send_media BOOLEAN NOT NULL DEFAULT TRUE; " +
    "CREATE TABLE IF NOT EXISTS fynx_group_members (group_id TEXT NOT NULL REFERENCES fynx_groups(id) ON DELETE CASCADE, user_id BIGINT NOT NULL REFERENCES users(id) ON DELETE CASCADE, role TEXT NOT NULL DEFAULT 'MEMBER', created_at TIMESTAMPTZ NOT NULL DEFAULT NOW(), PRIMARY KEY (group_id, user_id)); " +
    "ALTER TABLE fynx_group_members ADD COLUMN IF NOT EXISTS created_at TIMESTAMPTZ NOT NULL DEFAULT NOW(); " +
    "CREATE TABLE IF NOT EXISTS fynx_account_safety (user_id BIGINT PRIMARY KEY REFERENCES users(id) ON DELETE CASCADE, message_safety BOOLEAN NOT NULL DEFAULT TRUE, account_status TEXT NOT NULL DEFAULT 'ACTIVE'); " +
    "CREATE TABLE IF NOT EXISTS fynx_notifications (id TEXT NOT NULL, user_id BIGINT NOT NULL REFERENCES users(id) ON DELETE CASCADE, type TEXT NOT NULL, title TEXT NOT NULL, message TEXT NOT NULL, target_id TEXT, source_username TEXT, route TEXT, created_at TIMESTAMPTZ NOT NULL DEFAULT NOW(), read_at TIMESTAMPTZ, PRIMARY KEY(id,user_id)); " +
    "CREATE TABLE IF NOT EXISTS message_media (id BIGSERIAL PRIMARY KEY, owner_id BIGINT NOT NULL REFERENCES users(id) ON DELETE CASCADE, mime_type TEXT NOT NULL, data BYTEA, byte_size INTEGER NOT NULL, created_at TIMESTAMPTZ NOT NULL DEFAULT NOW())"
  );

  await client.query(
    "INSERT INTO users(id,username,password_hash) VALUES($1,$2,''),($3,$4,''),($5,$6,'')",
    [adminId, adminUsername, memberId, memberUsername, outsiderId, outsiderUsername]
  );
  await client.query("INSERT INTO fynx_groups(id,owner_id,name) VALUES($1,$2,'Group content route fixture')", [groupId, adminId]);
  await client.query(
    "INSERT INTO fynx_group_members(group_id,user_id,role) VALUES($1,$2,'ADMIN'),($1,$3,'MEMBER')",
    [groupId, adminId, memberId]
  );

  registerGroupRoutes({ app });
  registerGroupContentRoutes({ app });

  const params = { groupId };
  const messagePath = "/api/groups/:groupId/messages";
  const readPath = "/api/groups/:groupId/read";

  const sharedPath = "/api/groups/:groupId/shared";
  const linkMessageId = randomUUID();
  const linkMessage = await call("POST", messagePath, params, adminId, { id: linkMessageId, text: "Guide https://example.com/fynx-guide" });
  assert.equal(linkMessage.statusCode, 201);

  const contactMessageId = randomUUID();
  const contactPayload = { displayName: "Ada Lovelace", phone: "+2348000000000", username: "ada_lovelace" };
  const contactSend = await call("POST", messagePath, params, adminId, {
    id: contactMessageId,
    text: "Shared contact: Ada Lovelace",
    messageType: "contact",
    messagePayload: contactPayload
  });
  assert.equal(contactSend.statusCode, 201, "group contacts must be accepted as structured contact cards");
  assert.deepEqual(contactSend.body?.message?.messagePayload, contactPayload);
  const contactHistory = await call("GET", messagePath, params, memberId, {}, { q: "Shared contact: Ada Lovelace" });
  assert.deepEqual(contactHistory.body?.messages?.find(item => item.id === contactMessageId)?.messagePayload, contactPayload);

  const locationMessageId = randomUUID();
  const locationPayload = { latitude: "6.5244", longitude: "3.3792" };
  const locationSend = await call("POST", messagePath, params, adminId, {
    id: locationMessageId, text: "Shared location", messageType: "location", messagePayload: locationPayload
  });
  assert.equal(locationSend.statusCode, 201, "group location shares must be accepted as structured coordinates");
  assert.deepEqual(locationSend.body?.message?.messagePayload, locationPayload);
  const invalidLocation = await call("POST", messagePath, params, adminId, {
    id: randomUUID(), text: "Shared location", messageType: "location",
    messagePayload: { latitude: "91", longitude: "3.3792" }
  });
  assert.equal(invalidLocation.statusCode, 400, "out-of-range group coordinates must be rejected");
  const invalidContact = await call("POST", messagePath, params, adminId, {
    id: randomUUID(), text: "Shared contact: missing phone", messageType: "contact",
    messagePayload: { displayName: "No Phone" }
  });
  assert.equal(invalidContact.statusCode, 400, "group contact cards must reject missing phone numbers");

  const gifMessageId = randomUUID();
  const gifPayload = { provider: "giphy", giphyId: "fYnX_gif123", title: `Celebration @${memberUsername}` };
  const gifSend = await call("POST", messagePath, params, adminId, {
    id: gifMessageId, text: gifPayload.title, messageType: "gif", messagePayload: gifPayload
  });
  assert.equal(gifSend.statusCode, 201, "groups must accept validated GIPHY GIF references without uploaded media");
  assert.equal(gifSend.body?.message?.messageType, "gif");
  assert.deepEqual(gifSend.body?.message?.messagePayload, gifPayload);
  const gifHistory = await call("GET", messagePath, params, memberId, {}, { q: "Celebration" });
  const restoredGif = gifHistory.body?.messages?.find(item => item.id === gifMessageId);
  assert.equal(restoredGif?.messageType, "gif", "group history must preserve GIPHY message type");
  assert.deepEqual(restoredGif?.messagePayload, gifPayload, "group history must preserve provider ID and title");

  const gifTitleMentionNotification = await client.query(
    "SELECT id FROM fynx_notifications WHERE id=$1 AND user_id=$2",
    [`group-mention-${gifMessageId}-${memberId}`, memberId]
  );
  assert.equal(gifTitleMentionNotification.rowCount, 0, "provider-supplied GIF titles must not trigger group @mention notifications");

  await client.query("UPDATE fynx_groups SET send_media=FALSE WHERE id=$1", [groupId]);
  const blockedGifSend = await call("POST", messagePath, params, memberId, {
    id: randomUUID(), text: "GIF blocked by settings", messageType: "gif", messagePayload: gifPayload
  });
  assert.equal(blockedGifSend.statusCode, 403, "group media permission must block GIPHY GIF messages");
  assert.equal(blockedGifSend.body?.code, "GROUP_SEND_MEDIA_DISABLED");
  await client.query("UPDATE fynx_groups SET send_media=TRUE WHERE id=$1", [groupId]);

  const invalidGif = await call("POST", messagePath, params, adminId, {
    id: randomUUID(), text: "Invalid GIF", messageType: "gif",
    messagePayload: { provider: "giphy", giphyId: "../external" }
  });
  assert.equal(invalidGif.statusCode, 400, "group messages must reject malformed GIPHY media IDs");

  const stickerMessageId = randomUUID();
  const stickerPayload = { emoji: "🎉", pack: "FYNX Essentials" };
  const stickerSend = await call("POST", messagePath, params, adminId, {
    id: stickerMessageId, text: "Sticker", messageType: "sticker", messagePayload: stickerPayload
  });
  assert.equal(stickerSend.statusCode, 201, "groups must preserve structured FYNX Essentials stickers");
  assert.deepEqual(stickerSend.body?.message?.messagePayload, stickerPayload);
  const stickerHistory = await call("GET", messagePath, params, memberId, {}, { q: "Sticker" });
  assert.deepEqual(stickerHistory.body?.messages?.find(item => item.id === stickerMessageId)?.messagePayload, stickerPayload);

  const giphyStickerId = randomUUID();
  const giphyStickerPayload = { provider: "giphy", mediaKind: "sticker", giphyId: "fynx_sticker123", title: "Celebration sticker" };
  const giphyStickerSend = await call("POST", messagePath, params, adminId, {
    id: giphyStickerId, text: "Sticker", messageType: "sticker", messagePayload: giphyStickerPayload
  });
  assert.equal(giphyStickerSend.statusCode, 201, "groups must accept validated GIPHY sticker references without uploaded media");
  assert.deepEqual(giphyStickerSend.body?.message?.messagePayload, giphyStickerPayload);
  const giphyStickerHistory = await call("GET", messagePath, params, memberId, {}, { q: "Sticker" });
  assert.deepEqual(giphyStickerHistory.body?.messages?.find(item => item.id === giphyStickerId)?.messagePayload, giphyStickerPayload, "group history must preserve GIPHY sticker IDs and media kind");

  await client.query("UPDATE fynx_groups SET send_media=FALSE WHERE id=$1", [groupId]);
  const blockedGiphySticker = await call("POST", messagePath, params, memberId, {
    id: randomUUID(), text: "Sticker", messageType: "sticker", messagePayload: giphyStickerPayload
  });
  assert.equal(blockedGiphySticker.statusCode, 403, "group media permission must block GIPHY stickers");
  assert.equal(blockedGiphySticker.body?.code, "GROUP_SEND_MEDIA_DISABLED");
  await client.query("UPDATE fynx_groups SET send_media=TRUE WHERE id=$1", [groupId]);

  const invalidSticker = await call("POST", messagePath, params, adminId, {
    id: randomUUID(), text: "Sticker", messageType: "sticker",
    messagePayload: { emoji: "🎉", pack: "Untrusted Pack" }
  });
  assert.equal(invalidSticker.statusCode, 400, "group sticker messages must reject unsupported packs");

  const mentionMessageId = randomUUID();
  const mentionText = `Hi @${memberUsername}. @${adminUsername} and @${outsiderUsername}; email foo@${memberUsername}.example`;
  const mentionSend = await call("POST", messagePath, params, adminId, {
    id: mentionMessageId, text: mentionText
  });
  assert.equal(mentionSend.statusCode, 201);
  const mentionNotificationId = `group-mention-${mentionMessageId}-${memberId}`;
  const mentionNotification = await client.query(
    "SELECT id,type,title,route FROM fynx_notifications WHERE id=$1 AND user_id=$2",
    [mentionNotificationId, memberId]
  );
  assert.equal(mentionNotification.rowCount, 1, "only the named current group member receives a mention notification");
  assert.equal(mentionNotification.rows[0].type, "GROUP");
  assert.equal(mentionNotification.rows[0].route, `fynx://group/${encodeURIComponent(groupId)}`);
  const selfMentionNotification = await client.query(
    "SELECT id FROM fynx_notifications WHERE id=$1 AND user_id=$2",
    [`group-mention-${mentionMessageId}-${adminId}`, adminId]
  );
  assert.equal(selfMentionNotification.rowCount, 0, "the author must not receive a notification for mentioning themselves");
  const outsiderMentionNotification = await client.query(
    "SELECT id FROM fynx_notifications WHERE id=$1 AND user_id=$2",
    [`group-mention-${mentionMessageId}-${outsiderId}`, outsiderId]
  );
  assert.equal(outsiderMentionNotification.rowCount, 0, "non-members must not receive group mention notifications");
  const mentionRetry = await call("POST", messagePath, params, adminId, {
    id: mentionMessageId, text: mentionText
  });
  assert.equal(mentionRetry.statusCode, 201, "idempotent group-message retry must remain accepted");
  const mentionCount = await client.query(
    "SELECT COUNT(*)::int AS count FROM fynx_notifications WHERE id=$1 AND user_id=$2",
    [mentionNotificationId, memberId]
  );
  assert.equal(mentionCount.rows[0].count, 1, "idempotent retries must not create duplicate mention notifications");
  const emailLikeMessageId = randomUUID();
  const emailLikeSend = await call("POST", messagePath, params, adminId, {
    id: emailLikeMessageId, text: `Contact @${memberUsername}@example.com`
  });
  assert.equal(emailLikeSend.statusCode, 201);
  const emailLikeNotification = await client.query(
    "SELECT id FROM fynx_notifications WHERE id=$1 AND user_id=$2",
    [`group-mention-${emailLikeMessageId}-${memberId}`, memberId]
  );
  assert.equal(emailLikeNotification.rowCount, 0, "email-style @ addresses must not trigger group mention notifications");
  const sharedLinks = await call("GET", sharedPath, params, memberId, {}, { category: "links", page: "0", limit: "10" });
  assert.equal(sharedLinks.statusCode, 200);
  assert.ok(sharedLinks.body.items.some(item => item.id === linkMessageId && item.linkUrl === "https://example.com/fynx-guide"));
  assert.equal((await call("GET", sharedPath, params, outsiderId, {}, { category: "links" })).statusCode, 403);
  assert.equal((await call("GET", sharedPath, params, memberId, {}, { category: "unsupported" })).statusCode, 400);

  const messageActionPath = "/api/groups/:groupId/messages/:messageId";
  const attachmentMedia = await client.query(
    "INSERT INTO message_media(owner_id,mime_type,byte_size) VALUES($1,'application/pdf',2048) RETURNING id",
    [adminId]
  );
  const attachmentMessageId = randomUUID();
  const attachmentMetadata = {
    attachmentFileName: "board-minutes.pdf",
    attachmentMimeType: "application/pdf",
    attachmentByteSize: 2048
  };
  const attachmentSend = await call("POST", messagePath, params, adminId, {
    id: attachmentMessageId, text: "Attached document",
    attachmentMediaId: attachmentMedia.rows[0].id, attachmentType: "document",
    attachmentMetadata
  });
  assert.equal(attachmentSend.statusCode, 201);
  assert.deepEqual(attachmentSend.body?.message?.attachmentMetadata, attachmentMetadata);
  const attachmentHistory = await call("GET", messagePath, params, memberId, {}, { q: "Attached document" });
  assert.deepEqual(attachmentHistory.body?.messages?.find(item => item.id === attachmentMessageId)?.attachmentMetadata, attachmentMetadata);
  const attachmentRetry = await call("POST", messagePath, params, adminId, {
    id: attachmentMessageId, text: "Attached document",
    attachmentMediaId: attachmentMedia.rows[0].id, attachmentType: "document",
    attachmentMetadata
  });
  assert.equal(attachmentRetry.statusCode, 201);
  const conflictingMetadataRetry = await call("POST", messagePath, params, adminId, {
    id: attachmentMessageId, text: "Attached document",
    attachmentMediaId: attachmentMedia.rows[0].id, attachmentType: "document",
    attachmentMetadata: { ...attachmentMetadata, attachmentFileName: "different.pdf" }
  });
  assert.equal(conflictingMetadataRetry.statusCode, 409, "idempotent retry must reject changed attachment metadata");
  const expiryMessageId = randomUUID();
  await client.query("UPDATE fynx_groups SET disappearing_seconds=3600 WHERE id=$1", [groupId]);
  const expiringSend = await call("POST", messagePath, params, adminId, { id: expiryMessageId, text: "This message expires after one hour." });
  assert.equal(expiringSend.statusCode, 201);
  const initialExpiry = expiringSend.body?.message?.expiresAt;
  assert.ok(Number.isFinite(initialExpiry) && initialExpiry > Date.now(), "new group messages must return their server-assigned expiry timestamp");
  const expiryEdit = await call("PATCH", messageActionPath, { ...params, messageId: expiryMessageId }, adminId, { action: "edit", text: "Edited but still expires after one hour." });
  assert.equal(expiryEdit.statusCode, 200);
  assert.equal(expiryEdit.body?.message?.expiresAt, initialExpiry, "editing a disappearing message must preserve expiry metadata in the action response");
  const expiryReaction = await call("PATCH", messageActionPath, { ...params, messageId: expiryMessageId }, memberId, { action: "reaction", reaction: "👍" });
  assert.equal(expiryReaction.statusCode, 200);
  assert.equal(expiryReaction.body?.message?.expiresAt, initialExpiry, "reacting to a disappearing message must preserve expiry metadata");
  await client.query("UPDATE fynx_groups SET disappearing_seconds=0 WHERE id=$1", [groupId]);

  const invalidVoiceDuration = await call("POST", messagePath, params, adminId, {
    id: randomUUID(), text: "Invalid voice duration must not be accepted",
    attachmentType: "audio", voiceDurationMs: 120001
  });
  assert.equal(invalidVoiceDuration.statusCode, 400, "group voice-note duration must be bounded to two minutes");
  const durationWithoutAudio = await call("POST", messagePath, params, adminId, {
    id: randomUUID(), text: "Duration metadata requires an uploaded audio attachment",
    attachmentType: "image", voiceDurationMs: 15000
  });
  assert.equal(durationWithoutAudio.statusCode, 400, "voice duration must not be attached to non-audio messages");

  const voiceMedia = await client.query(
    "INSERT INTO message_media(owner_id,mime_type,data,byte_size) VALUES($1,'audio/mp4',decode('00','hex'),1) RETURNING id",
    [adminId]
  );
  const voiceMessageId = randomUUID();
  const voiceDurationMs = 15432;
  const voiceSend = await call("POST", messagePath, params, adminId, {
    id: voiceMessageId, text: "", attachmentMediaId: String(voiceMedia.rows[0].id),
    attachmentType: "audio", voiceDurationMs
  });
  assert.equal(voiceSend.statusCode, 201, "a group member must be able to send an audio attachment with its recorded duration");
  assert.equal(voiceSend.body?.message?.voiceDurationMs, voiceDurationMs, "the server response must preserve voice-note duration");
  const voiceHistory = await call("GET", messagePath, params, memberId);
  assert.equal(voiceHistory.statusCode, 200);
  assert.equal(voiceHistory.body.messages.find(message => message.id === voiceMessageId)?.voiceDurationMs, voiceDurationMs,
    "group history must preserve voice-note duration for recipients");
  const voiceRetry = await call("POST", messagePath, params, adminId, {
    id: voiceMessageId, text: "", attachmentMediaId: String(voiceMedia.rows[0].id),
    attachmentType: "audio", voiceDurationMs
  });
  assert.equal(voiceRetry.statusCode, 201, "a voice-note retry with the same duration must be idempotent");
  const conflictingVoiceRetry = await call("POST", messagePath, params, adminId, {
    id: voiceMessageId, text: "", attachmentMediaId: String(voiceMedia.rows[0].id),
    attachmentType: "audio", voiceDurationMs: voiceDurationMs + 1
  });
  assert.equal(conflictingVoiceRetry.statusCode, 409, "a retry cannot silently change voice-note duration");

  const rootMessageId = randomUUID();
  const rootText = "The order has arrived at the warehouse.";
  const rootSend = await call("POST", messagePath, params, adminId, { id: rootMessageId, text: rootText });
  assert.equal(rootSend.statusCode, 201, "an authenticated group admin must be able to send a message");
  assert.equal(rootSend.body?.message?.senderUsername, adminUsername, "the server must attach the actual sender identity");
  assert.equal(rootSend.body?.message?.text, rootText);
  const sameRetry = await call("POST", messagePath, params, adminId, { id: rootMessageId, text: rootText });
  assert.equal(sameRetry.statusCode, 201, "a retry with the same sender, ID and payload must be idempotent");
  assert.equal(sameRetry.body?.message?.id, rootMessageId);
  const conflictingRetry = await call("POST", messagePath, params, adminId, { id: rootMessageId, text: "A different message" });
  assert.equal(conflictingRetry.statusCode, 409, "reusing a message ID with a different payload must be rejected");

  const replyMessageId = randomUUID();
  const reply = await call("POST", messagePath, params, memberId, { id: replyMessageId, text: "Thanks, I have received it.", replyToId: rootMessageId });
  assert.equal(reply.statusCode, 201, "a second group account must be able to reply to the first account");
  assert.equal(reply.body?.message?.replyToId, rootMessageId, "reply relationship must persist");
  const memberHistory = await call("GET", messagePath, params, memberId);
  assert.equal(memberHistory.statusCode, 200, "group members must be able to load the message history");
  assert.ok(memberHistory.body.messages.some(message => message.id === rootMessageId && message.senderUsername === adminUsername));
  assert.ok(memberHistory.body.messages.some(message => message.id === replyMessageId && message.senderUsername === memberUsername));

  const receipt = await call("POST", readPath, params, memberId, { messageIds: [rootMessageId] });
  assert.equal(receipt.statusCode, 200, "a recipient must be able to mark an incoming group message as read");
  assert.ok(receipt.body.messages[0]?.readBy.includes(memberUsername), "read receipt must name the actual reader");
  const duplicateReceipt = await call("POST", readPath, params, memberId, { messageIds: [rootMessageId] });
  assert.equal(duplicateReceipt.statusCode, 200);
  assert.equal(duplicateReceipt.body.messages.length, 0, "read receipts must be idempotent");

  const forbiddenEdit = await call("PATCH", messageActionPath, { ...params, messageId: rootMessageId }, memberId, { action: "edit", text: "Not the sender" });
  assert.equal(forbiddenEdit.statusCode, 403, "a recipient cannot edit somebody else\u0027s message");
  const edited = await call("PATCH", messageActionPath, { ...params, messageId: rootMessageId }, adminId, { action: "edit", text: "The order is now confirmed at the warehouse." });
  assert.equal(edited.statusCode, 200);
  assert.equal(edited.body?.message?.edited, true, "sender edits must be persisted");
  const reacted = await call("PATCH", messageActionPath, { ...params, messageId: rootMessageId }, memberId, { action: "reaction", reaction: "❤️" });
  assert.equal(reacted.statusCode, 200, "a group member can react to a visible message");
  assert.equal(reacted.body?.message?.reaction, "❤️");
  const forbiddenPin = await call("PATCH", messageActionPath, { ...params, messageId: rootMessageId }, memberId, { action: "pin", pinned: true });
  assert.equal(forbiddenPin.statusCode, 403, "ordinary members cannot pin group messages");
  const pinned = await call("PATCH", messageActionPath, { ...params, messageId: rootMessageId }, adminId, { action: "pin", pinned: true });
  assert.equal(pinned.statusCode, 200);
  assert.equal(pinned.body?.message?.pinned, true);
  const forbiddenDelete = await call("PATCH", messageActionPath, { ...params, messageId: rootMessageId }, memberId, { action: "delete" });
  assert.equal(forbiddenDelete.statusCode, 403, "a member cannot delete another sender\u0027s message");
  const deleted = await call("PATCH", messageActionPath, { ...params, messageId: rootMessageId }, adminId, { action: "delete" });
  assert.equal(deleted.statusCode, 200);
  assert.equal(deleted.body?.message?.deleted, true, "sender deletion must be persisted");
  assert.equal(deleted.body?.message?.text, "This message was deleted");
  const outsiderHistory = await call("GET", messagePath, params, outsiderId);
  assert.equal(outsiderHistory.statusCode, 403, "non-members must not read private group messages");

  const paginationIds = [];
  for (const text of ["pagination marker one", "pagination marker two", "pagination marker three"]) {
    const id = randomUUID();
    const sent = await call("POST", messagePath, params, adminId, { id, text });
    assert.equal(sent.statusCode, 201);
    paginationIds.push(id);
  }
  const firstPage = await call("GET", messagePath, params, memberId, {}, { q: "pagination marker", limit: "2" });
  assert.equal(firstPage.statusCode, 200);
  assert.equal(firstPage.body.messages.length, 2);
  assert.equal(firstPage.body.hasMore, true, "history pagination must signal an older page");
  assert.equal(firstPage.body.supportsServerSearch, true, "group history must explicitly advertise server-backed search");
  assert.equal(firstPage.body.supportsReadReceipts, true, "group history must explicitly advertise per-member read receipts");
  assert.ok(firstPage.body.nextCursor?.id);
  const secondPage = await call("GET", messagePath, params, memberId, {}, {
    q: "pagination marker", limit: "2",
    beforeTimestamp: String(firstPage.body.nextCursor.timestamp),
    beforeId: firstPage.body.nextCursor.id
  });
  assert.equal(secondPage.statusCode, 200);
  assert.equal(secondPage.body.messages.length, 1);
  assert.equal(secondPage.body.hasMore, false);
  assert.equal(new Set([...firstPage.body.messages, ...secondPage.body.messages].map(message => message.id)).size, 3,
    "cursor pagination must not duplicate or lose messages");

  const hiddenMessageId = randomUUID();
  const hiddenText = "confidential earlier discussion marker";
  const hiddenSent = await call("POST", messagePath, params, adminId, { id: hiddenMessageId, text: hiddenText });
  assert.equal(hiddenSent.statusCode, 201);
  await client.query("UPDATE fynx_group_messages SET created_at=NOW()-INTERVAL '1 day' WHERE id=$1", [hiddenMessageId]);
  await client.query("UPDATE fynx_groups SET show_history_to_new_members=FALSE WHERE id=$1", [groupId]);
  await client.query("UPDATE fynx_group_members SET created_at=NOW()-INTERVAL '1 hour' WHERE group_id=$1 AND user_id=$2", [groupId, memberId]);
  const hiddenHistory = await call("GET", messagePath, params, memberId, {}, { q: "confidential earlier discussion" });
  assert.equal(hiddenHistory.statusCode, 200);
  assert.equal(hiddenHistory.body.messages.length, 0, "new members must not search messages hidden by group history policy");
  assert.match(hiddenHistory.body.historyScope, /^FROM:\d+$/,
    "the group history endpoint must return a cutoff-specific authorization scope");
  const firstHiddenScope = hiddenHistory.body.historyScope;
  const hiddenRead = await call("POST", readPath, params, memberId, { messageIds: [hiddenMessageId] });
  assert.equal(hiddenRead.statusCode, 200);
  assert.equal(hiddenRead.body.messages.length, 0, "new members cannot mark hidden historical messages read");
  const hiddenAction = await call("PATCH", messageActionPath, { ...params, messageId: hiddenMessageId }, memberId, { action: "reaction", reaction: "👍" });
  assert.equal(hiddenAction.statusCode, 404, "new members cannot act on messages hidden by group history policy");
  const hiddenRetry = await call("POST", messagePath, params, memberId, { id: hiddenMessageId, text: hiddenText });
  assert.equal(hiddenRetry.statusCode, 409, "a hidden historical message ID cannot be replayed by a newly joined member");
  const visibleNewMessageId = randomUUID();
  const visibleNewMessage = await call("POST", messagePath, params, adminId, { id: visibleNewMessageId, text: "new member visible marker" });
  assert.equal(visibleNewMessage.statusCode, 201);
  const visibleNewHistory = await call("GET", messagePath, params, memberId, {}, { q: "new member visible marker" });
  assert.ok(visibleNewHistory.body.messages.some(message => message.id === visibleNewMessageId), "new members must still receive messages posted after joining");
  assert.match(visibleNewHistory.body.historyScope, /^FROM:\d+$/);
  assert.equal(visibleNewHistory.body.historyScope, firstHiddenScope,
    "repeat reads for the same member and policy must keep a stable scope marker");

  await client.query("UPDATE fynx_group_members SET created_at=NOW() WHERE group_id=$1 AND user_id=$2", [groupId, memberId]);
  const rejoinedScopePage = await call("GET", messagePath, params, memberId, {}, { q: "new member visible marker" });
  assert.notEqual(rejoinedScopePage.body.historyScope, firstHiddenScope,
    "a new membership join timestamp must invalidate older pages from the previous membership");
  assert.match(rejoinedScopePage.body.historyScope, /^FROM:\d+$/);

  await client.query("UPDATE fynx_groups SET show_history_to_new_members=TRUE WHERE id=$1", [groupId]);
  const allHistoryPage = await call("GET", messagePath, params, memberId, {}, { q: "new member visible marker" });
  assert.notEqual(allHistoryPage.body.historyScope, rejoinedScopePage.body.historyScope,
    "changing the history visibility policy must change the authorization scope");
  assert.match(allHistoryPage.body.historyScope, /^ALL:\d+$/);

  const pollPath = "/api/groups/:groupId/polls";
  const votePath = "/api/groups/:groupId/polls/:pollId/votes";
  const contentPath = "/api/groups/:groupId/content";

  const singleCreate = await call("POST", pollPath, params, adminId, {
    question: "Which delivery option should we use?",
    options: ["Pickup", "Courier", "Dispatch"],
    multipleChoice: false
  });
  assert.equal(singleCreate.statusCode, 201, "single-choice group poll creation must succeed");
  assert.ok(singleCreate.body?.id && singleCreate.body?.pollId, "poll creation must return stable post and poll IDs");
  const singleStored = (await client.query(
    "SELECT question,multiple_choice FROM fynx_group_polls WHERE id=$1 AND post_id=$2",
    [singleCreate.body.pollId, singleCreate.body.id]
  )).rows[0];
  assert.equal(singleStored?.question, "Which delivery option should we use?", "poll question must be stored, not dropped");
  assert.equal(singleStored?.multiple_choice, false, "single-choice setting must be stored");
  const singleOptions = (await client.query(
    "SELECT id,text,position FROM fynx_group_poll_options WHERE poll_id=$1 ORDER BY position",
    [singleCreate.body.pollId]
  )).rows;
  assert.deepEqual(singleOptions.map(row => row.text), ["Pickup", "Courier", "Dispatch"]);

  const firstVote = await call("POST", votePath, { ...params, pollId: singleCreate.body.pollId }, memberId, { optionId: singleOptions[0].id });
  assert.equal(firstVote.statusCode, 200, "a group member must be able to vote");
  const replacementVote = await call("POST", votePath, { ...params, pollId: singleCreate.body.pollId }, memberId, { optionId: singleOptions[1].id });
  assert.equal(replacementVote.statusCode, 200, "a member must be able to change a single-choice vote");
  const singleVotes = await client.query(
    "SELECT option_id FROM fynx_group_poll_votes WHERE poll_id=$1 AND user_id=$2",
    [singleCreate.body.pollId, memberId]
  );
  assert.equal(singleVotes.rowCount, 1, "single-choice polls must retain only the latest selection");
  assert.equal(singleVotes.rows[0].option_id, singleOptions[1].id, "the replacement vote must be authoritative");

  const multiCreate = await call("POST", pollPath, params, adminId, {
    question: "Which support channels should we provide?",
    options: ["Chat", "Email", "Phone"],
    multipleChoice: true
  });
  assert.equal(multiCreate.statusCode, 201, "multiple-choice group poll creation must succeed");
  const multiOptions = (await client.query(
    "SELECT id,text FROM fynx_group_poll_options WHERE poll_id=$1 ORDER BY position",
    [multiCreate.body.pollId]
  )).rows;
  for (const option of multiOptions.slice(0, 2)) {
    const vote = await call("POST", votePath, { ...params, pollId: multiCreate.body.pollId }, memberId, { optionId: option.id });
    assert.equal(vote.statusCode, 200, "multiple-choice poll must accept more than one selection");
  }
  const multiVotes = await client.query(
    "SELECT option_id FROM fynx_group_poll_votes WHERE poll_id=$1 AND user_id=$2",
    [multiCreate.body.pollId, memberId]
  );
  assert.equal(multiVotes.rowCount, 2, "multiple-choice polls must preserve both selected options");

  await client.query("UPDATE fynx_group_polls SET closed=TRUE WHERE id=$1", [multiCreate.body.pollId]);
  const closedVote = await call("POST", votePath, { ...params, pollId: multiCreate.body.pollId }, memberId, { optionId: multiOptions[2].id });
  assert.equal(closedVote.statusCode, 409, "closed polls must reject new votes");
  const outsiderVote = await call("POST", votePath, { ...params, pollId: singleCreate.body.pollId }, outsiderId, { optionId: singleOptions[0].id });
  assert.equal(outsiderVote.statusCode, 403, "non-members must not vote in a private group poll");

  const eventPath = "/api/groups/:groupId/events";
  const badEvent = await call("POST", eventPath, params, adminId, {
    title: "Community meetup",
    startsAt: "2030-06-01T12:00:00.000Z",
    endsAt: "2030-06-01T11:00:00.000Z",
    location: "Lagos"
  });
  assert.equal(badEvent.statusCode, 400, "event end time must be later than its start time");

  const eventCreate = await call("POST", eventPath, params, adminId, {
    title: "Community meetup",
    description: "Meet the group in person",
    startsAt: "2030-06-01T11:00:00.000Z",
    endsAt: "2030-06-01T12:00:00.000Z",
    location: "Lagos"
  });
  assert.equal(eventCreate.statusCode, 201, "valid group event creation must succeed");
  const rsvpPath = "/api/groups/:groupId/events/:eventId/rsvp";
  const rsvp = await call("POST", rsvpPath, { ...params, eventId: eventCreate.body.id }, memberId, { response: "GOING" });
  assert.equal(rsvp.statusCode, 200, "a group member must be able to RSVP");
  assert.equal(rsvp.body?.response, "GOING");

  const content = await call("GET", contentPath, params, memberId);
  assert.equal(content.statusCode, 200, "a member must be able to load group polls and events");
  const savedSinglePoll = content.body.posts.find(post => post.id === singleCreate.body.id)?.poll;
  assert.equal(savedSinglePoll?.question, "Which delivery option should we use?");
  assert.deepEqual(savedSinglePoll?.options.map(option => option.text), ["Pickup", "Courier", "Dispatch"]);
  assert.equal(savedSinglePoll?.options.find(option => option.id === singleOptions[1].id)?.selectedByMe, true);
  assert.equal(savedSinglePoll?.options.find(option => option.id === singleOptions[0].id)?.selectedByMe, false);
  const savedEvent = content.body.events.find(event => event.id === eventCreate.body.id);
  assert.equal(savedEvent?.goingCount, 1, "event content must show the persisted RSVP count");
  assert.equal(savedEvent?.myResponse, "GOING", "event content must show the current member's own response");

  const outsiderContent = await call("GET", contentPath, params, outsiderId);
  assert.equal(outsiderContent.statusCode, 403, "non-members must not read private group content");

  await runContentReportIntegration();

  // Viewer-specific group blocking: the blocker hides only the selected sender,
  // while other members retain the complete conversation.
  const blockPath = "/api/groups/:groupId/blocks/:userId";
  const blocked = await call("POST", blockPath, { ...params, userId: String(adminId) }, memberId);
  assert.equal(blocked.statusCode, 200, "a member must be able to block another current group member");
  assert.equal(blocked.body?.blocked, true);
  const blockList = await call("GET", "/api/groups/:groupId/blocks", params, memberId);
  assert.equal(blockList.statusCode, 200);
  assert.ok(blockList.body.blockedMembers.some(item => item.userId === String(adminId)));
  const blockedHistory = await call("GET", messagePath, params, memberId, {}, { q: "pagination marker" });
  assert.equal(blockedHistory.statusCode, 200);
  assert.ok(blockedHistory.body.messages.every(message => message.senderUsername !== adminUsername),
    "a blocker must not receive the blocked sender's messages in server history");
  const blockedReply = await call("POST", messagePath, params, memberId, {
    id: randomUUID(), text: "Reply to a sender I blocked", replyToId: paginationIds[0]
  });
  assert.equal(blockedReply.statusCode, 400, "a viewer cannot reply to a message hidden by their group member block");
  const unaffectedHistory = await call("GET", messagePath, params, adminId, {}, { q: "pagination marker" });
  assert.ok(unaffectedHistory.body.messages.some(message => message.senderUsername === adminUsername),
    "blocking must not change another member's view");
  const selfBlock = await call("POST", blockPath, { ...params, userId: String(memberId) }, memberId);
  assert.equal(selfBlock.statusCode, 400, "a member cannot block their own account");
  const outsiderBlock = await call("POST", blockPath, { ...params, userId: String(outsiderId) }, memberId);
  assert.equal(outsiderBlock.statusCode, 404, "a non-member cannot be blocked through a group");
  const unblocked = await call("DELETE", blockPath, { ...params, userId: String(adminId) }, memberId);
  assert.equal(unblocked.statusCode, 200);
  const restoredHistory = await call("GET", messagePath, params, memberId, {}, { q: "pagination marker" });
  assert.ok(restoredHistory.body.messages.some(message => message.senderUsername === adminUsername),
    "unblocking must restore the sender's messages in history");

  // Server-side disappearing-message expiry: existing messages are unchanged,
  // while newly sent messages receive the group-configured expiry and disappear from history.
  await client.query("UPDATE fynx_groups SET disappearing_seconds=60 WHERE id=$1", [groupId]);
  const expiringId = randomUUID();
  const serverExpirySend = await call("POST", messagePath, params, adminId, { id: expiringId, text: "server expiry contract marker" });
  assert.equal(serverExpirySend.statusCode, 201);
  const expiryRow = (await client.query("SELECT expires_at FROM fynx_group_messages WHERE id=$1", [expiringId])).rows[0];
  assert.ok(expiryRow?.expires_at, "new group messages must receive a server expiry when configured");
  assert.ok(new Date(expiryRow.expires_at).getTime() > Date.now() && new Date(expiryRow.expires_at).getTime() <= Date.now()+61000,
    "the stored expiry must match the configured interval");
  await client.query("UPDATE fynx_group_messages SET expires_at=NOW()-INTERVAL '1 second' WHERE id=$1", [expiringId]);
  const expiredHistory = await call("GET", messagePath, params, memberId, {}, { q: "server expiry contract marker" });
  assert.equal(expiredHistory.statusCode, 200);
  assert.equal(expiredHistory.body.messages.length, 0, "expired group messages must not be returned in history");

  console.log("GROUP MESSAGE + CONTENT POSTGRESQL ROUTE INTEGRATION: GREEN (two-account send/reply, structured contact/location/GIPHY GIF/sticker cards, member-only @mention notifications, idempotent notification retry, read receipts, search pagination, message permissions, new-member history privacy, poll creation/voting, event validation and RSVP)");
} finally {
  await client.query("DELETE FROM fynx_groups WHERE id=$1", [groupId]).catch(() => {});
  await client.query("DELETE FROM users WHERE id = ANY($1::bigint[])", [[adminId.toString(), memberId.toString(), outsiderId.toString()]]).catch(() => {});
  await client.end();
  await getFynxDatabasePool()?.end();
}
