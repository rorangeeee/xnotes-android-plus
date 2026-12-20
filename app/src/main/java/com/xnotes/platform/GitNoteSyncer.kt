package com.xnotes.platform

import com.xnotes.core.sync.GitPathResolver
import org.eclipse.jgit.api.Git
import org.eclipse.jgit.api.ResetCommand
import org.eclipse.jgit.lib.Config
import org.eclipse.jgit.lib.Constants
import org.eclipse.jgit.lib.ObjectId
import org.eclipse.jgit.revwalk.RevWalk
import org.eclipse.jgit.storage.file.FileBasedConfig
import org.eclipse.jgit.transport.RefSpec
import org.eclipse.jgit.transport.RemoteRefUpdate
import org.eclipse.jgit.transport.URIish
import org.eclipse.jgit.transport.UsernamePasswordCredentialsProvider
import org.eclipse.jgit.util.FS
import org.eclipse.jgit.util.SystemReader
import java.io.File
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.locks.ReentrantLock
import kotlin.concurrent.withLock

/**
 * Pure-Java Eclipse JGit synchronizer for per-notebook Markdown + asset directories.
 *
 * Conflict policy (intentional): never attempts a 3-way merge of external remote edits. If the
 * remote branch has commits not reachable from local HEAD or rejects a push as non-fast-forward,
 * returns [GitSyncResult.Conflict]. When called with `force = true`, aligns onto the remote branch
 * (preserving unrelated repo files), overwrites this notebook's Markdown and asset slug directory,
 * commits, and pushes (falling back to force-push if rejected).
 */
class GitNoteSyncer(
    private val reposRoot: File,
    private val gitHomeDir: File,
) {
    data class GitSyncParams(
        val repoUrl: String,
        val targetDir: String,
        val branch: String,
        val username: String,
        val token: String,
        val authorName: String,
        val authorEmail: String,
        val markdownFile: File,
        val markdownFileName: String,
        val localAssetsSlugDir: File?,
        val assetSlug: String,
        val commitMessage: String,
    )

    sealed class GitSyncResult {
        data class Success(val committed: Boolean, val branch: String, val message: String) : GitSyncResult()
        data class Conflict(val message: String) : GitSyncResult()
        data class Error(val message: String) : GitSyncResult()
    }

    private val repoLocks = ConcurrentHashMap<String, ReentrantLock>()

    fun sync(params: GitSyncParams, force: Boolean = false): GitSyncResult {
        val repoUrl = params.repoUrl.trim()
        if (repoUrl.isEmpty()) return GitSyncResult.Error("Git repository URL is empty.")
        if (!params.markdownFile.exists()) return GitSyncResult.Error("Local Markdown file does not exist yet.")

        val relTargetDir = try {
            GitPathResolver.resolveTargetDir(params.targetDir)
        } catch (e: IllegalArgumentException) {
            return GitSyncResult.Error(e.message ?: "Invalid target directory.")
        }

        ensureSystemReader(gitHomeDir)
        val cacheName = GitPathResolver.repoCacheDirName(repoUrl)
        val lock = repoLocks.getOrPut(cacheName) { ReentrantLock() }

        return lock.withLock {
            runCatching {
                syncLocked(params, repoUrl, relTargetDir, cacheName, force)
            }.getOrElse { err ->
                GitSyncResult.Error(err.message ?: err.javaClass.simpleName)
            }
        }
    }

    private fun syncLocked(
        params: GitSyncParams,
        repoUrl: String,
        relTargetDir: String,
        cacheName: String,
        force: Boolean,
    ): GitSyncResult {
        reposRoot.mkdirs()
        val repoDir = File(reposRoot, cacheName)
        val creds = if (params.token.isNotBlank()) {
            UsernamePasswordCredentialsProvider(params.username.ifBlank { "git" }, params.token)
        } else {
            null
        }

        val git = openOrInitRepo(repoDir, repoUrl, creds)
        return git.use { g ->
            // Fetch remote state first.
            runCatching {
                g.fetch()
                    .setRemote("origin")
                    .setRemoveDeletedRefs(true)
                    .setRefSpecs(RefSpec("+refs/heads/*:refs/remotes/origin/*"))
                    .apply { if (creds != null) setCredentialsProvider(creds) }
                    .call()
            }

            val branch = params.branch.trim().ifEmpty { detectRemoteBranch(g) ?: "main" }
            val remoteRef = g.repository.findRef("refs/remotes/origin/$branch")
            val remoteCommitId: ObjectId? = remoteRef?.objectId
            val localHeadId: ObjectId? = g.repository.resolve(Constants.HEAD)
            val localBranchRef = g.repository.findRef("refs/heads/$branch")

            if (force) {
                if (remoteCommitId != null) {
                    g.checkout()
                        .setName(branch)
                        .setCreateBranch(localBranchRef == null)
                        .setStartPoint(remoteRef.name)
                        .setForced(true)
                        .call()
                    g.reset()
                        .setMode(ResetCommand.ResetType.HARD)
                        .setRef(remoteRef.name)
                        .call()
                } else {
                    ensureLocalBranch(g, branch, localHeadId, localBranchRef != null)
                }
            } else {
                if (remoteCommitId != null && localHeadId != null && remoteCommitId != localHeadId) {
                    val remoteMergedIntoLocal = RevWalk(g.repository).use { walk ->
                        val localCommit = walk.parseCommit(localHeadId)
                        val remoteCommit = walk.parseCommit(remoteCommitId)
                        walk.isMergedInto(remoteCommit, localCommit)
                    }
                    if (!remoteMergedIntoLocal) {
                        return GitSyncResult.Conflict(
                            "Remote branch '$branch' has diverged or has newer commits. Resolve conflicts manually or use Force Sync.",
                        )
                    }
                }
                if (localHeadId == null && remoteCommitId != null) {
                    g.checkout()
                        .setName(branch)
                        .setCreateBranch(localBranchRef == null)
                        .setStartPoint(remoteRef.name)
                        .setForced(true)
                        .call()
                } else {
                    ensureLocalBranch(g, branch, localHeadId, localBranchRef != null)
                }
            }

            // Copy notebook Markdown and mirror its isolated assets/<slug>/ directory.
            val targetBase = if (relTargetDir.isEmpty()) repoDir else File(repoDir, relTargetDir)
            targetBase.mkdirs()

            val dstMd = File(targetBase, params.markdownFileName)
            params.markdownFile.copyTo(dstMd, overwrite = true)

            val relMdPath = joinRelPath(relTargetDir, params.markdownFileName)
            val relAssetsDir = joinRelPath(relTargetDir, "assets/${params.assetSlug}")
            val dstAssetsDir = File(repoDir, relAssetsDir)
            val srcAssetsDir = params.localAssetsSlugDir

            val expectedAssetNames = HashSet<String>()
            if (srcAssetsDir != null && srcAssetsDir.isDirectory) {
                dstAssetsDir.mkdirs()
                srcAssetsDir.listFiles()?.forEach { src ->
                    if (src.isFile && src.name.endsWith(".png", ignoreCase = true)) {
                        expectedAssetNames.add(src.name)
                        src.copyTo(File(dstAssetsDir, src.name), overwrite = true)
                    }
                }
            }
            val hadExistingAssets = dstAssetsDir.isDirectory
            if (hadExistingAssets) {
                dstAssetsDir.listFiles()?.forEach { existing ->
                    if (existing.isFile && existing.name !in expectedAssetNames) {
                        existing.delete()
                    }
                }
            }

            // Stage Markdown + additions + deletions under assets/<slug>/.
            g.add().addFilepattern(relMdPath).call()
            if (expectedAssetNames.isNotEmpty()) {
                g.add().addFilepattern(relAssetsDir).call()
            }
            if (hadExistingAssets) {
                g.add().addFilepattern(relAssetsDir).setUpdate(true).call()
            }

            val status = g.status().call()
            val committed = if (!status.isClean) {
                val author = params.authorName.trim().ifEmpty { "xnotes+" }
                val email = params.authorEmail.trim().ifEmpty { "xnotes@local" }
                g.commit()
                    .setAuthor(author, email)
                    .setCommitter(author, email)
                    .setMessage(params.commitMessage)
                    .call()
                true
            } else {
                false
            }

            // Push only if we have a local HEAD commit.
            if (g.repository.resolve(Constants.HEAD) == null) {
                return GitSyncResult.Success(committed = false, branch = branch, message = "Nothing to push.")
            }

            val spec = RefSpec("HEAD:refs/heads/$branch")
            val pushResults = g.push()
                .setRemote("origin")
                .setRefSpecs(spec)
                .setForce(false)
                .apply { if (creds != null) setCredentialsProvider(creds) }
                .call()

            val update = pushResults.firstOrNull()?.remoteUpdates?.firstOrNull()
            val pushStatus = update?.status
            if (pushStatus == RemoteRefUpdate.Status.OK || pushStatus == RemoteRefUpdate.Status.UP_TO_DATE || pushStatus == null) {
                return GitSyncResult.Success(
                    committed = committed,
                    branch = branch,
                    message = if (committed) "Synced to $branch." else "Already up to date on $branch.",
                )
            }

            if (force && (
                    pushStatus == RemoteRefUpdate.Status.REJECTED_NONFASTFORWARD ||
                        pushStatus == RemoteRefUpdate.Status.REJECTED_OTHER_REASON
                    )
            ) {
                val forceResults = g.push()
                    .setRemote("origin")
                    .setRefSpecs(spec)
                    .setForce(true)
                    .apply { if (creds != null) setCredentialsProvider(creds) }
                    .call()
                val forceUpdate = forceResults.firstOrNull()?.remoteUpdates?.firstOrNull()
                val forceStatus = forceUpdate?.status
                return if (forceStatus == RemoteRefUpdate.Status.OK || forceStatus == RemoteRefUpdate.Status.UP_TO_DATE) {
                    GitSyncResult.Success(committed = committed, branch = branch, message = "Force-synced to $branch.")
                } else {
                    GitSyncResult.Error("Force push failed: ${forceStatus?.name ?: "unknown"} ${forceUpdate?.message.orEmpty()}".trim())
                }
            }

            if (pushStatus == RemoteRefUpdate.Status.REJECTED_NONFASTFORWARD) {
                return GitSyncResult.Conflict(
                    "Push rejected (non-fast-forward) on branch '$branch'. Resolve conflicts manually or use Force Sync.",
                )
            }
            return GitSyncResult.Error("Push failed: ${pushStatus.name} ${update.message.orEmpty()}".trim())
        }
    }

    private fun openOrInitRepo(
        repoDir: File,
        repoUrl: String,
        creds: UsernamePasswordCredentialsProvider?,
    ): Git {
        if (File(repoDir, ".git").isDirectory) {
            val git = Git.open(repoDir)
            git.remoteSetUrl()
                .setRemoteName("origin")
                .setRemoteUri(URIish(repoUrl))
                .call()
            return git
        }
        if (repoDir.exists()) repoDir.deleteRecursively()
        repoDir.mkdirs()

        return runCatching {
            Git.cloneRepository()
                .setURI(repoUrl)
                .setDirectory(repoDir)
                .setCloneAllBranches(false)
                .apply { if (creds != null) setCredentialsProvider(creds) }
                .call()
        }.getOrElse { cloneErr ->
            // Fall back to init + add remote only if repo directory stayed empty / unborn.
            if (repoDir.exists()) repoDir.deleteRecursively()
            repoDir.mkdirs()
            val git = Git.init().setDirectory(repoDir).call()
            git.remoteAdd()
                .setName("origin")
                .setUri(URIish(repoUrl))
                .call()
            // Re-verify connectivity via fetch error if auth/URL is actually broken.
            val fetchErr = runCatching {
                git.fetch()
                    .setRemote("origin")
                    .apply { if (creds != null) setCredentialsProvider(creds) }
                    .call()
            }.exceptionOrNull()
            if (fetchErr != null && !fetchErr.message.orEmpty().contains("empty", ignoreCase = true)) {
                git.close()
                throw cloneErr
            }
            git
        }
    }

    private fun detectRemoteBranch(git: Git): String? {
        val sym = git.repository.findRef("refs/remotes/origin/HEAD")
        if (sym != null && sym.isSymbolic) {
            val targetName = sym.target.name
            if (targetName.startsWith("refs/remotes/origin/")) {
                return targetName.removePrefix("refs/remotes/origin/")
            }
        }
        if (git.repository.findRef("refs/remotes/origin/main") != null) return "main"
        if (git.repository.findRef("refs/remotes/origin/master") != null) return "master"
        return git.repository.refDatabase.getRefsByPrefix("refs/remotes/origin/")
            .firstOrNull { !it.name.endsWith("/HEAD") }
            ?.name
            ?.removePrefix("refs/remotes/origin/")
    }

    private fun ensureLocalBranch(git: Git, branch: String, localHeadId: ObjectId?, branchExists: Boolean) {
        if (localHeadId == null) {
            val ref = git.repository.updateRef(Constants.HEAD)
            ref.link("refs/heads/$branch")
            return
        }
        if (git.repository.branch != branch) {
            git.checkout()
                .setName(branch)
                .setCreateBranch(!branchExists)
                .call()
        }
    }

    private fun joinRelPath(dir: String, child: String): String =
        if (dir.isEmpty()) child else "$dir/$child"

    companion object {
        private val systemReaderInstalled = AtomicBoolean(false)

        private fun ensureSystemReader(gitHomeDir: File) {
            if (!systemReaderInstalled.compareAndSet(false, true)) return
            gitHomeDir.mkdirs()
            val delegate = SystemReader.getInstance()
            val userCfgFile = File(gitHomeDir, ".gitconfig")
            val jgitCfgFile = File(gitHomeDir, ".jgitconfig")
            SystemReader.setInstance(object : SystemReader() {
                override fun getHostname(): String = delegate.hostname
                override fun getenv(variable: String): String? = delegate.getenv(variable)
                override fun getProperty(key: String): String? = delegate.getProperty(key)
                override fun openUserConfig(parent: Config?, fs: FS): FileBasedConfig =
                    FileBasedConfig(parent, userCfgFile, fs)
                override fun openSystemConfig(parent: Config?, fs: FS): FileBasedConfig =
                    FileBasedConfig(parent, File(gitHomeDir, ".systemgitconfig"), fs)
                override fun openJGitConfig(parent: Config?, fs: FS): FileBasedConfig =
                    FileBasedConfig(parent, jgitCfgFile, fs)
                override fun getCurrentTime(): Long = delegate.currentTime
                override fun getTimezone(`when`: Long): Int = delegate.getTimezone(`when`)
            })
        }
    }
}
