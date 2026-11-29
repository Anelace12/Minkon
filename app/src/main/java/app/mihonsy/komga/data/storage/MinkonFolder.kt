package app.mihonsy.komga.data.storage

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.DocumentsContract
import com.hippo.unifile.UniFile
import tachiyomi.domain.storage.service.StoragePreferences
import uy.kohesive.injekt.Injekt
import uy.kohesive.injekt.api.get
import java.io.IOException

object MinkonFolder {
    private val preferences get() = Injekt.get<StoragePreferences>()

    private fun tree(context: Context, uri: Uri): UniFile {
        return UniFile.fromUri(context, uri)?.takeIf { it.isDirectory && it.canWrite() && it.canRead() }
            ?: throw IOException(context.getString(eu.kanade.tachiyomi.R.string.minkon_folder_unavailable))
    }

    private fun child(parent: UniFile, name: String): UniFile {
        val dir = parent.findFile(name) ?: parent.createDirectory(name)
        return dir?.takeIf { it.name == name && it.isDirectory && it.canRead() && it.canWrite() }
            ?: throw IOException(name)
    }

    fun select(context: Context, uri: Uri) {
        val flags = Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
        context.contentResolver.takePersistableUriPermission(uri, flags)
        val parent = tree(context, uri)
        for (name in listOf("download", "backup", "local", "pictures")) child(parent, name)
        // Existing downloads retain their original tree URIs and grants after a folder change.
        preferences.minkonRoot.set(uri.toString())
    }

    fun displayPath(uri: String): String = runCatching {
        DocumentsContract.getTreeDocumentId(Uri.parse(uri))
    }.getOrDefault(uri)

    private fun directory(context: Context, name: String): UniFile? {
        val uri = preferences.minkonRoot.get().takeIf { it.isNotBlank() } ?: return null
        return child(tree(context, Uri.parse(uri)), name)
    }

    fun downloadDir(context: Context): UniFile? = directory(context, "download")
    fun backupDir(context: Context): UniFile? = directory(context, "backup")
    fun pictureDir(context: Context): UniFile? = directory(context, "pictures")
}
