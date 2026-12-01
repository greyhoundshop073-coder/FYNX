package com.fynx.app.ui

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class FynxGroupMemberActionPolicyTest {
    @Test
    fun onlyAnAdminCanPromoteOrDemoteMembers() {
        assertTrue(
            canChangeGroupMemberRole(
                actorRole = "ADMIN",
                targetRole = "MEMBER",
                actorUsername = "owner",
                targetUsername = "@member",
                ownerUsername = "@owner"
            )
        )
        assertTrue(
            canChangeGroupMemberRole(
                actorRole = "admin",
                targetRole = "MODERATOR",
                actorUsername = "owner",
                targetUsername = "moderator",
                ownerUsername = "owner"
            )
        )
        assertFalse(
            canChangeGroupMemberRole(
                actorRole = "MODERATOR",
                targetRole = "MEMBER",
                actorUsername = "moderator",
                targetUsername = "member",
                ownerUsername = "owner"
            )
        )
    }

    @Test
    fun managersCanRemoveOnlyRolesAllowedByTheServerContract() {
        assertTrue(canRemoveGroupMember("ADMIN", "MEMBER", "owner", "member", "owner"))
        assertTrue(canRemoveGroupMember("ADMIN", "MODERATOR", "owner", "moderator", "owner"))
        assertTrue(canRemoveGroupMember("MODERATOR", "MEMBER", "moderator", "member", "owner"))
        assertFalse(canRemoveGroupMember("MODERATOR", "MODERATOR", "moderator", "otherMod", "owner"))
        assertFalse(canRemoveGroupMember("MEMBER", "MEMBER", "member", "other", "owner"))
    }

    @Test
    fun neitherOwnerNorActorCanBeChangedOrRemovedFromThisDirectory() {
        assertFalse(canChangeGroupMemberRole("ADMIN", "MODERATOR", "owner", "owner", "owner"))
        assertFalse(canChangeGroupMemberRole("ADMIN", "MEMBER", "owner", "another", "another"))
        assertFalse(canRemoveGroupMember("ADMIN", "MEMBER", "owner", "owner", "owner"))
        assertFalse(canRemoveGroupMember("ADMIN", "ADMIN", "owner", "coAdmin", "owner"))
    }

    @Test
    fun rolePolicyNormalizesCaseAndLeadingAtSign() {
        assertTrue(canChangeGroupMemberRole("admin", "member", "@owner", "@person", "owner"))
        assertTrue(canRemoveGroupMember("moderator", "member", "@mod", "@person", "owner"))
    }
}
