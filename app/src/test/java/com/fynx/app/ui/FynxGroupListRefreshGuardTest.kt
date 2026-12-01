package com.fynx.app.ui

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class FynxGroupListRefreshGuardTest {
    private val baseline = FynxGroupListSnapshot(
        groups = emptyList(),
        pendingSyncGroupIds = emptySet()
    )

    @Test
    fun unchangedAccountSnapshotAllowsRemoteRefresh() {
        assertTrue(fynxGroupListSnapshotIsUnchanged(baseline, baseline.copy()))
    }

    @Test
    fun locallyAddedOrEditedGroupRejectsOlderRemoteSnapshot() {
        val locallyChanged = baseline.copy(
            groups = listOf(
                FynxGroup(
                    id = "group-1",
                    name = "Local group",
                    description = "Local description",
                    visibility = FynxGroupVisibility.PRIVATE,
                    ownerUsername = "owner",
                    members = listOf(FynxGroupMember("owner", FynxGroupRole.ADMIN))
                )
            )
        )

        assertFalse(fynxGroupListSnapshotIsUnchanged(baseline, locallyChanged))
    }

    @Test
    fun accountRevisionChangeRejectsOlderRemoteSnapshotEvenWhenRowsLookIdentical() {
        val locallyChanged = baseline.copy(revision = baseline.revision + 1L)

        assertFalse(fynxGroupListSnapshotIsUnchanged(baseline, locallyChanged))
    }

    @Test
    fun pendingSyncMutationRejectsOlderRemoteSnapshot() {
        val locallyChanged = baseline.copy(pendingSyncGroupIds = setOf("group-pending"))

        assertFalse(fynxGroupListSnapshotIsUnchanged(baseline, locallyChanged))
    }
}
