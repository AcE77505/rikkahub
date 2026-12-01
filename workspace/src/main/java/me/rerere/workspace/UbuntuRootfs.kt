package me.rerere.workspace

object UbuntuRootfs {
    private const val RELEASE = "24.04"
    private const val BASE_IMAGE = "24.04.3"
    private const val RELEASE_URL = "https://cdimage.ubuntu.com/ubuntu-base/releases/$RELEASE/release"

    fun defaultUrl(abi: String): String {
        val architecture = when (abi) {
            "arm64-v8a" -> "arm64"
            "x86_64" -> "amd64"
            else -> error("Ubuntu rootfs is not available for ABI: $abi")
        }
        return "$RELEASE_URL/ubuntu-base-$BASE_IMAGE-base-$architecture.tar.gz"
    }

    fun defaultUrl(supportedAbis: Array<String>): String =
        supportedAbis.firstNotNullOfOrNull { abi ->
            runCatching { defaultUrl(abi) }.getOrNull()
        } ?: error("No supported ABI for Ubuntu rootfs")
}
