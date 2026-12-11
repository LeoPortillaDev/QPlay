package com.qplay.launcher

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.net.Uri

/**
 * Contrato de frontend do Peanuts/Banana Native para .nsp/.xci (FRONTENDS.md): alias "<pacote>.Launch",
 * ACTION_VIEW, extra "game" (caminho do arquivo) e "title_id". Usado pelo widget de atalho.
 */
object PeanutsLaunch {
    private val packages = setOf("dev.nxnative.android", "dev.bananative.android", "dev.nxnative.android.play")

    fun isPeanuts(context: Context, pkg: String): Boolean {
        if (pkg in packages || pkg.contains("peanuts", true) || pkg.contains("bananative", true)) return true
        val label = runCatching {
            val info = context.packageManager.getApplicationInfo(pkg, 0)
            context.packageManager.getApplicationLabel(info).toString()
        }.getOrDefault("")
        return label.contains("Peanuts", true) || label.contains("Banana", true) || label.contains("Cherry Native", true) ||
            pkg.contains("cherry", true)
    }

    /** Cherry Native: mesmo contrato de frontend, mas o alias abre numa tarefa própria (exige NEW_TASK, como na biblioteca). */
    fun isCherry(context: Context, pkg: String): Boolean {
        if (pkg.contains("cherry", true)) return true
        val label = runCatching {
            context.packageManager.getApplicationLabel(context.packageManager.getApplicationInfo(pkg, 0)).toString()
        }.getOrDefault("")
        return label.contains("Cherry Native", true)
    }

    private fun documentToFilePath(uri: Uri): String? = runCatching {
        if (uri.authority != "com.android.externalstorage.documents") return null
        val id = android.provider.DocumentsContract.getDocumentId(uri)
        val volume = id.substringBefore(':')
        val rest = id.substringAfter(':', "")
        if (rest.isBlank()) null
        else if (volume.equals("primary", true)) "/storage/emulated/0/$rest"
        else "/storage/$volume/$rest"
    }.getOrNull()

    /** Lê só os nomes do cabeçalho PFS0 do NSP: "<RightsID>.tik" traz o Title ID nos 16 primeiros dígitos. */
    private fun nspTitleId(context: Context, uri: Uri): String? = runCatching {
        context.contentResolver.openInputStream(uri)?.use { raw ->
            val input = java.io.DataInputStream(java.io.BufferedInputStream(raw, 65536))
            val head = ByteArray(16)
            input.readFully(head)
            if (String(head, 0, 4, Charsets.US_ASCII) != "PFS0") return@use null
            val bb = java.nio.ByteBuffer.wrap(head).order(java.nio.ByteOrder.LITTLE_ENDIAN)
            val count = bb.getInt(4)
            val strSize = bb.getInt(8)
            if (count !in 1..4096 || strSize !in 1..(1 shl 20)) return@use null
            input.readFully(ByteArray(count * 24))
            val strings = ByteArray(strSize)
            input.readFully(strings)
            String(strings, Charsets.ISO_8859_1).split('\u0000').firstNotNullOfOrNull { n ->
                Regex("^([0-9a-fA-F]{16})[0-9a-fA-F]{16}\\.tik$").find(n)?.groupValues?.getOrNull(1)?.uppercase()
            }
        }
    }.getOrNull()

    fun frontendIntent(context: Context, pkg: String, uri: Uri, fileName: String, withTitleId: Boolean = true, titleIdOverride: String? = null): Intent {
        val pm = context.packageManager
        val alias = ComponentName(pkg, "$pkg.Launch")
        val legacy = ComponentName(pkg, "dev.peanuts.launch.LaunchActivity")
        val target = if (runCatching { pm.getActivityInfo(alias, 0) }.isSuccess) alias else legacy
        val titleId = if (!withTitleId) null else titleIdOverride ?: Regex("\\[([0-9a-fA-F]{16})\\]").find(fileName)?.groupValues?.getOrNull(1)
            ?: if (fileName.endsWith(".nsp", true)) nspTitleId(context, uri) else null
        return Intent(Intent.ACTION_VIEW).apply {
            component = target
            data = uri
            documentToFilePath(uri)?.let { putExtra("game", it) }
            if (titleId != null) putExtra("title_id", titleId.uppercase())
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
        }
    }
}
