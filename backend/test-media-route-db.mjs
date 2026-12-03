import assert from "node:assert/strict";
import { readFile } from "node:fs/promises";
import pg from "pg";

const { Client } = pg;
assert.ok(process.env.PGDATABASE, "CI PostgreSQL connection environment is required");
const source = await readFile(new URL("./server.js", import.meta.url), "utf8");
const start = source.indexOf('app.get("/api/media/:id"');
const marker = source.indexOf("let result = await pool.query(", start);
const tick = String.fromCharCode(96);
const sqlStart = source.indexOf(tick, marker) + 1;
const sqlEnd = source.indexOf(tick + ", [mediaId, req.user.sub]);", sqlStart);
assert.ok(start >= 0 && marker >= 0 && sqlEnd > sqlStart, "media authorization SQL extraction failed");
const sqlTemplate = source.slice(sqlStart, sqlEnd);
const seasonalVariableStart = source.indexOf("const seasonalMediaAuthorization = seasonalPromotionTable.rows[0]?.relation");
assert.notEqual(seasonalVariableStart, -1, "seasonal media authorization must be schema-guarded");
const seasonalTemplateStart = source.indexOf("? `", seasonalVariableStart);
const seasonalTemplateEnd = source.indexOf("`", seasonalTemplateStart + 3);
assert.ok(seasonalTemplateStart > seasonalVariableStart && seasonalTemplateEnd > seasonalTemplateStart, "seasonal SQL fragment extraction failed");
const seasonalSqlFragment = source.slice(seasonalTemplateStart + 3, seasonalTemplateEnd).trim();
for (const required of [
  "FROM marketplace_seasonal_promotions sp",
  "sp.artwork_media_id = mm.id",
  "sp.active = TRUE",
  "sp.starts_at <= NOW()",
  "sp.ends_at > NOW()"
]) assert.ok(seasonalSqlFragment.includes(required), `seasonal SQL fragment must enforce ${required}`);
const announcementVariableStart = source.indexOf("const announcementMediaAuthorization = announcementMediaTable.rows[0]?.relation");
assert.notEqual(announcementVariableStart, -1, "announcement media authorization must be schema-guarded");
const announcementTemplateStart = source.indexOf("? `", announcementVariableStart);
const announcementTemplateEnd = source.indexOf("`", announcementTemplateStart + 3);
assert.ok(announcementTemplateStart > announcementVariableStart && announcementTemplateEnd > announcementTemplateStart, "announcement SQL fragment extraction failed");
const announcementSqlFragment = source.slice(announcementTemplateStart + 3, announcementTemplateEnd).trim();
for (const required of [
  "FROM fynx_announcements a",
  "a.media_id = mm.id",
  "a.published = TRUE",
  "a.scheduled_at IS NULL OR a.scheduled_at <= NOW()"
]) assert.ok(announcementSqlFragment.includes(required), `announcement SQL fragment must enforce ${required}`);
const groupMessageAccess = `EXISTS (
  SELECT 1
  FROM fynx_group_messages gm
  JOIN fynx_group_members gmem ON gmem.group_id = gm.group_id
  WHERE gm.attachment_media_id = mm.id
    AND gm.deleted_at IS NULL
    AND gmem.user_id = $2
    AND (gm.expires_at IS NULL OR gm.expires_at > NOW())
    AND NOT EXISTS (
      SELECT 1 FROM fynx_group_member_blocks block
      WHERE block.group_id = gm.group_id
        AND block.blocker_user_id = $2
        AND block.blocked_user_id = gm.sender_id
    )
)`;
const groupMessageAuthorization = `OR ${groupMessageAccess}`;
const groupMessageMediaFlag = `${groupMessageAccess} AS group_message_media`;
const ownerMediaAuthorization = `(mm.owner_id = $2 AND NOT EXISTS (
  SELECT 1 FROM fynx_group_messages gm
  WHERE gm.attachment_media_id = mm.id AND gm.deleted_at IS NULL
))`;
const sql = sqlTemplate
  .replace("${ownerMediaAuthorization}", ownerMediaAuthorization)
  .replace("${groupMessageAuthorization}", groupMessageAuthorization)
  .replace("${groupMessageMediaFlag}", groupMessageMediaFlag)
  .replace("${seasonalMediaAuthorization}", seasonalSqlFragment)
  .replace("${announcementMediaAuthorization}", announcementSqlFragment);
assert.ok(!/\$\{(?:ownerMediaAuthorization|groupMessageAuthorization|groupMessageMediaFlag|seasonalMediaAuthorization|announcementMediaAuthorization)\}/.test(sql), "PostgreSQL test query must not contain an unexpanded JavaScript placeholder");
assert.ok(source.includes("to_regclass('public.marketplace_seasonal_promotions')"), "runtime media route must skip the optional campaign table until it exists");
const db = new Client();
await db.connect();
try {
  await db.query([
    "CREATE TEMP TABLE message_media (id BIGINT PRIMARY KEY, owner_id BIGINT NOT NULL, mime_type TEXT, data BYTEA, storage_provider TEXT NOT NULL DEFAULT 'postgres', object_key TEXT)",
    "CREATE TEMP TABLE messages (media_id BIGINT, sender_id BIGINT, recipient_id BIGINT)",
    "CREATE TEMP TABLE marketplace_listings (id BIGINT PRIMARY KEY, seller_id BIGINT, active BOOLEAN, quantity INTEGER, currency TEXT, media_ids JSONB)",
    "CREATE TEMP TABLE blocks (blocker_id BIGINT, blocked_id BIGINT)",
    "CREATE TEMP TABLE users (id BIGINT PRIMARY KEY, profile_photo_media_id BIGINT)",
    "CREATE TEMP TABLE privacy_settings (user_id BIGINT, profile_visibility TEXT)",
    "CREATE TEMP TABLE friendships (user_id BIGINT, friend_id BIGINT, status TEXT)",
    "CREATE TEMP TABLE statuses (media_id BIGINT, expires_at TIMESTAMPTZ, owner_id BIGINT, audience TEXT)",
    "CREATE TEMP TABLE fynx_group_messages (group_id TEXT, attachment_media_id BIGINT, deleted_at TIMESTAMPTZ, sender_id BIGINT, expires_at TIMESTAMPTZ)",
    "CREATE TEMP TABLE fynx_group_members (group_id TEXT, user_id BIGINT)",
    "CREATE TEMP TABLE fynx_group_member_blocks (group_id TEXT, blocker_user_id BIGINT, blocked_user_id BIGINT)",
    "CREATE TEMP TABLE fynx_announcements (media_id BIGINT, published BOOLEAN, scheduled_at TIMESTAMPTZ)",
    "CREATE TEMP TABLE marketplace_seasonal_promotions (artwork_media_id BIGINT, active BOOLEAN, starts_at TIMESTAMPTZ, ends_at TIMESTAMPTZ)"
  ].join(";"));
  for (const row of [[100,1],[101,4],[106,1],[107,3],[108,2],[109,1],[110,1],[111,4],[112,5],[113,5],[114,99],[115,1],[116,1],[117,60],[118,61],[119,62],[120,63],[121,10],[122,10],[123,10],[124,70],[125,71],[126,70]]) {
    await db.query("INSERT INTO message_media(id,owner_id,mime_type) VALUES($1,$2,'image/jpeg')", row);
  }
  await db.query("INSERT INTO marketplace_listings(id,seller_id,active,quantity,currency,media_ids) VALUES (1,1,TRUE,3,'NGN','[\"100\",\"101\"]'), (2,1,FALSE,3,'NGN','[\"106\"]'), (3,3,TRUE,3,'USD','[\"107\"]'), (4,1,TRUE,0,'NGN','[\"115\"]'), (5,1,TRUE,2,'EUR','[\"116\"]')");
  await db.query("INSERT INTO blocks VALUES(2,3)");
  await db.query("INSERT INTO messages VALUES(109,1,2)");
  await db.query("INSERT INTO users VALUES(1,110),(2,NULL),(3,NULL),(4,111),(5,NULL)");
  await db.query("INSERT INTO privacy_settings VALUES(1,'Everyone'),(4,'My friends')");
  await db.query("INSERT INTO statuses VALUES(112,NOW()+INTERVAL '1 hour',5,'EVERYONE'),(113,NOW()+INTERVAL '1 hour',5,'FRIENDS')");
  await db.query("INSERT INTO marketplace_seasonal_promotions VALUES (117,TRUE,NOW()-INTERVAL '1 hour',NOW()+INTERVAL '1 hour'), (118,FALSE,NOW()-INTERVAL '1 hour',NOW()+INTERVAL '1 hour'), (119,TRUE,NOW()-INTERVAL '2 hours',NOW()-INTERVAL '1 hour'), (120,TRUE,NOW()+INTERVAL '1 hour',NOW()+INTERVAL '2 hours')");
  await db.query("INSERT INTO fynx_announcements VALUES (121,TRUE,NOW()-INTERVAL '1 hour'),(122,TRUE,NOW()+INTERVAL '1 hour'),(123,FALSE,NULL)");
  await db.query("INSERT INTO fynx_group_messages(group_id,attachment_media_id,deleted_at,sender_id,expires_at) VALUES ('group-1',124,NULL,70,NULL),('group-1',125,NULL,71,NULL),('group-1',126,NULL,70,NOW()-INTERVAL '1 second')");
  await db.query("INSERT INTO fynx_group_members(group_id,user_id) VALUES ('group-1',2)");
  await db.query("INSERT INTO fynx_group_member_blocks(group_id,blocker_user_id,blocked_user_id) VALUES ('group-1',2,71)");
  const allowed = async (id, viewer) => (await db.query(sql,[id,viewer])).rows.length > 0;
  const groupMemberMedia = (await db.query(sql,[124,2])).rows[0];
  assert.equal(groupMemberMedia?.group_message_media,true,"current group membership must mark attachment as private group media");
  const cases = [
    [100,2,true,"seller-owned active listing"],
    [101,2,false,"foreign-owned image referenced by listing"],
    [106,2,false,"inactive listing"],
    [107,2,false,"blocked seller"],
    [108,2,true,"owner access"],
    [109,2,true,"message participant access"],
    [110,2,true,"public profile photo"],
    [111,2,false,"private profile photo"],
    [112,2,true,"public status"],
    [113,2,false,"friends-only status without friendship"],
    [114,2,false,"unrelated private media"],
    [115,2,false,"out-of-stock listing denied to buyer"],
    [115,1,true,"seller retains own media access when listing is out of stock"],
    [116,2,false,"unsupported listing currency"],
    [117,2,true,"currently active seasonal banner artwork"],
    [118,2,false,"paused seasonal campaign artwork"],
    [119,2,false,"expired seasonal campaign artwork"],
    [120,2,false,"future seasonal campaign artwork"],
    [121,2,true,"published announcement image"],
    [122,2,false,"future scheduled announcement image"],
    [123,2,false,"unpublished announcement image"],
    [124,2,true,"current group member can retrieve active group attachment"],
    [125,2,false,"a viewer-specific group block denies the blocked sender's attachment"],
    [126,2,false,"expired group message attachment is denied even to a current member"],
    [124,70,false,"former uploader cannot bypass group membership for active group attachment"],
    [124,3,false,"non-member cannot retrieve group attachment"]
  ];
  for (const [id,viewer,expected,name] of cases) assert.equal(await allowed(id,viewer),expected,name);
  console.log(`PostgreSQL media authorization integration tests passed (${cases.length} cases, including campaign and announcement publication windows).`);
} finally {
  await db.end();
}
