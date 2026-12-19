package com.randomperks.state

import com.randomperks.RandomPerksMod
import net.minecraft.nbt.CompoundTag
import net.minecraft.nbt.NbtIo
import java.nio.file.AtomicMoveNotSupportedException
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardCopyOption.*
import java.util.UUID

/** 一局一个写入会话。主文件读取失败时不将坏数据轮换进备份。 */
internal class PerkSaveFile(private val path: Path, val gameId: UUID) {
    private val backup = path.resolveSibling("${path.fileName}.bak")
    private var writable = false
    private var validPrimary = false
    private var migrated: CompoundTag? = null

    fun load(tick: Int): PerkStatePersistence.Snapshot? {
        writable = false
        validPrimary = false
        migrated = null
        if (Files.notExists(path) && Files.notExists(backup)) {
            writable = true
            return null
        }
        val primary = runCatching {
            val root = requireNotNull(NbtIo.read(path))
            val snapshot = PerkStatePersistence.decode(root, gameId, tick)
            if (!root.contains("game_id")) {
                // 首次迁移的备份也要有局号，防止跨局误用旧档。
                root.putString("game_id", gameId.toString())
                migrated = root
            }
            snapshot
        }
        if (primary.isSuccess) {
            writable = true
            validPrimary = true
            return primary.getOrThrow()
        }
        val failure = primary.exceptionOrNull()!!
        // 新版本或其它对局的主文件不能被本局备份覆盖。
        if (failure is IncompatibleSave) throw failure
        val recovered = try {
            val root = requireNotNull(NbtIo.read(backup))
            // 旧格式无局号，只能从主文件迁移。
            require(root.contains("game_id"))
            PerkStatePersistence.decode(root, gameId, tick)
        } catch (error: Exception) {
            error.addSuppressed(failure)
            throw error
        }
        archivePrimary()
        RandomPerksMod.logger.warn("[RandomPerks] recovered perk state from {}", backup, failure)
        writable = true
        return recovered
    }

    private fun archivePrimary() {
        if (Files.exists(path)) Files.move(path, path.resolveSibling("${path.fileName}.rejected-${UUID.randomUUID()}"))
    }

    /** 仅在确认开始另一局后调用。保留上次无法读取的原件。 */
    fun startNew() {
        archivePrimary()
        writable = true
        validPrimary = false
    }

    fun save(root: CompoundTag) {
        check(writable) { "Perk save has not been successfully loaded" }
        require(root.getStringOr("game_id", "") == gameId.toString())
        val tmp = path.resolveSibling("${path.fileName}.tmp")
        NbtIo.write(root, tmp)
        if (validPrimary) {
            val copy = backup.resolveSibling("${backup.fileName}.tmp")
            migrated?.let { NbtIo.write(it, copy) } ?: Files.copy(path, copy, REPLACE_EXISTING)
            replace(copy, backup)
        }
        replace(tmp, path)
        migrated = null
        validPrimary = true
    }

    fun finish() {
        if (!writable) return
        if (validPrimary) Files.deleteIfExists(path)
        Files.deleteIfExists(backup)
        writable = false
    }

    private fun replace(source: Path, target: Path) {
        try {
            Files.move(source, target, ATOMIC_MOVE, REPLACE_EXISTING)
        } catch (_: AtomicMoveNotSupportedException) {
            Files.move(source, target, REPLACE_EXISTING)
        }
    }
}

internal class IncompatibleSave(message: String) : IllegalArgumentException(message)
