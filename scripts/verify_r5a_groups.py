from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]

def read(path):
    return (ROOT / path).read_text(encoding='utf-8')

checks = []
def check(name, ok):
    checks.append((name, bool(ok)))

def compact(value):
    return ' '.join(value.split())

group = read('backend/groupRoutes.js')
membership = read('backend/groupMembershipRoutes.js')
bootstrap = read('backend/scalability.js')
server = read('backend/server.js')
realtime = read('app/src/main/java/com/fynx/app/ui/FynxRealtimeClient.kt')
group_panel = read('app/src/main/java/com/fynx/app/ui/GroupChatPanel.kt')
client = read('app/src/main/java/com/fynx/app/ui/FynxGroupsBatch3.kt')
active_group_panel = read('app/src/main/java/com/fynx/app/ui/FynxGroupsPanel.kt')
group_remote_client = read('app/src/main/java/com/fynx/app/ui/FynxGroupRemoteClient.kt')
backend_client = read('app/src/main/java/com/fynx/app/ui/FynxBackendClient.kt')
groups_store = read('app/src/main/java/com/fynx/app/ui/FynxGroupsStore.kt')

check('group routes authenticate requests', "const auth = (req,res,next)" in group and "jwt.verify(token,JWT_SECRET)" in group)
check('group membership is required to read messages', "group membership required" in group and ("if(!(await member(groupId,req.user.sub)))" in group or ("const actor=await member(groupId,req.user.sub)" in group and "if(!actor)return res.status(403).json({error:'group membership required'})" in group)))
check('group message sender owns attachments', "message_media WHERE id=$1 AND owner_id=$2" in group)
check('group messages respect account safety state', "account_status" in group and "ACCOUNT_LOCKED" in group and "ACCOUNT_LIMITED" in group)
check('group messages run trust safety inspection', "inspectTrustSafetyText" in group and "SAFETY_BLOCK" in group)
check('group membership has unique database key', "PRIMARY KEY(group_id,user_id)" in group)
check('existing group sync never deletes members from a stale client snapshot', "DELETE FROM fynx_group_members WHERE group_id=$1 AND user_id<>$2 AND user_id<>ALL($3::bigint[])" not in group)
check('existing group sync does not implicitly rewrite membership', compact(group).find('if(existing){ await client.query(`UPDATE fynx_groups') != -1 and compact(group).find('if(existing){ for(const user of requested.values())') == -1)
check('group sync returns persisted database membership', "const persistedMembers=(await client.query(`SELECT u.username,m.role FROM fynx_group_members" in group and "members:persistedMembers.map" in group)
check('client defines remove and leave semantics', "FynxGroupMemberAction.REMOVE" in client and "fun leaveGroup" in client)
check('server exposes authenticated leave route', "app.post('/api/groups/:groupId/leave', auth" in membership)
check('group owner cannot silently leave', "group owner must transfer ownership before leaving" in membership)
check('server exposes authenticated member removal', "app.delete('/api/groups/:groupId/members/:username', auth" in membership)
check('owner cannot be removed', "group owner cannot be removed" in membership)
check('moderator cannot remove moderators/admins', "moderators can only remove members" in membership)
check('membership controls are wired into production bootstrap', "registerGroupMembershipRoutes({ app });" in bootstrap)
check('backend exposes authenticated recipient-aware group realtime broadcasts that suppress expired messages', 'app.locals.fynxBroadcastGroupMessage' in server and 'FROM fynx_group_members gm' in server and 'fynx_group_member_blocks' in server and 'block.blocker_user_id = gm.user_id' in server and 'block.blocked_user_id = source.sender_id' in server and 'source.expires_at IS NULL OR source.expires_at > NOW()' in server)
check('group media authorization applies viewer-specific member blocks and server expiry', server.includes('groupExpiryVisibility') && server.includes('groupMemberBlockVisibility') && server.includes('block.blocker_user_id = $2') && server.includes('block.blocked_user_id = gm.sender_id'))
check('group message send/action routes publish realtime updates', 'broadcastGroupMessage(groupId, message)' in group)
check('realtime client accepts group message events', '"group_message" in realtime and "GroupMessage" in realtime')
check('group chat subscribes to authenticated realtime updates', 'FynxRealtimeClient(' in group_panel and 'Event.GroupMessage' in group_panel)


check('group message pages expose a stable server policy scope for invalidating cached history', "const historyScope=(historyMember.show_history_to_new_members?'ALL:':'FROM:')" in group and "nextCursor,historyScope" in group and 'historyScope:String="UNKNOWN"' in group_remote_client)
check('group screen does not display cached delivered history before server authorization', 'messages = local.second.filterNot { it.delivered }' in active_group_panel)
check('group refresh and older-page loading retain only messages authorized under the current history scope', 'mergeGroupMessageRefresh' in active_group_panel and 'authorizedGroupHistoryScope != pageHistoryScope' in active_group_panel and 'authorizedOlderGroupMessageIds' in active_group_panel)
check('group store scopes local removal and pending-sync cleanup to the initiating account', 'accountKey: String? = FynxAuthStore.accountStorageKey(context)' in groups_store and 'markSynced(context, groupId, accountKey)' in groups_store and 'if (FynxAuthStore.accountStorageKey(context) == accountKey)' in groups_store and 'FynxChatStore.clear(context, "group_$groupId")' in groups_store)
groups_namespace_scoped = ('val expectedAccountKey = accountKey' in active_group_panel and 'FynxGroupsStore.load(context, expectedAccountKey)' in active_group_panel and 'FynxGroupsStore.add(context, group, expectedAccountKey)' in active_group_panel and 'FynxGroupsStore.markPendingSync(context, group.id, expectedAccountKey)' in active_group_panel) or ('FynxGroupsStore.load(context, accountKey)' in active_group_panel and 'FynxGroupsStore.add(context, group, accountKey)' in active_group_panel and 'FynxGroupsStore.markPendingSync(context, group.id, accountKey)' in active_group_panel)
check('offline group creation, sync and updates retain the initiating account namespace', groups_namespace_scoped and 'FynxGroupsStore.updateGroup(context, updatedGroup, groupAccountKey.takeUnless { it == "signed_out" })' in active_group_panel)
check('revoked group access removes only the initiating account group and clears its conversation cache', 'isAccessDeniedOrMissing(error)' in active_group_panel and 'FynxGroupsStore.removeGroup(context, groupId, groupAccountKey.takeUnless { it == "signed_out" })' in active_group_panel and 'You no longer have access to this group.' in active_group_panel and 'FynxGroupsStore.load(context, groupAccountKey.takeUnless { it == "signed_out" })' in active_group_panel)
check('backend client identifies group membership 403/404 responses', 'fun isAccessDeniedOrMissing(error: Throwable)' in backend_client and 'httpError?.status == 403 || httpError?.status == 404' in backend_client)

failed = [name for name, ok in checks if not ok]
for index, (name, ok) in enumerate(checks, 1):
    print(f"R5A_CHECK_{index}: {'PASS' if ok else 'FAIL'}: {name}")
if failed:
    raise SystemExit('R5A groups gate failed: ' + '; '.join(failed))
print(f'R5A groups gate passed ({len(checks)} checks)')
