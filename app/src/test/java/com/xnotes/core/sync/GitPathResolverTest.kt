package com.xnotes.core.sync

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class GitPathResolverTest {

    @Test fun resolvesHomeAndSubdirectories() {
        assertEquals("", GitPathResolver.resolveTargetDir(""))
        assertEquals("", GitPathResolver.resolveTargetDir("~"))
        assertEquals("", GitPathResolver.resolveTargetDir("~/"))
        assertEquals("", GitPathResolver.resolveTargetDir("/"))
        assertEquals("notes/physics", GitPathResolver.resolveTargetDir("~/notes/physics/"))
        assertEquals("a/b", GitPathResolver.resolveTargetDir("a//b\\"))
        assertEquals("sub", GitPathResolver.resolveTargetDir("/sub/"))
    }

    @Test(expected = IllegalArgumentException::class)
    fun rejectsParentTraversal() {
        GitPathResolver.resolveTargetDir("~/../secret")
    }

    @Test(expected = IllegalArgumentException::class)
    fun rejectsTildeUserSyntax() {
        GitPathResolver.resolveTargetDir("~other/notes")
    }

    @Test fun repoCacheNamesAreDeterministicAndNormalized() {
        val a = GitPathResolver.repoCacheDirName("https://github.com/User/Repo.git/")
        val b = GitPathResolver.repoCacheDirName("  https://github.com/user/repo.git ")
        val c = GitPathResolver.repoCacheDirName("https://github.com/user/other.git")
        assertEquals(16, a.length)
        assertEquals(a, b)
        assertNotEquals(a, c)
        assertTrue(a.matches(Regex("^[0-9a-f]{16}$")))
    }
}
