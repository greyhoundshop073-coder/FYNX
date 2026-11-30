package com.fynx.app.ui

import android.content.Context

/**
 * A local snapshot used to prevent an older remote group-list response from
 * replacing changes made while the request was in flight.
 *
 * The canonical GroupsStore on this branch exposes synchronized mutations,
 * load() and save(). Locking on the store object makes the compare-and-save
 * atomic with those existing mutations without changing Chat 1's protected
 * foundation file or importing an unmerged API dependency.
 */
internal data class FynxGroupListSnapshot(
    val groups: List<FynxGroup>,
    val pendingSyncGroupIds: Set<String>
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
            pendingSyncGroupIds = pendingSyncGroupIds.toSet()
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
            pendingSyncGroupIds = FynxGroupsStore.pendingSyncGroups(context, accountKey)
        )
        if (!fynxGroupListSnapshotIsUnchanged(expected, current)) {
            return@synchronized false
        }

        FynxGroupsStore.save(context, remoteGroups, accountKey)
        true
    }
}
