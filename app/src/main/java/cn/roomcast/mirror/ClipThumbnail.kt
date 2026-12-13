package cn.roomcast.mirror

import android.graphics.Bitmap
import android.media.MediaDataSource
import android.media.MediaMetadataRetriever

fun clipThumbnail(bytes: ByteArray): Bitmap? {
    val source = object : MediaDataSource() {
        override fun getSize() = bytes.size.toLong()
        override fun close() {}
        override fun readAt(position: Long, buffer: ByteArray, offset: Int, size: Int): Int {
            if (size == 0) return 0
            if (position < 0 || position >= bytes.size) return -1
            val n = minOf(size, bytes.size - position.toInt())
            bytes.copyInto(buffer, offset, position.toInt(), position.toInt() + n)
            return n
        }
    }
    return MediaMetadataRetriever().use {
        it.setDataSource(source)
        it.getScaledFrameAtTime(500000, MediaMetadataRetriever.OPTION_CLOSEST, 640, 360)
    }
}
