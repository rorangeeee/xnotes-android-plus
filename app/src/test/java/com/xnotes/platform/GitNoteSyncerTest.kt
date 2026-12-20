package com.xnotes.platform

import org.eclipse.jgit.api.Git
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class GitNoteSyncerTest {

    @get:Rule val temp = TemporaryFolder()

    @Test fun syncsToRootAndSubdirDetectsConflictAndForceSyncPreservesUnrelatedFiles() {
        val bareRemote = temp.newFolder("remote.git")
        Git.init().setBare(true).setDirectory(bareRemote).call().close()
        val remoteUrl = bareRemote.toURI().toString()

        // Seed remote with an unrelated file on branch "main".
        val seedClone = temp.newFolder("seed")
        Git.init().setDirectory(seedClone).call().use { g ->
            g.remoteAdd().setName("origin").setUri(org.eclipse.jgit.transport.URIish(remoteUrl)).call()
            File(seedClone, "README.md").writeText("keep me\n", Charsets.UTF_8)
            g.add().addFilepattern("README.md").call()
            g.commit().setAuthor("Seed", "seed@local").setMessage("init").call()
            g.branchCreate().setName("main").call()
            g.checkout().setName("main").call()
            g.push().setRemote("origin").setRefSpecs(org.eclipse.jgit.transport.RefSpec("refs/heads/main:refs/heads/main")).call()
        }

        val syncer = GitNoteSyncer(temp.newFolder("repos"), temp.newFolder("git_home"))
        val localNoteDir = temp.newFolder("local_note")
        val mdFile = File(localNoteDir, "Calculus.md").apply { writeText("# v1\n", Charsets.UTF_8) }
        val assetsDir = File(localNoteDir, "assets/calc_1").apply { mkdirs() }
        File(assetsDir, "p001_fig_abc123.png").writeBytes(byteArrayOf(1, 2, 3, 4))

        // 1. Initial sync to ~/math/notes
        val params = GitNoteSyncer.GitSyncParams(
            repoUrl = remoteUrl,
            targetDir = "~/math/notes",
            branch = "main",
            username = "",
            token = "",
            authorName = "Tester",
            authorEmail = "test@local",
            markdownFile = mdFile,
            markdownFileName = "Calculus.md",
            localAssetsSlugDir = assetsDir,
            assetSlug = "calc_1",
            commitMessage = "sync v1",
        )
        val first = syncer.sync(params, force = false)
        assertTrue("Expected Success, got $first", first is GitNoteSyncer.GitSyncResult.Success)

        // 2. External clone pushes a conflicting commit editing the same file + adding OTHER.md.
        val otherClone = temp.newFolder("other")
        Git.cloneRepository().setURI(remoteUrl).setDirectory(otherClone).setBranch("main").call().use { g ->
            File(otherClone, "math/notes/Calculus.md").writeText("# remote edit\n", Charsets.UTF_8)
            File(otherClone, "OTHER.md").writeText("unrelated\n", Charsets.UTF_8)
            g.add().addFilepattern(".").call()
            g.commit().setAuthor("Other", "other@local").setMessage("external edit").call()
            g.push().setRemote("origin").call()
        }

        // 3. Local edits and normal sync -> MUST return Conflict!
        mdFile.writeText("# local v2\n", Charsets.UTF_8)
        File(assetsDir, "p001_fig_abc123.png").delete()
        val conflict = syncer.sync(params.copy(commitMessage = "sync v2"), force = false)
        assertTrue("Expected Conflict, got $conflict", conflict is GitNoteSyncer.GitSyncResult.Conflict)

        // 4. Force sync resolves conflict, removes stale asset, keeps README.md and OTHER.md intact!
        val forced = syncer.sync(params.copy(commitMessage = "force sync v2"), force = true)
        assertTrue("Expected Success on force sync, got $forced", forced is GitNoteSyncer.GitSyncResult.Success)

        val verifyClone = temp.newFolder("verify")
        Git.cloneRepository().setURI(remoteUrl).setDirectory(verifyClone).setBranch("main").call().use { g ->
            assertEquals("keep me\n", File(verifyClone, "README.md").readText(Charsets.UTF_8))
            assertEquals("unrelated\n", File(verifyClone, "OTHER.md").readText(Charsets.UTF_8))
            assertEquals("# local v2\n", File(verifyClone, "math/notes/Calculus.md").readText(Charsets.UTF_8))
            assertFalse(File(verifyClone, "math/notes/assets/calc_1/p001_fig_abc123.png").exists())
        }
    }
}
