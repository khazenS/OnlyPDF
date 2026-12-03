package io.github.khazens.onlypdf.core.pdf

import com.artifex.mupdf.fitz.SeekableInputStream
import com.artifex.mupdf.fitz.SeekableStream
import java.io.IOException
import java.nio.ByteBuffer
import java.nio.channels.FileChannel

/**
 * Lets MuPDF read a document through a [FileChannel], so files opened from
 * `content://` URIs can be read with random access without copying them.
 */
internal class ChannelInputStream(private val channel: FileChannel) : SeekableInputStream {

    override fun read(buffer: ByteArray): Int {
        val read = channel.read(ByteBuffer.wrap(buffer))
        // MuPDF expects -1 at end of file, FileChannel already returns that.
        return read
    }

    override fun seek(offset: Long, whence: Int): Long {
        val target = when (whence) {
            SeekableStream.SEEK_SET -> offset
            SeekableStream.SEEK_CUR -> channel.position() + offset
            SeekableStream.SEEK_END -> channel.size() + offset
            else -> throw IOException("Invalid whence: $whence")
        }
        if (target < 0) throw IOException("Seek before start of file: $target")
        channel.position(target)
        return target
    }

    override fun position(): Long = channel.position()
}
