package com.fynx.app.ui

import android.content.Context

/**
 * A local snapshot used to prevent an older remote group-list response from
 * replacing changes made while the request was in flight.
 *
 * The account-scoped store revision is captured before the remote request and
 * checked atomically when its response is saved. This prevents a stale remote
 * snapshot from overwriting any local group or pending-sync mutation.
 */
internal data class FynxGroupListSnapshot(
    val groups: List<FynxGroup>,
    val pendingSyncGroupIds: Set<String>,
    val revision: Long = 0L
)

internal fun fynxGroupListSnapshotIsUnchanged(
    expected: FynxGroupListSnapshot,
    current: FynxGroupListSnapshot
): Boolean = expected == current

internal object FynxGroupListRefreshGuard {
    fun capture(
        context: Context,
        accountKey: String?,
        pendingSyncGroupIds: Set<String>
    ): FynxGroupListSnapshot = synchronized(FynxGroupsStore) {
        FynxGroupListSnapshot(
            groups = FynxGroupsStore.load(context, accountKey),
            pendingSyncGroupIds = pendingSyncGroupIds.toSet(),
            revision = FynxGroupsStore.revision(context, accountKey)
        )
    }

    fun saveIfUnchanged(
        context: Context,
        accountKey: String?,
        expected: FynxGroupListSnapshot,
        remoteGroups: List<FynxGroup>
    ): Boolean = synchronized(FynxGroupsStore) {
        val current = FynxGroupListSnapshot(
            groups = FynxGroupsStore.load(context, accountKey),
            pendingSyncGroupIds = FynxGroupsStore.pendingSyncGroups(context, accountKey),
            revision = FynxGroupsStore.revision(context, accountKey)
        )
        if (!fynxGroupListSnapshotIsUnchanged(expected, current)) {
            return@synchronized false
        }

        FynxGroupsStore.saveIfRevisionMatches(context, remoteGroups, accountKey, expected.revision)
    }
}
