package com.yourapp.gifmaker.engine.pipeline

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import java.io.Closeable
import java.io.File
import java.io.FileOutputStream
import java.util.LinkedHashMap

/**
 * Disk-backed immutable source frames. Only a small access-ordered Bitmap cache
 * remains resident; callers using withFrame borrow a bitmap only for the
 * duration of the callback, preventing eviction/recycle races during drawing.
 */
class FileBackedVideoFrameSource private constructor(
    private val directory: File,
    private val files: Array<File?>,
    private val cacheLimit: Int
) : Closeable {
    private val cache = LinkedHashMap<Int, Bitmap>(cacheLimit + 1, 0.75f, true)
    private var sealed = false
    private var closed = false

    val frameCount: Int get() = files.size

    @Synchronized
    fun writeFrame(index: Int, bitmap: Bitmap) {
        check(!closed && !sealed) { "Frame source is not writable." }
        require(index in files.indices)
        require(!bitmap.isRecycled && bitmap.width > 0 && bitmap.height > 0)
        val target = File(directory, "frame-%03d.png".format(index))
        val staging = File(directory, "frame-%03d.part".format(index))
        FileOutputStream(staging).use { output ->
            check(bitmap.compress(Bitmap.CompressFormat.PNG, 100, output)) {
                "Unable to encode source frame $index."
            }
            output.flush()
        }
        check(staging.renameTo(target)) { "Unable to finalize source frame $index." }
        files[index] = target
        val uniqueBytes = files.filterNotNull().distinct().sumOf { it.length() }
        check(uniqueBytes <= MAX_TOTAL_SOURCE_BYTES) {
            "The cached source sequence exceeds the 96 MiB safety limit."
        }
    }

    @Synchronized
    fun reuseFrame(index: Int, existingIndex: Int) {
        check(!closed && !sealed) { "Frame source is not writable." }
        require(index in files.indices && existingIndex in files.indices)
        files[index] = files[existingIndex]
            ?: throw IllegalStateException("Source frame $existingIndex is not available.")
    }

    @Synchronized
    fun seal() {
        check(!closed)
        check(files.all { it != null && it.isFile && it.length() > 0L }) {
            "The source frame sequence is incomplete."
        }
        sealed = true
    }

    @Synchronized
    fun decodeFrame(index: Int): Bitmap {
        check(sealed && !closed) { "Frame source is not ready." }
        val file = files[index.coerceIn(0, files.lastIndex)]
            ?: throw IllegalStateException("Source frame is missing.")
        return BitmapFactory.decodeFile(file.absolutePath, BitmapFactory.Options().apply {
            inPreferredConfig = Bitmap.Config.ARGB_8888
            inMutable = false
        }) ?: throw IllegalStateException("Unable to decode source frame.")
    }

    @Synchronized
    fun <T> withFrame(index: Int, block: (Bitmap) -> T): T {
        check(sealed && !closed) { "Frame source is not ready." }
        val safeIndex = index.coerceIn(0, files.lastIndex)
        var bitmap = cache[safeIndex]
        if (bitmap == null || bitmap.isRecycled) {
            val file = files[safeIndex] ?: throw IllegalStateException("Source frame is missing.")
            bitmap = BitmapFactory.decodeFile(file.absolutePath, BitmapFactory.Options().apply {
                inPreferredConfig = Bitmap.Config.ARGB_8888
                inMutable = false
            }) ?: throw IllegalStateException("Unable to decode source frame $safeIndex.")
            cache[safeIndex] = bitmap
            while (cache.size > cacheLimit) {
                val iterator = cache.entries.iterator()
                if (!iterator.hasNext()) break
                val evicted = iterator.next().value
                iterator.remove()
                if (!evicted.isRecycled) evicted.recycle()
            }
        }
        // Keep the monitor while the consumer reads the bitmap. Another preview
        // cannot evict/recycle it until Canvas composition has returned.
        return block(bitmap)
    }

    @Synchronized
    fun clearDecodedCache() {
        cache.values.forEach { if (!it.isRecycled) it.recycle() }
        cache.clear()
    }

    @Synchronized
    override fun close() {
        if (closed) return
        closed = true
        clearDecodedCache()
        directory.deleteRecursively()
    }

    companion object {
        private const val MAX_TOTAL_SOURCE_BYTES = 96L * 1024L * 1024L
        private const val MIN_FREE_CACHE_BYTES = 28L * 1024L * 1024L

        fun create(cacheDirectory: File, frameCount: Int, cacheLimit: Int = 3): FileBackedVideoFrameSource {
            require(frameCount in 1..60) { "Frame count must be between 1 and 60." }
            check(cacheDirectory.exists() || cacheDirectory.mkdirs()) {
                "Unable to create the source cache directory."
            }
            val staleBefore = System.currentTimeMillis() - 24L * 60L * 60L * 1000L
            cacheDirectory.listFiles()?.filter { file ->
                file.lastModified() < staleBefore && (
                    (file.isDirectory && file.name.startsWith("adko-source-")) ||
                    (file.isFile && file.name.startsWith("adko-qif-frames-") && file.name.endsWith(".rgba"))
                )
            }?.forEach { file ->
                if (file.isDirectory) file.deleteRecursively() else file.delete()
            }
            check(cacheDirectory.usableSpace >= MIN_FREE_CACHE_BYTES) {
                "Not enough free cache space to safely extract the video frames."
            }
            val directory = File.createTempFile("adko-source-", "", cacheDirectory)
            check(directory.delete() && directory.mkdir()) {
                "Unable to create a private source-frame directory."
            }
            return FileBackedVideoFrameSource(directory, arrayOfNulls(frameCount), cacheLimit.coerceIn(1, 4))
        }

        fun fromStaticBitmap(
            cacheDirectory: File,
            bitmap: Bitmap,
            frameCount: Int
        ): FileBackedVideoFrameSource {
            val source = create(cacheDirectory, frameCount)
            try {
                source.writeFrame(0, bitmap)
                for (index in 1 until frameCount) source.reuseFrame(index, 0)
                source.seal()
                return source
            } catch (error: Throwable) {
                source.close()
                throw error
            }
        }
    }
}
