package app.mihonsy.komga.data.smb

import com.hierynomus.smbj.share.File
import java.io.EOFException
import java.io.InputStream

/** Read only the advertised bytes. SMBJ's streaming read-ahead may request a block past EOF. */
internal fun File.boundedStream(length: Long = getFileInformation().standardInformation.endOfFile): InputStream {
    require(length >= 0) { "Missing SMB file length" }
    return object : InputStream() {
        private var position = 0L
        private val single = ByteArray(1)

        override fun read(): Int =
            if (read(single, 0, 1) == -1) -1 else single[0].toInt() and 0xff

        override fun read(bytes: ByteArray, offset: Int, count: Int): Int {
            if (offset < 0 || count < 0 || offset > bytes.size - count) throw IndexOutOfBoundsException()
            if (count == 0) return 0
            if (position >= length) return -1
            val wanted = minOf(count.toLong(), length - position, 64L * 1024).toInt()
            val received = this@boundedStream.read(bytes, position, offset, wanted)
            if (received <= 0) throw EOFException("SMB file ended at $position of $length bytes")
            position += received
            return received
        }
    }
}
