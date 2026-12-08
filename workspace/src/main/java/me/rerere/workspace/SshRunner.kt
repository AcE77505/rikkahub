package me.rerere.workspace

import android.content.res.AssetManager
import java.io.File
import java.util.concurrent.TimeUnit

/**
 * 一个 SSH 工作区的连接目标。
 *
 * [remoteRoot] 是远程侧的工作目录（`~` 表示登录用户的 home），相对路径都相对它解析。
 */
data class SshTarget(
    val host: String,
    val port: Int = DEFAULT_PORT,
    val username: String,
    val remoteRoot: String = DEFAULT_REMOTE_ROOT,
) {
    /** 展示用地址；默认端口时省略端口号 */
    val endpoint: String
        get() = if (port == DEFAULT_PORT) "$username@$host" else "$username@$host:$port"

    val isConfigured: Boolean
        get() = host.isNotBlank() && username.isNotBlank()

    companion object {
        /** Termux 的 sshd 默认监听 8022 */
        const val DEFAULT_PORT = 8022
        const val DEFAULT_REMOTE_ROOT = "~"
    }
}

/** app 自己生成并持有的一对密钥，所有 SSH 工作区共用 */
data class SshKeyPair(
    val privateKey: File,
    val publicKey: String,
)

/** 导出备份用的密钥文本；[privateKey] 是敏感信息，调用方负责提示用户 */
data class SshKeyBackup(
    val privateKey: String,
    val publicKey: String,
)

/** SSH 目标环境：决定复制哪一套配置/启动命令 */
enum class SshEnvironment {
    TERMUX,
    LINUX,
}

/**
 * 管理工作区共用的 SSH 密钥，并渲染供用户在目标机执行的初始化命令。
 */
class SshRunner(
    private val toolchainManager: ToolchainManager,
    private val sshDir: File,
    /** SSH 命令模板从 assets/ssh/ 读取，改命令不用重编译 Kotlin */
    private val assets: AssetManager? = null,
) {
    private val privateKeyFile: File
        get() = File(sshDir, PRIVATE_KEY_NAME)

    private val publicKeyFile: File
        get() = File(sshDir, "$PRIVATE_KEY_NAME.pub")

    /** 取本地密钥管理工具所需的工具链环境 */
    fun environment(): ToolchainEnvironment =
        toolchainManager.resolve() ?: error(TERMEX_REQUIRED_MESSAGE)

    /** SSH 连接由应用内的 JSch 提供, 不依赖本机 SSH 可执行文件 */
    fun isAvailable(): Boolean = true

    // ---- 密钥 ----

    /** 生成或复用 app 的 ed25519 密钥对（无口令） */
    fun ensureKeyPair(): SshKeyPair {
        sshDir.mkdirs()
        if (!privateKeyFile.isFile || !publicKeyFile.isFile) {
            val env = environment()
            val keygen = File(env.binDir, "ssh-keygen")
            require(keygen.isFile) { "ssh-keygen 不可用，请更新 MT 终端扩展包" }
            // 已存在半套文件时先清掉，避免 ssh-keygen 因文件存在而拒绝生成
            privateKeyFile.delete()
            publicKeyFile.delete()
            val result = execKeyManagement(
                listOf(
                    keygen.absolutePath,
                    "-t", "ed25519",
                    "-N", "",
                    "-C", KEY_COMMENT,
                    "-f", privateKeyFile.absolutePath,
                ),
            )
            require(result.exitCode == 0 && privateKeyFile.isFile) {
                "生成 SSH 密钥失败：${result.stderr.ifBlank { result.stdout }}"
            }
            // ssh 对私钥权限的要求很严格，过宽会直接拒绝使用
            privateKeyFile.setReadable(false, false)
            privateKeyFile.setReadable(true, true)
            privateKeyFile.setWritable(false, false)
            privateKeyFile.setWritable(true, true)
        }
        return SshKeyPair(
            privateKey = privateKeyFile,
            publicKey = publicKeyFile.readText().trim(),
        )
    }

    /** 导出当前密钥对（会确保密钥存在）；包含私钥，调用方负责提醒用户妥善保管 */
    fun exportKeyPair(): SshKeyBackup {
        environment()
        ensureKeyPair()
        return SshKeyBackup(
            privateKey = privateKeyFile.readText().trim(),
            publicKey = publicKeyFile.readText().trim(),
        )
    }

    /**
     * 从 OpenSSH 私钥文本恢复密钥对，返回推导出的公钥。
     *
     * 只接受免密私钥：`ssh-keygen -y -P ""` 对带口令私钥会失败，避免连接时卡在口令输入。
     */
    fun importKeyPair(privateKeyText: String): String {
        val env = environment()
        val keygen = File(env.binDir, "ssh-keygen")
        require(keygen.isFile) { "ssh-keygen 不可用，请更新 MT 终端扩展包" }
        val pem = Regex(
            "-----BEGIN OPENSSH PRIVATE KEY-----[\\s\\S]*?-----END OPENSSH PRIVATE KEY-----"
        ).find(privateKeyText)?.value ?: error("备份里没有找到 OpenSSH 私钥")
        sshDir.mkdirs()
        val temp = File(sshDir, "import_id_ed25519.tmp")
        val oldPrivate = privateKeyFile.takeIf { it.isFile }?.readBytes()
        val oldPublic = publicKeyFile.takeIf { it.isFile }?.readBytes()
        try {
            temp.writeText(pem + "\n")
            temp.setReadable(false, false)
            temp.setReadable(true, true)
            temp.setWritable(false, false)
            temp.setWritable(true, true)
            val result = execKeyManagement(
                listOf(keygen.absolutePath, "-y", "-P", "", "-f", temp.absolutePath)
            )
            require(result.exitCode == 0) {
                "私钥无效或带口令（当前只支持免密私钥）：${result.stderr.ifBlank { result.stdout }}"
            }
            val publicKey = result.stdout.trim()
            require(publicKey.isNotBlank()) { "无法从私钥推导公钥" }
            temp.copyTo(privateKeyFile, overwrite = true)
            privateKeyFile.setReadable(false, false)
            privateKeyFile.setReadable(true, true)
            privateKeyFile.setWritable(false, false)
            privateKeyFile.setWritable(true, true)
            publicKeyFile.writeText(publicKey + "\n")
            return publicKey
        } catch (e: Throwable) {
            // 导入失败时恢复旧密钥，避免把用户现有的可用密钥写坏
            if (oldPrivate != null) privateKeyFile.writeBytes(oldPrivate) else privateKeyFile.delete()
            if (oldPublic != null) publicKeyFile.writeBytes(oldPublic) else publicKeyFile.delete()
            throw e
        } finally {
            temp.delete()
        }
    }

    /**
     * 首次配置命令：在目标终端里粘一次，完成「装 openssh + 授信 + 启动 sshd」。
     *
     * Termux 与普通 Linux 的装包方式和 sshd 启动方式完全不同，由 [environment] 决定。
     * 末尾回显 `whoami`，用户把用户名填回 app（Termux 的用户名是 `u0_a169` 这类，无法预知）。
     */
    fun setupCommand(
        target: SshTarget,
        keyPair: SshKeyPair,
        environment: SshEnvironment,
    ): String {
        val publicKey = keyPair.publicKey.shellQuote()
        return when (environment) {
            SshEnvironment.TERMUX -> termuxSetupCommand(target.port, publicKey)
            SshEnvironment.LINUX -> linuxSetupCommand(target.port, publicKey)
        }
    }

    /** 通道断开后重开的命令；两种系统启动 sshd 的方式不同 */
    fun reconnectCommand(target: SshTarget, environment: SshEnvironment): String =
        when (environment) {
            SshEnvironment.TERMUX -> termuxReconnectCommand(target.port)
            SshEnvironment.LINUX -> linuxReconnectCommand(target.port)
        }

    /**
     * 只把 app 的公钥写进远端 `~/.ssh/authorized_keys` 的单行命令（模板在 assets/ssh/public_key_import.sh）。
     *
     * 用于 sshd 已经跑起来、只差授权的情况：不装包、不重启服务，也不依赖远端有 python/pip。
     * 命令幂等：公钥已在文件里时不会重复追加。
     */
    fun importKeyCommand(keyPair: SshKeyPair): String =
        asset("public_key_import.sh").replace("{{public_key}}", keyPair.publicKey.shellQuote())

    /**
     * Termux 初始化命令（模板在 assets/ssh/termux_setup.sh）。
     *
     * 命令保持单行：Termux 终端粘贴多行脚本时，`2>/dev/null` 里的 `>` 很容易被当成续行。
     */
    private fun termuxSetupCommand(port: Int, publicKey: String): String =
        asset("termux_setup.sh")
            .replace("{{start_script}}", termuxStartScript(port))
            .replace("{{public_key}}", publicKey)
            .replace("{{port}}", port.toString())

    /** Termux 启动片段（assets/ssh/termux_start.sh）：优先 runit，失败后退回裸 sshd */
    private fun termuxStartScript(port: Int): String =
        asset("termux_start.sh").replace("{{port}}", port.toString())

    private fun termuxReconnectCommand(port: Int): String =
        asset("termux_reconnect.sh")
            .replace("{{start_script}}", termuxStartScript(port))
            .replace("{{port}}", port.toString())

    /** Linux 初始化命令（assets/ssh/linux_setup.sh） */
    private fun linuxSetupCommand(port: Int, publicKey: String): String =
        asset("linux_setup.sh")
            .replace("{{start_script}}", linuxStartScript(port))
            .replace("{{public_key}}", publicKey)
            .replace("{{port}}", port.toString())

    private fun linuxReconnectCommand(port: Int): String =
        asset("linux_reconnect.sh")
            .replace("{{start_script}}", linuxStartScript(port))
            .replace("{{port}}", port.toString())

    /** Linux 启动片段（assets/ssh/linux_start.sh） */
    private fun linuxStartScript(port: Int): String =
        asset("linux_start.sh").replace("{{port}}", port.toString())

    /** 从 assets/ssh/ 读取命令模板；改命令只需要改 assets，不触发 Kotlin 重编译 */
    private fun asset(name: String): String = runCatching {
        val manager = requireNotNull(assets) { "AssetManager 未初始化" }
        manager.open("ssh/$name").bufferedReader().use { it.readText() }.trim()
    }.getOrElse { error("缺少 SSH 命令模板 assets/ssh/$name：${it.message}") }

    private fun execKeyManagement(command: List<String>): KeygenResult {
        sshDir.mkdirs()
        val toolchain = environment()
        val builder = ProcessBuilder(command)
            .directory(sshDir)
            .redirectErrorStream(false)
        val processEnvironment = builder.environment()
        processEnvironment.putAll(toolchain.extraEnv)
        processEnvironment["PATH"] =
            (toolchain.pathPrepend + processEnvironment.getValue("PATH")).joinToString(":")
        val process = builder.start()
        val finished = process.waitFor(10, TimeUnit.SECONDS)
        if (!finished) {
            process.destroyForcibly()
            return KeygenResult(-1, "", "ssh-keygen timed out")
        }
        return KeygenResult(
            exitCode = process.exitValue(),
            stdout = process.inputStream.bufferedReader().use { it.readText() },
            stderr = process.errorStream.bufferedReader().use { it.readText() },
        )
    }

    private data class KeygenResult(val exitCode: Int, val stdout: String, val stderr: String)

    companion object {
        private const val PRIVATE_KEY_NAME = "id_ed25519"
        private const val KEY_COMMENT = "rikkahub"
        private const val TERMEX_REQUIRED_MESSAGE =
            "需要先安装 MT 终端扩展包（bin.mt.termex）才能使用 SSH 工作区"
    }
}
