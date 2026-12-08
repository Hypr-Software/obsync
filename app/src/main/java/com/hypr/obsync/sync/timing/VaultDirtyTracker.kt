package com.hypr.obsync.sync.timing

import android.os.FileObserver
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.io.File
import java.util.concurrent.atomic.AtomicLong

enum class VaultDirtyState {
    CLEAN,
    DIRTY,
    UNCERTAIN,
}

data class VaultTrackerSnapshot(
    val dirtyState: VaultDirtyState = VaultDirtyState.UNCERTAIN,
    val dirtyFileCount: Int = 0,
    val lastWriteTimestampMs: Long = 0L,
    val writeGeneration: Long = 0L,
    val watcherActive: Boolean = false,
)

/**
 * Tracks whether the local Obsidian vault is CLEAN, DIRTY, or UNCERTAIN using Android 12+
 * [FileObserver] with recursive directory watches.
 *
 * Key guarantees:
 * - Generation-stamped clearing: writes arriving during an in-flight commit/push increment
 *   [writeGeneration], so completing the push never falsely marks concurrent edits as CLEAN.
 * - Silent fallback: if directory watch limits or [FileObserver.OVERFLOW] occur, transitions
 *   quietly to [VaultDirtyState.UNCERTAIN] with no toast, warning banner, or jargon.
 */
class VaultDirtyTracker(
    private val clockMs: () -> Long = { System.currentTimeMillis() },
    private val maxWatchDirs: Int = DEFAULT_MAX_WATCH_DIRS,
) {
    private val lock = Any()
    private val observers = mutableListOf<FileObserver>()
    private val watchedPaths = mutableSetOf<String>()
    private val dirtyPaths = mutableSetOf<String>()
    private val generationCounter = AtomicLong(0L)

    @Volatile
    private var currentRootPath: String = ""

    @Volatile
    private var overflowed = false

    @Volatile
    private var lastWriteMs = 0L

    private val _snapshot = MutableStateFlow(VaultTrackerSnapshot())
    val snapshot: StateFlow<VaultTrackerSnapshot> = _snapshot.asStateFlow()

    fun attachVault(localPath: String) {
        val normalized = localPath.trim()
        synchronized(lock) {
            if (normalized.isEmpty()) {
                stopLocked()
                currentRootPath = ""
                dirtyPaths.clear()
                overflowed = false
                lastWriteMs = 0L
                _snapshot.value = VaultTrackerSnapshot(dirtyState = VaultDirtyState.UNCERTAIN)
                return
            }
            if (normalized == currentRootPath && observers.isNotEmpty()) {
                return
            }
            stopLocked()
            currentRootPath = normalized
            overflowed = false

            val rootDir = File(normalized)
            if (!rootDir.exists() || !rootDir.isDirectory) {
                overflowed = true
                emitSnapshotLocked(dirtyStateOverride = VaultDirtyState.UNCERTAIN, active = false)
                return
            }

            val dirsToWatch = collectWatchableDirs(rootDir, maxWatchDirs)
            if (dirsToWatch == null) {
                // Watch cap exceeded -> silent fallback to single status check on exit.
                overflowed = true
                emitSnapshotLocked(dirtyStateOverride = VaultDirtyState.UNCERTAIN, active = false)
                return
            }

            var allAttached = true
            for (dir in dirsToWatch) {
                if (!registerDirectoryObserverLocked(rootDir, dir)) {
                    allAttached = false
                    break
                }
            }

            if (!allAttached || observers.isEmpty()) {
                stopLocked()
                overflowed = true
                emitSnapshotLocked(dirtyStateOverride = VaultDirtyState.UNCERTAIN, active = false)
            } else {
                val state = if (dirtyPaths.isNotEmpty()) VaultDirtyState.DIRTY else VaultDirtyState.CLEAN
                emitSnapshotLocked(dirtyStateOverride = state, active = true)
            }
        }
    }

    fun detach() {
        synchronized(lock) {
            stopLocked()
            currentRootPath = ""
            dirtyPaths.clear()
            overflowed = false
            lastWriteMs = 0L
            _snapshot.value = VaultTrackerSnapshot(dirtyState = VaultDirtyState.UNCERTAIN)
        }
    }

    fun captureGeneration(): Long = generationCounter.get()

    fun markCleanIfGenerationMatches(capturedGeneration: Long): Boolean {
        synchronized(lock) {
            if (generationCounter.get() != capturedGeneration) {
                return false
            }
            dirtyPaths.clear()
            if (overflowed || observers.isEmpty()) {
                // If watcher hit overflow/cap, keep UNCERTAIN until next successful attach
                // while still clearing stale dirty counter.
                emitSnapshotLocked(
                    dirtyStateOverride = if (observers.isEmpty()) VaultDirtyState.UNCERTAIN else VaultDirtyState.CLEAN,
                    active = observers.isNotEmpty() && !overflowed,
                )
                return true
            }
            emitSnapshotLocked(dirtyStateOverride = VaultDirtyState.CLEAN, active = true)
            return true
        }
    }

    fun markDirtyFromExternalSignal(relativePath: String = "manual") {
        synchronized(lock) {
            dirtyPaths.add(relativePath)
            lastWriteMs = clockMs()
            generationCounter.incrementAndGet()
            emitSnapshotLocked(dirtyStateOverride = VaultDirtyState.DIRTY, active = observers.isNotEmpty() && !overflowed)
        }
    }

    fun syncFromGitStatus(pendingCount: Int, capturedGeneration: Long) {
        synchronized(lock) {
            if (generationCounter.get() != capturedGeneration) return
            if (pendingCount <= 0) {
                dirtyPaths.clear()
                emitSnapshotLocked(
                    dirtyStateOverride = if (observers.isEmpty() || overflowed) VaultDirtyState.CLEAN else VaultDirtyState.CLEAN,
                    active = observers.isNotEmpty() && !overflowed,
                )
            } else {
                // Keep at least pendingCount unique synthetic entries if watcher wasn't tracking them.
                val needed = pendingCount - dirtyPaths.size
                repeat(needed.coerceAtLeast(0)) { idx ->
                    dirtyPaths.add("__status_$idx")
                }
                emitSnapshotLocked(
                    dirtyStateOverride = VaultDirtyState.DIRTY,
                    active = observers.isNotEmpty() && !overflowed,
                )
            }
        }
    }

    /**
     * Pure event handler invoked by [FileObserver] and JVM unit tests.
     */
    internal fun onFileEvent(
        eventMask: Int,
        relativePath: String,
        isNewDirectory: Boolean = false,
        rootDir: File? = null,
        childFile: File? = null,
    ) {
        if ((eventMask and IN_Q_OVERFLOW) != 0) {
            synchronized(lock) {
                overflowed = true
                emitSnapshotLocked(dirtyStateOverride = VaultDirtyState.UNCERTAIN, active = false)
            }
            return
        }
        val masked = eventMask and FileObserver.ALL_EVENTS

        if (shouldIgnoreRelativePath(relativePath)) return

        val isWriteLike = (masked and RELEVANT_WRITE_MASK) != 0
        if (!isWriteLike) return

        synchronized(lock) {
            if (isNewDirectory && rootDir != null && childFile != null && !overflowed) {
                if (watchedPaths.size >= maxWatchDirs) {
                    overflowed = true
                    emitSnapshotLocked(dirtyStateOverride = VaultDirtyState.UNCERTAIN, active = false)
                    return
                }
                registerDirectoryObserverLocked(rootDir, childFile)
            }

            dirtyPaths.add(relativePath.ifBlank { "__root__" })
            lastWriteMs = clockMs()
            generationCounter.incrementAndGet()
            val nextState = if (overflowed) VaultDirtyState.UNCERTAIN else VaultDirtyState.DIRTY
            emitSnapshotLocked(dirtyStateOverride = nextState, active = observers.isNotEmpty() && !overflowed)
        }
    }

    private fun registerDirectoryObserverLocked(rootDir: File, dir: File): Boolean {
        val canonical = runCatching { dir.canonicalPath }.getOrDefault(dir.absolutePath)
        if (canonical in watchedPaths) return true

        val observer = runCatching {
            object : FileObserver(dir, WATCH_MASK) {
                override fun onEvent(event: Int, path: String?) {
                    val child = if (!path.isNullOrBlank()) File(dir, path) else dir
                    val rel = relativePathFrom(rootDir, child)
                    val isNewDir = (event and (CREATE or MOVED_TO)) != 0 && child.isDirectory
                    onFileEvent(
                        eventMask = event,
                        relativePath = rel,
                        isNewDirectory = isNewDir,
                        rootDir = rootDir,
                        childFile = child,
                    )
                }
            }
        }.getOrNull() ?: return false

        val started = runCatching {
            observer.startWatching()
            true
        }.getOrDefault(false)

        return if (started) {
            observers += observer
            watchedPaths += canonical
            true
        } else {
            runCatching { observer.stopWatching() }
            false
        }
    }

    private fun stopLocked() {
        for (obs in observers) {
            runCatching { obs.stopWatching() }
        }
        observers.clear()
        watchedPaths.clear()
    }

    private fun emitSnapshotLocked(dirtyStateOverride: VaultDirtyState, active: Boolean) {
        _snapshot.value = VaultTrackerSnapshot(
            dirtyState = dirtyStateOverride,
            dirtyFileCount = dirtyPaths.size,
            lastWriteTimestampMs = lastWriteMs,
            writeGeneration = generationCounter.get(),
            watcherActive = active,
        )
    }

    companion object {
        const val DEFAULT_MAX_WATCH_DIRS = 512
        const val IN_Q_OVERFLOW = 0x00004000

        const val RELEVANT_WRITE_MASK =
            FileObserver.CLOSE_WRITE or
                FileObserver.CREATE or
                FileObserver.DELETE or
                FileObserver.DELETE_SELF or
                FileObserver.MOVED_FROM or
                FileObserver.MOVED_TO or
                FileObserver.MOVE_SELF

        private const val WATCH_MASK = RELEVANT_WRITE_MASK or IN_Q_OVERFLOW

        fun shouldIgnoreRelativePath(rawRelativePath: String): Boolean {
            val normalized = rawRelativePath.replace('\\', '/').trimStart('/').lowercase()
            if (normalized.isEmpty()) return false
            val segments = normalized.split('/')
            for (seg in segments) {
                if (seg == ".git" || seg == ".trash" || seg == ".ds_store") return true
                if (seg.endsWith(".swp") || seg.endsWith(".tmp") || seg.endsWith(".part")) return true
            }
            if (segments.size >= 2 && segments[0] == ".obsidian") {
                val obsName = segments[1]
                if (obsName.startsWith("workspace") || obsName == "cache" || obsName.endsWith(".lock")) {
                    return true
                }
            }
            return false
        }

        private fun collectWatchableDirs(rootDir: File, maxDirs: Int): List<File>? {
            val result = mutableListOf<File>()
            val queue = ArrayDeque<File>()
            queue.add(rootDir)

            while (queue.isNotEmpty()) {
                val dir = queue.removeFirst()
                val rel = relativePathFrom(rootDir, dir)
                if (rel.isNotEmpty() && shouldIgnoreRelativePath(rel)) continue

                result += dir
                if (result.size > maxDirs) return null

                val children = runCatching { dir.listFiles() }.getOrNull() ?: continue
                for (child in children) {
                    if (child.isDirectory) {
                        val childRel = relativePathFrom(rootDir, child)
                        if (!shouldIgnoreRelativePath(childRel)) {
                            queue.add(child)
                        }
                    }
                }
            }
            return result
        }

        private fun relativePathFrom(rootDir: File, target: File): String {
            val rootPath = rootDir.absolutePath.trimEnd(File.separatorChar)
            val targetPath = target.absolutePath
            return if (targetPath.startsWith(rootPath)) {
                targetPath.removePrefix(rootPath).trimStart(File.separatorChar)
            } else {
                target.name
            }
        }
    }
}
