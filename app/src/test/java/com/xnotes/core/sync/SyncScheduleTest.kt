package com.xnotes.core.sync

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SyncScheduleTest {

    @Test fun modeParsingFallsBackToDefaults() {
        assertEquals(VisionIntervalMode.INCREMENTS, VisionIntervalMode.fromId(null))
        assertEquals(VisionIntervalMode.INCREMENTS, VisionIntervalMode.fromId("unknown"))
        assertEquals(VisionIntervalMode.HOURS, VisionIntervalMode.fromId("HOURS"))
        assertEquals(VisionIntervalMode.DAYS, VisionIntervalMode.fromId("days"))

        assertEquals(GitIntervalMode.FOLLOW_VISION, GitIntervalMode.fromId(null))
        assertEquals(GitIntervalMode.FOLLOW_VISION, GitIntervalMode.fromId("unknown"))
        assertEquals(GitIntervalMode.HOURS, GitIntervalMode.fromId("hours"))
        assertEquals(GitIntervalMode.DAYS, GitIntervalMode.fromId("DAYS"))
    }

    @Test fun shouldRunVisionRespectsIncrementsAndPendingPages() {
        val everyOne = VisionSchedule(VisionIntervalMode.INCREMENTS, 1)
        assertFalse(SyncSchedule.shouldRunVision(everyOne, pendingIncrements = 1, hasPendingPages = false, lastVisionSyncMs = 0L, nowMs = 1000L))
        assertTrue(SyncSchedule.shouldRunVision(everyOne, pendingIncrements = 1, hasPendingPages = true, lastVisionSyncMs = 0L, nowMs = 1000L))

        val everyThree = VisionSchedule(VisionIntervalMode.INCREMENTS, 3)
        assertFalse(SyncSchedule.shouldRunVision(everyThree, pendingIncrements = 2, hasPendingPages = true, lastVisionSyncMs = 0L, nowMs = 1000L))
        assertTrue(SyncSchedule.shouldRunVision(everyThree, pendingIncrements = 3, hasPendingPages = true, lastVisionSyncMs = 0L, nowMs = 1000L))
    }

    @Test fun shouldRunVisionRespectsHoursAndDays() {
        val twoHours = VisionSchedule(VisionIntervalMode.HOURS, 2)
        val base = 1_000_000L
        assertTrue(SyncSchedule.shouldRunVision(twoHours, pendingIncrements = 0, hasPendingPages = true, lastVisionSyncMs = 0L, nowMs = base))
        assertFalse(SyncSchedule.shouldRunVision(twoHours, pendingIncrements = 10, hasPendingPages = true, lastVisionSyncMs = base, nowMs = base + SyncSchedule.HOUR_MS))
        assertTrue(SyncSchedule.shouldRunVision(twoHours, pendingIncrements = 0, hasPendingPages = true, lastVisionSyncMs = base, nowMs = base + 2 * SyncSchedule.HOUR_MS))

        val oneDay = VisionSchedule(VisionIntervalMode.DAYS, 1)
        assertFalse(SyncSchedule.shouldRunVision(oneDay, pendingIncrements = 1, hasPendingPages = true, lastVisionSyncMs = base, nowMs = base + 23 * SyncSchedule.HOUR_MS))
        assertTrue(SyncSchedule.shouldRunVision(oneDay, pendingIncrements = 1, hasPendingPages = true, lastVisionSyncMs = base, nowMs = base + SyncSchedule.DAY_MS))
    }

    @Test fun shouldRunGitFollowsVisionOrTimerWithDirtyFlag() {
        val follow = GitSchedule(GitIntervalMode.FOLLOW_VISION, 1)
        assertFalse(SyncSchedule.shouldRunGit(follow, afterVisionUpdate = false, gitDirty = true, lastGitSyncMs = 0L, nowMs = 1000L))
        assertTrue(SyncSchedule.shouldRunGit(follow, afterVisionUpdate = true, gitDirty = false, lastGitSyncMs = 1000L, nowMs = 1000L))

        val threeHours = GitSchedule(GitIntervalMode.HOURS, 3)
        val base = 5_000_000L
        assertFalse(SyncSchedule.shouldRunGit(threeHours, afterVisionUpdate = true, gitDirty = false, lastGitSyncMs = 0L, nowMs = base))
        assertTrue(SyncSchedule.shouldRunGit(threeHours, afterVisionUpdate = false, gitDirty = true, lastGitSyncMs = 0L, nowMs = base))
        assertFalse(SyncSchedule.shouldRunGit(threeHours, afterVisionUpdate = true, gitDirty = true, lastGitSyncMs = base, nowMs = base + 2 * SyncSchedule.HOUR_MS))
        assertTrue(SyncSchedule.shouldRunGit(threeHours, afterVisionUpdate = false, gitDirty = true, lastGitSyncMs = base, nowMs = base + 3 * SyncSchedule.HOUR_MS))

        val twoDays = GitSchedule(GitIntervalMode.DAYS, 2)
        assertFalse(SyncSchedule.shouldRunGit(twoDays, afterVisionUpdate = false, gitDirty = true, lastGitSyncMs = base, nowMs = base + SyncSchedule.DAY_MS))
        assertTrue(SyncSchedule.shouldRunGit(twoDays, afterVisionUpdate = false, gitDirty = true, lastGitSyncMs = base, nowMs = base + 2 * SyncSchedule.DAY_MS))
    }
}
