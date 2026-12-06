package com.tiegongji.data.io

import android.content.Context
import android.net.Uri
import java.io.FileNotFoundException

/** SAF 读写：不需要任何存储权限 */
object SafFile {

    fun readBytes(context: Context, uri: Uri): ByteArray? {
        return try {
            context.contentResolver.openInputStream(uri)?.use { it.readBytes() }
        } catch (_: FileNotFoundException) {
            null
        } catch (_: SecurityException) {
            null
        }
    }

    fun writeBytes(context: Context, uri: Uri, bytes: ByteArray): Boolean = try {
        context.contentResolver.openOutputStream(uri)?.use { it.write(bytes) } != null
    } catch (_: Exception) {
        false
    }

    fun writeText(context: Context, uri: Uri, text: String): Boolean =
        writeBytes(context, uri, text.toByteArray(Charsets.UTF_8))
}
