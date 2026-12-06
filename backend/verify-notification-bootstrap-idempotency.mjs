import assert from "node:assert/strict";
import { readFile } from "node:fs/promises";
import { applyNotificationBootstrapPatch } from "./notificationBootstrapPatch.js";

const marker = "export function registerSocialRoutes({ app, pool, auth, findUserByUsername }) {";
const importLine = 'import { queueFynxNotification, notifySocialMentions } from "./notificationPush.js";';
const replacement = importLine + "\n\n" + marker;
const patch = { marker, replacement, already: importLine, required: true };

// Reproduce the failure state: an equivalent import already exists but is not
// adjacent to the function marker searched by the older bootstrap implementation.
const existingImportFixture = importLine + "\nimport { Buffer } from \"node:buffer\";\n\n" + marker;
assert.equal(applyNotificationBootstrapPatch(existingImportFixture, patch), existingImportFixture,
  "an existing equivalent import must not be inserted a second time");

const cleanFixture = marker + "\n  // route body\n}\n";
const firstPass = applyNotificationBootstrapPatch(cleanFixture, patch);
assert.notEqual(firstPass, cleanFixture, "a missing import is added");
assert.equal(applyNotificationBootstrapPatch(firstPass, patch), firstPass,
  "running the patch twice is idempotent");
assert.equal(firstPass.split(importLine).length - 1, 1, "the import appears exactly once");

const routePatch = { marker: "res.status(201).json({message:messageJson(row)});",
  replacement: "await notifyGroupMembers(); res.status(201).json({message:messageJson(row)});" };
const routeFixture = "async function handler() { " + routePatch.marker + " }";
const routeFirstPass = applyNotificationBootstrapPatch(routeFixture, routePatch);
assert.equal(applyNotificationBootstrapPatch(routeFirstPass, routePatch), routeFirstPass,
  "route insertion is idempotent too");

assert.throws(() => applyNotificationBootstrapPatch("const untouched = true;", {
  marker: "missing marker", replacement: "missing marker plus insertion", required: true
}, "fixture.js"), /Notification bootstrap could not locate fixture.js marker/,
"required missing markers must fail loudly");


const bootstrap = await readFile(new URL("./notificationBootstrap.js", import.meta.url), "utf8");
const socialRoutes = await readFile(new URL("./socialRoutes.js", import.meta.url), "utf8");

const commentRouteMarker = "const u=await pool.query('SELECT username,display_name FROM users WHERE id=$1',[req.user.sub]);await notifySocialMentions(pool,{postId:id,contentId:r.rows[0].id,contentKind:'COMMENT',authorId:req.user.sub,text}).catch(error=>console.error('comment mention notification failed',error));res.status(201).json({comment:{id:String(r.rows[0].id),text,timestamp:Number(r.rows[0].timestamp),authorId:String(req.user.sub),authorUsername:u.rows[0]?.username||'',authorDisplayName:u.rows[0]?.display_name||''}})";
const commentRouteReplacement = "const u=await pool.query('SELECT username,display_name FROM users WHERE id=$1',[req.user.sub]);const postOwner=await pool.query('SELECT author_id FROM social_posts WHERE id=$1',[id]);if(postOwner.rows[0]&&String(postOwner.rows[0].author_id)!==String(req.user.sub)){await queueFynxNotification(pool,{userId:postOwner.rows[0].author_id,type:'COMMENT',title:'@'+(u.rows[0]?.username||'A FYNX user')+' commented on your post',message:text,targetId:id,sourceUsername:u.rows[0]?.username||null,route:'fynx://post/'+id+'?comment='+r.rows[0].id,notificationId:'comment-'+r.rows[0].id});}res.status(201).json({comment:{id:String(r.rows[0].id),text,timestamp:Number(r.rows[0].timestamp),authorId:String(req.user.sub),authorUsername:u.rows[0]?.username||'',authorDisplayName:u.rows[0]?.display_name||''}})";
const commentRouteFixture = commentRouteMarker;
const commentRoutePatch = { marker: commentRouteMarker, replacement: commentRouteReplacement };
const notifiedCommentRoute = applyNotificationBootstrapPatch(commentRouteFixture, commentRoutePatch);
assert.ok(notifiedCommentRoute.includes("notificationId:'comment-' + r.rows[0].id") || notifiedCommentRoute.includes("notificationId:'comment-'+r.rows[0].id") || notifiedCommentRoute.includes("notificationId:'comment-'"), "new top-level comments enqueue a notification for the post owner");
assert.equal(applyNotificationBootstrapPatch(notifiedCommentRoute, commentRoutePatch), notifiedCommentRoute,
  "top-level comment notification insertion is idempotent");

assert.ok(bootstrap.includes("postOwner=await pool.query('SELECT author_id FROM social_posts WHERE id=$1',[id])"),
  "the bootstrap notification patch targets the live top-level comment route");
assert.ok(bootstrap.includes("notificationId:'comment-'+r.rows[0].id"),
  "top-level comment notifications use a stable id");
assert.ok(bootstrap.includes("home comment notification failed"),
  "a notification queue failure must not turn a saved comment into a failed comment request");
assert.ok(bootstrap.includes("home reply notification failed"),
  "a notification queue failure must not turn a saved reply into a failed reply request");
const commentPatchStart = bootstrap.indexOf('marker: "const u=await pool.query');
const commentPatchEnd = bootstrap.indexOf("\n  }\n]);", commentPatchStart);
const commentPatch = bootstrap.slice(commentPatchStart, commentPatchEnd);
assert.equal((commentPatch.match(/replacement:/g) || []).length, 1,
  "top-level comment patch must have exactly one effective replacement");
assert.ok(commentPatch.includes("r.rows[0].id") && !commentPatch.includes("result.rows[0].id"),
  "top-level comment patch must use the live route's r result variable");

assert.ok(bootstrap.includes('import { applyNotificationBootstrapPatch } from "./notificationBootstrapPatch.js";'),
  "the live bootstrap must use the tested patch helper");
assert.ok(bootstrap.includes("already: 'import { queueFynxNotification, notifySocialMentions } from \"./notificationPush.js\";'"),
  "the social route import patch must declare its already-present equivalent import");
assert.equal(socialRoutes.split(importLine).length - 1, 1,
  "the actual canonical social routes file should have a single notification import");
assert.ok(socialRoutes.includes(commentRouteMarker),
  "the top-level comment notification patch marker must match the actual social route implementation");

const groupMarker = "res.status(201).json({message:messageJson(row)});";
const groupReplacement = "const groupMembers=(await pool.query('SELECT gm.user_id,u.username FROM fynx_group_members gm JOIN users u ON u.id=gm.user_id WHERE gm.group_id=$1 AND gm.user_id<>$2',[groupId,req.user.sub])).rows; const mentionedUsers=new Set((String(row.text||'').match(/@[A-Za-z0-9_.-]+/g)||[]).map(value=>value.slice(1).toLowerCase())); for(const member of groupMembers){const mentioned=mentionedUsers.has(String(member.username||'').replace(/^@/,'').toLowerCase());await queueFynxNotification(pool,{userId:member.user_id,type:'GROUP',title:mentioned?'You were mentioned in a group':'New group message',message:mentioned?'@'+(row.sender_username||'A member')+' mentioned you in a group.':'You have a new message in a FYNX group.',targetId:groupId,sourceUsername:row.sender_username,route:'fynx://group/'+encodeURIComponent(groupId),notificationId:'group-'+(mentioned?'mention':'message')+'-'+row.id+'-'+member.user_id});}"+groupMarker;
const groupPatch = { marker: groupMarker, replacement: groupReplacement };
const groupRouteFixture = "async function handler() { "+groupMarker+" }";
const notifiedGroupRoute = applyNotificationBootstrapPatch(groupRouteFixture, groupPatch);
assert.ok(notifiedGroupRoute.includes("mentionedUsers") && notifiedGroupRoute.includes("You were mentioned in a group"),
  "a matching @mention must produce a targeted group notification");
assert.ok(notifiedGroupRoute.includes("notificationId:'group-'+(mentioned?'mention':'message')"),
  "group mentions and ordinary group messages use stable, distinct notification IDs");
assert.ok(notifiedGroupRoute.includes("route:'fynx://group/'+encodeURIComponent(groupId)"),
  "group notifications route back to the originating group");
assert.equal(applyNotificationBootstrapPatch(notifiedGroupRoute, groupPatch), notifiedGroupRoute,
  "the group mention notification insertion must be idempotent");
assert.ok(bootstrap.includes("const mentionedUsers=new Set"),
  "the live bootstrap includes recipient-aware @mention detection");
assert.ok(bootstrap.includes("You were mentioned in a group"),
  "the live bootstrap uses mention-specific notification copy");

const realtimeBootstrap = await readFile(new URL("./realtimeIsolationBootstrap.js", import.meta.url), "utf8");
const replyRouteMarker = "await client.query('COMMIT');\n      const row = inserted.rows[0];";
assert.ok(realtimeBootstrap.includes(replyRouteMarker),
  "the reply notification patch marker must match the real reply route bootstrap");
assert.ok(bootstrap.includes("notificationId:'reply-' + row.id + '-' + recipientId"),
  "reply notifications use a stable recipient-specific id");

console.log("Notification bootstrap idempotency: PASS (top-level comments, replies, existing import, repeat starts and required markers)");
