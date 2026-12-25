package com.revbackup.core.archive

import com.github.luben.zstd.ZstdInputStream
import com.github.luben.zstd.ZstdOutputStream
import com.revbackup.core.crypto.RevVaultCrypto
import com.revbackup.core.security.RevSecurityGuards
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.EOFException
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.FilterOutputStream
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.security.DigestInputStream
import java.security.MessageDigest
import java.util.UUID
import java.util.zip.GZIPInputStream
import java.util.zip.GZIPOutputStream


internal fun RevArchiveEngine.applyStagedDirectoryMetadata(
        stageDir: File,
        target: RevArchiveEngine.RestoreTarget,
        metaByRelPath: Map<String, StagedEntryMeta>
    ) {
        val isDirectMedia = RevPosixFs.isDirectMediaBackingPath(target.targetDir)
        val directMediaGid = if (target.targetGid in setOf(1023, 1078, 1079)) target.targetGid else 1023
        val dirsByDepth = ArrayList<Pair<String, File>>()
        fun collectDirs(dir: File, relBase: String) {
            val children = dir.listFiles() ?: return
            for (child in children) {
                val rel = if (relBase.isEmpty()) child.name else "$relBase/${child.name}"
                val meta = metaByRelPath[rel]
                val isDir = when {
                    meta != null -> meta.kind == RevPosixFs.PosixFileKind.DIRECTORY
                    else -> !RevPosixFs.isSymlink(child) && child.isDirectory
                }
                if (isDir) {
                    collectDirs(child, rel)
                    dirsByDepth.add(rel to child)
                }
            }
        }
        collectDirs(stageDir, "")
        // Post-order traversal naturally places deepest subdirectories before parents so mtimes stay intact.
        for ((rel, dirFile) in dirsByDepth) {
            val meta = metaByRelPath[rel]
            val isCache = rel.startsWith("cache/") || rel == "cache" ||
                rel.startsWith("code_cache/") || rel == "code_cache"
            val uid = meta?.uid?.takeIf { it > 0 } ?: when {
                isDirectMedia -> 1023
                target.targetUid > 0 -> target.targetUid
                else -> -1
            }
            val gid = meta?.gid?.takeIf { it > 0 } ?: when {
                isDirectMedia -> directMediaGid
                target.targetGid <= 0 -> -1
                isCache && target.cacheGid > 0 -> target.cacheGid
                else -> target.targetGid
            }
            val mode = meta?.mode ?: if (isDirectMedia) 0b111_111_101 else 0
            val mtime = meta?.mtimeSec ?: 0L
            RevPosixFs.applyOwnershipAndMode(dirFile, uid, gid, mode, false, mtime, null)
        }
    }

    /**
     * Clean-restore swap after a verified staging extraction:
     * 1. Applies directory ownership/modes/mtimes inside [stageDir] deepest-first (files already had
     *    fchown/fchmod/mtime applied during extraction).
     * 2. Moves existing target children aside into a sibling backup folder on the same filesystem.
     * 3. Moves staged top-level entries directly into [targetDir] in **O(top-level entries)** via atomic
     *    `renameTo` (zero per-file tree walk!), falling back to [mergeStagedTree] only if a rename fails.
     * 4. Deletes the old backup only after commit succeeds; rolls back on error.
     */
internal fun RevArchiveEngine.replaceTargetFromStagedTree(
        stageDir: File,
        targetDir: File,
        target: RevArchiveEngine.RestoreTarget,
        metaByRelPath: Map<String, StagedEntryMeta>,
        ioBuf: ByteArray,
        onWarning: (String) -> Unit
    ) {
        applyStagedDirectoryMetadata(stageDir, target, metaByRelPath)

        // Never delete installd's `/data/user/<uId>/<pkg>/lib` native JNI symlink or our own stageDir!
        val preservedTopLevel = buildSet {
            if (RevPosixFs.isPrivateAppDataRoot(targetDir)) add("lib")
            if (stageDir.parentFile == targetDir) add(stageDir.name)
        }
        val backupParent = targetDir.parentFile?.takeIf { it.exists() && it.canWrite() }
            ?: targetDir.takeIf { it.exists() && it.canWrite() }
            ?: stageDir.parentFile
        val prevBackupDir = backupParent?.let { File(it, ".rev_prev_${UUID.randomUUID().toString().take(8)}") }
        val skipDuringWipe = buildSet {
            addAll(preservedTopLevel)
            if (prevBackupDir != null && prevBackupDir.parentFile == targetDir) add(prevBackupDir.name)
        }
        val movedOldChildren = mutableListOf<Pair<File, File>>()
        if (prevBackupDir != null && prevBackupDir.mkdirs()) {
            targetDir.listFiles()?.forEach { oldChild ->
                if (oldChild.name in skipDuringWipe) return@forEach
                val saved = File(prevBackupDir, oldChild.name)
                if (oldChild.renameTo(saved)) {
                    movedOldChildren.add(saved to oldChild)
                } else {
                    RevPosixFs.deleteRecursivelyNoFollow(oldChild)
                }
            }
        } else {
            RevPosixFs.wipeDirectoryContents(targetDir, preserveTopLevelNames = skipDuringWipe)
        }
        try {
            // Fast O(top-level) atomic rename of entire subtrees from stageDir -> targetDir
            var needsFallbackMerge = false
            val stagedTop = stageDir.listFiles().orEmpty()
            for (child in stagedTop) {
                val dst = File(targetDir, child.name)
                if (child.name in preservedTopLevel || dst.exists() || RevPosixFs.isSymlink(dst)) {
                    needsFallbackMerge = true
                    continue
                }
                if (!child.renameTo(dst)) {
                    needsFallbackMerge = true
                }
            }
            if (needsFallbackMerge) {
                mergeStagedTree(
                    stageDir = stageDir,
                    targetDir = targetDir,
                    target = target,
                    metaByRelPath = metaByRelPath,
                    ioBuf = ioBuf,
                    skipExisting = false,
                    onWarning = onWarning
                )
            }
            prevBackupDir?.let { runCatching { RevPosixFs.deleteRecursivelyNoFollow(it) } }
        } catch (t: Throwable) {
            if (prevBackupDir != null && prevBackupDir.exists()) {
                runCatching {
                    RevPosixFs.wipeDirectoryContents(targetDir, preserveTopLevelNames = skipDuringWipe)
                    for ((saved, orig) in movedOldChildren) {
                        saved.renameTo(orig)
                    }
                    RevPosixFs.deleteRecursivelyNoFollow(prevBackupDir)
                }
            }
            throw t
        }
    }

internal fun RevArchiveEngine.mergeStagedTree(
        stageDir: File,
        targetDir: File,
        target: RevArchiveEngine.RestoreTarget,
        metaByRelPath: Map<String, StagedEntryMeta> = emptyMap(),
        ioBuf: ByteArray,
        skipExisting: Boolean = false,
        onWarning: (String) -> Unit = {}
    ) {
        val isDirectMedia = RevPosixFs.isDirectMediaBackingPath(targetDir)
        val directMediaGid = if (target.targetGid in setOf(1023, 1078, 1079)) target.targetGid else 1023
        val deferredDirs = ArrayList<Triple<File, StagedEntryMeta?, Pair<Int, Int>>>()
        fun copyRecursive(srcDir: File, relBase: String) {
            val children = srcDir.listFiles() ?: return
            for (child in children) {
                val relPath = if (relBase.isEmpty()) child.name else "$relBase/${child.name}"
                val dst = if (relPath == "lib" || relPath.startsWith("lib/")) {
                    RevSecurityGuards.requirePathUnderTarget(targetDir, relPath)
                } else {
                    File(targetDir, relPath)
                }
                val meta = metaByRelPath[relPath]
                val fallbackStat = if (meta == null) RevPosixFs.fastStat(child) else null
                val kind = meta?.kind ?: fallbackStat!!.kind
                val rawMode = meta?.mode?.takeIf { it > 0 } ?: (fallbackStat?.mode ?: 0)
                val effectiveMtime = meta?.mtimeSec?.takeIf { it > 0L } ?: (fallbackStat?.mtimeSec ?: 0L)
                val isCache = relPath.startsWith("cache/") || relPath == "cache" ||
                    relPath.startsWith("code_cache/") || relPath == "code_cache"
                val uid = meta?.uid?.takeIf { it > 0 } ?: when {
                    isDirectMedia -> 1023
                    target.targetUid > 0 -> target.targetUid
                    else -> -1
                }
                val gid = meta?.gid?.takeIf { it > 0 } ?: when {
                    isDirectMedia -> directMediaGid
                    target.targetGid <= 0 -> -1
                    isCache && target.cacheGid > 0 -> target.cacheGid
                    else -> target.targetGid
                }
                when (kind) {
                    RevPosixFs.PosixFileKind.DIRECTORY -> {
                        val dirMode = if (isDirectMedia) {
                            (if (rawMode > 0) rawMode else 0b111_111_101) or 0b111_111_000
                        } else {
                            rawMode
                        }
                        if (RevPosixFs.isSymlink(dst) || (dst.exists() && !dst.isDirectory)) {
                            if (skipExisting) continue
                            RevPosixFs.deleteRecursivelyNoFollow(dst)
                        }
                        if (!dst.exists()) {
                            dst.mkdirs()
                        }
                        copyRecursive(child, relPath)
                        deferredDirs.add(
                            Triple(
                                dst,
                                StagedEntryMeta(RevPosixFs.PosixFileKind.DIRECTORY, dirMode, effectiveMtime),
                                uid to gid
                            )
                        )
                    }
                    RevPosixFs.PosixFileKind.SYMLINK -> {
                        if (skipExisting && RevPosixFs.isReadableLinkOrFile(dst)) continue
                        val linkTarget = meta?.symlinkTarget ?: RevPosixFs.stat(child).symlinkTarget.orEmpty()
                        if (!RevSecurityGuards.isSafeSymlinkTarget(targetDir, dst, linkTarget)) {
                            onWarning("Skipped unsafe symlink during merge '$relPath' -> '$linkTarget'")
                            continue
                        }
                        RevPosixFs.deleteRecursivelyNoFollow(dst)
                        val renamed = child.renameTo(dst)
                        if (!renamed) {
                            RevPosixFs.createSymlink(linkTarget, dst)
                        }
                        if (!renamed || meta?.metadataApplied != true) {
                            RevPosixFs.applyOwnershipAndMode(dst, uid, gid, rawMode, true, effectiveMtime, null)
                        }
                    }
                    RevPosixFs.PosixFileKind.REGULAR -> {
                        val fileMode = if (isDirectMedia) {
                            (if (rawMode > 0) rawMode else 0b110_110_100) or 0b110_110_000
                        } else {
                            rawMode
                        }
                        if (skipExisting && RevPosixFs.isReadableLinkOrFile(dst)) continue
                        if (dst.parentFile?.exists() != true) dst.parentFile?.mkdirs()
                        if (RevPosixFs.isSymlink(dst) || dst.isDirectory) {
                            RevPosixFs.deleteRecursivelyNoFollow(dst)
                        }
                        val renamed = child.renameTo(dst)
                        if (!renamed) {
                            RevPosixFs.atomicReplaceFile(child, dst, fsyncFile = false)
                        }
                        // If atomic rename succeeded and fchown/fchmod/mtime were already applied during extraction, skip redundant syscalls!
                        if (!renamed || meta?.metadataApplied != true) {
                            RevPosixFs.applyOwnershipAndMode(dst, uid, gid, fileMode, false, effectiveMtime, null)
                        }
                    }
                    else -> Unit
                }
            }
        }
        copyRecursive(stageDir, "")
        for ((dirFile, dirMeta, ownerPair) in deferredDirs) {
            val mode = dirMeta?.mode ?: 0
            val mtime = dirMeta?.mtimeSec ?: 0L
            RevPosixFs.applyOwnershipAndMode(dirFile, ownerPair.first, ownerPair.second, mode, false, mtime, null)
        }
    }

internal fun RevArchiveEngine.matchTarget(
        safeFull: String,
        targetMap: Map<String, RevArchiveEngine.RestoreTarget>
    ): Pair<RevArchiveEngine.RestoreTarget, String>? {
        val exact = targetMap[""]
        if (exact != null && targetMap.size == 1) {
            return exact to safeFull
        }
        for ((prefix, target) in targetMap) {
            if (prefix.isEmpty()) continue
            if (safeFull == prefix) return null
            if (safeFull.startsWith("$prefix/")) {
                val rel = safeFull.removePrefix("$prefix/")
                if (rel.isNotEmpty()) return target to rel
            }
        }
        return exact?.let { it to safeFull }
    }
