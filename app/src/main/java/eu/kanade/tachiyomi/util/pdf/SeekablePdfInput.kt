package eu.kanade.tachiyomi.util.pdf

import android.content.Context
import android.os.Handler
import android.os.HandlerThread
import android.os.ParcelFileDescriptor
import android.os.ProxyFileDescriptorCallback
import android.os.storage.StorageManager
import android.system.ErrnoException
import android.system.OsConstants
import mihon.core.common.archive.RandomAccessSource
import java.io.IOException

/** Expose SMB range reads to PDFium without copying a whole book to flash. */
internal fun openPdfProxy(context: Context, source: RandomAccessSource): ParcelFileDescriptor {
    val fileSize = source.size
    val thread = HandlerThread("PDF range reads").apply { start() }
    val callback = object : ProxyFileDescriptorCallback() {
        override fun onGetSize() = fileSize

        override fun onRead(offset: Long, size: Int, data: ByteArray): Int {
            var copied = 0
            try {
                while (copied < size && offset + copied < fileSize) {
                    val bytes = source.read(offset + copied, size - copied)
                    if (bytes.isEmpty()) throw IOException("Unexpected end of PDF")
                    bytes.copyInto(data, copied)
                    copied += bytes.size
                }
            } catch (e: Exception) {
                throw ErrnoException("read", OsConstants.EIO, e)
            }
            return copied
        }

        override fun onRelease() {
            try {
                source.close()
            } finally {
                thread.quitSafely()
            }
        }
    }
    return try {
        context.getSystemService(StorageManager::class.java).openProxyFileDescriptor(
            ParcelFileDescriptor.MODE_READ_ONLY, callback, Handler(thread.looper),
        )
    } catch (e: Exception) {
        thread.quitSafely()
        throw e
    }
}
