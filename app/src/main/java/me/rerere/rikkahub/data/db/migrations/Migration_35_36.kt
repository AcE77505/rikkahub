package me.rerere.rikkahub.data.db.migrations

import android.util.Log
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase
import me.rerere.rikkahub.data.db.DatabaseMigrationTracker
import me.rerere.rikkahub.data.model.SshWorkspaceSettings
import me.rerere.rikkahub.utils.JsonInstant
import me.rerere.workspace.ssh.SshAuthType
import java.io.File

private const val TAG = "Migration_35_36"

/**
 * 将旧 SSH 列迁移到 ssh_config；私钥从 app 的 SSH 密钥文件中一并恢复。
 */
class Migration_35_36(private val filesDir: File) : Migration(35, 36) {
    override fun migrate(db: SupportSQLiteDatabase) {
        Log.i(TAG, "migrate: start migrate from 35 to 36 (ssh workspace config)")
        DatabaseMigrationTracker.onMigrationStart(35, 36)
        db.beginTransaction()
        try {
            db.execSQL("ALTER TABLE `workspaces` ADD COLUMN `ssh_config` TEXT")
            val privateKey = File(filesDir, "ssh/id_ed25519").takeIf { it.isFile }?.readText()?.trim()
            db.query(
                "SELECT `id`, `ssh_host`, `ssh_port`, `ssh_username`, `ssh_root` " +
                    "FROM `workspaces` WHERE `type` = 'SSH'"
            ).use { cursor ->
                val idColumn = cursor.getColumnIndexOrThrow("id")
                val hostColumn = cursor.getColumnIndexOrThrow("ssh_host")
                val portColumn = cursor.getColumnIndexOrThrow("ssh_port")
                val usernameColumn = cursor.getColumnIndexOrThrow("ssh_username")
                val rootColumn = cursor.getColumnIndexOrThrow("ssh_root")
                while (cursor.moveToNext()) {
                    val settings = SshWorkspaceSettings(
                        host = cursor.getString(hostColumn).orEmpty(),
                        port = cursor.getInt(portColumn),
                        username = cursor.getString(usernameColumn).orEmpty(),
                        authType = SshAuthType.PRIVATE_KEY,
                        remoteDir = cursor.getString(rootColumn)?.takeIf(String::isNotBlank) ?: "~",
                        // 本 fork 不使用 Keystore，此字段为明文私钥。
                        encryptedPrivateKey = privateKey,
                    )
                    db.execSQL(
                        "UPDATE `workspaces` SET `ssh_config` = ? WHERE `id` = ?",
                        arrayOf(JsonInstant.encodeToString(settings), cursor.getString(idColumn)),
                    )
                }
            }
            db.setTransactionSuccessful()
            Log.i(TAG, "migrate: migrate from 35 to 36 success")
        } finally {
            db.endTransaction()
            DatabaseMigrationTracker.onMigrationEnd()
        }
    }
}
