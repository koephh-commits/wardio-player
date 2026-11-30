package com.mwmods.wardio.tools

import android.content.ContentUris
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.os.Build
import android.provider.MediaStore
import androidx.core.graphics.drawable.toDrawable
import coil.ImageLoader
import coil.decode.DataSource
import coil.fetch.DrawableResult
import coil.fetch.FetchResult
import coil.fetch.Fetcher
import coil.request.Options
import coil.size.pxOrElse
import java.io.File

class AudioThumbnailFetcher(
    private val uri: Uri,
    private val options: Options,
    private val context: Context
) : Fetcher {

    override suspend fun fetch(): FetchResult? {
        // 1. Try modern ContentResolver.loadThumbnail (fast, system-cached, per-song correct).
        //    Only available on Android 10 (Q) and above.
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val thumbnail = runCatching {
                val width = options.size.width.pxOrElse { 512 }
                val height = options.size.height.pxOrElse { 512 }
                context.contentResolver.loadThumbnail(uri, android.util.Size(width, height), null)
            }.getOrNull()

            if (thumbnail != null) {
                return DrawableResult(
                    drawable = thumbnail.toDrawable(context.resources),
                    isSampled = true,
                    dataSource = DataSource.DISK
                )
            }
        }

        // 2. An image sharing the song's own exact filename (e.g. "Song Title.jpg") is
        //    unambiguously that song's cover, so it takes priority even over embedded art.
        val filePath = getFilePathFromUri()
        if (filePath != null) {
            findExactNameCoverFile(filePath)?.let { coverFile ->
                val bitmap = runCatching { decodeSampled(coverFile.absolutePath) }.getOrNull()
                if (bitmap != null) {
                    return DrawableResult(
                        drawable = bitmap.toDrawable(context.resources),
                        isSampled = true,
                        dataSource = DataSource.DISK
                    )
                }
            }
        }

        // 3. Embedded picture via MediaMetadataRetriever — this is specific to the song
        //    itself, so it must be checked (and take priority) before falling back to a
        //    generic folder-level cover file that every song in the folder would otherwise share.
        //    Android's native retriever frequently fails to pull embedded art out of
        //    Opus/OGG (Vorbis comment) containers even though the artwork is present, so for
        //    those formats Jaudiotagger — already used elsewhere in this app for Vorbis/FLAC
        //    metadata — is tried first as it reads the METADATA_BLOCK_PICTURE tag directly.
        val extensionForCover = filePath?.substringAfterLast('.')?.lowercase()
        if (filePath != null && (extensionForCover == "opus" || extensionForCover == "ogg")) {
            runCatching {
                val audioFile = org.jaudiotagger.audio.AudioFileIO.read(File(filePath))
                audioFile.tag?.firstArtwork?.binaryData
            }.getOrNull()?.let { artworkBytes ->
                val bitmap = runCatching { decodeSampled(artworkBytes) }.getOrNull()
                if (bitmap != null) {
                    return DrawableResult(
                        drawable = bitmap.toDrawable(context.resources),
                        isSampled = true,
                        dataSource = DataSource.DISK
                    )
                }
            }
        }

        val retriever = MediaMetadataRetriever()
        try {
            retriever.setDataSource(context, uri)
            retriever.embeddedPicture?.let { picture ->
                val bitmap = decodeSampled(picture)
                if (bitmap != null) {
                    return DrawableResult(
                        drawable = bitmap.toDrawable(context.resources),
                        isSampled = true,
                        dataSource = DataSource.DISK
                    )
                }
            }
        } catch (e: Exception) {
            e.printStackTrace()
        } finally {
            retriever.release()
        }

        // 3b. No embedded art on this song — now it's safe to fall back to a generic
        //     folder-level cover image (cover.jpg, folder.jpg, etc.) shared by the folder.
        if (filePath != null) {
            findGenericFolderCoverFile(filePath)?.let { coverFile ->
                val bitmap = runCatching { decodeSampled(coverFile.absolutePath) }.getOrNull()
                if (bitmap != null) {
                    return DrawableResult(
                        drawable = bitmap.toDrawable(context.resources),
                        isSampled = true,
                        dataSource = DataSource.DISK
                    )
                }
            }
        }

        // 4. Final fallback to MediaStore album art
        val mediaId = try {
            ContentUris.parseId(uri)
        } catch (_: Exception) { null } ?: return null

        val projection = arrayOf(MediaStore.Audio.Media.ALBUM_ID)
        val albumId = context.contentResolver.query(
            MediaStore.Audio.Media.EXTERNAL_CONTENT_URI,
            projection,
            MediaStore.Audio.Media._ID + " = ?",
            arrayOf(mediaId.toString()),
            null
        )?.use { cursor ->
            if (cursor.moveToFirst()) {
                cursor.getLong(cursor.getColumnIndexOrThrow(MediaStore.Audio.Media.ALBUM_ID))
            } else null
        } ?: return null

        val albumArtUri = ContentUris.withAppendedId(
            Uri.parse("content://media/external/audio/albumart"),
            albumId
        )

        return runCatching {
            context.contentResolver.openInputStream(albumArtUri)?.use { stream ->
                val bitmap = BitmapFactory.decodeStream(stream)
                if (bitmap != null) {
                    DrawableResult(
                        drawable = bitmap.toDrawable(context.resources),
                        isSampled = true,
                        dataSource = DataSource.DISK
                    )
                } else null
            }
        }.getOrNull()
    }

    // Cover art decoded by the fallbacks below (embedded picture, "Song.jpg", cover.jpg...) used to be
    // decoded at full resolution and handed to Coil as is. A 3000x3000 cover is 36 MB as ARGB_8888,
    // so a few of them filled Coil's memory cache and spiked the heap while scrolling a list.
    // The decode now keeps the longest side at or above the requested size (capped), by sampling.
    private fun targetSide(): Int {
        val w = options.size.width.pxOrElse { MAX_COVER_SIDE }
        val h = options.size.height.pxOrElse { MAX_COVER_SIDE }
        return maxOf(w, h).coerceIn(MIN_COVER_SIDE, MAX_COVER_SIDE)
    }

    /** Largest power-of-two sample size that still leaves the longest side >= [target]. */
    private fun sampleSizeFor(width: Int, height: Int, target: Int): Int {
        var sample = 1
        while (maxOf(width, height) / (sample * 2) >= target) sample *= 2
        return sample
    }

    private fun decodeSampled(bytes: ByteArray): Bitmap? {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null
        val opts = BitmapFactory.Options().apply {
            inSampleSize = sampleSizeFor(bounds.outWidth, bounds.outHeight, targetSide())
        }
        return BitmapFactory.decodeByteArray(bytes, 0, bytes.size, opts)
    }

    private fun decodeSampled(path: String): Bitmap? {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(path, bounds)
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null
        val opts = BitmapFactory.Options().apply {
            inSampleSize = sampleSizeFor(bounds.outWidth, bounds.outHeight, targetSide())
        }
        return BitmapFactory.decodeFile(path, opts)
    }

    /** Resolves the on-disk file path for this song's content URI via MediaStore, if available. */
    private fun getFilePathFromUri(): String? {
        val mediaId = try {
            ContentUris.parseId(uri)
        } catch (_: Exception) {
            return null
        }
        return runCatching {
            context.contentResolver.query(
                MediaStore.Audio.Media.EXTERNAL_CONTENT_URI,
                arrayOf(MediaStore.Audio.Media.DATA),
                MediaStore.Audio.Media._ID + " = ?",
                arrayOf(mediaId.toString()),
                null
            )?.use { cursor ->
                if (cursor.moveToFirst()) {
                    cursor.getString(cursor.getColumnIndexOrThrow(MediaStore.Audio.Media.DATA))
                } else null
            }
        }.getOrNull()
    }

    /**
     * Looks for an image file sharing the song's exact filename
     * (e.g. "Song Title.mp3" -> "Song Title.jpg"). This is unambiguously that
     * song's own cover, so it's checked ahead of embedded art.
     */
    private fun findExactNameCoverFile(songFilePath: String): File? {
        val songFile = File(songFilePath)
        val folder = songFile.parentFile ?: return null
        if (!folder.exists() || !folder.isDirectory) return null

        val extensions = listOf("jpg", "jpeg", "png", "webp")
        val songBaseName = songFile.nameWithoutExtension

        for (ext in extensions) {
            val candidate = File(folder, "$songBaseName.$ext")
            if (candidate.exists() && candidate.isFile) return candidate
        }

        return null
    }

    /**
     * Looks for a generic folder-level cover image (cover, folder, album, art,
     * front, artwork) across common extensions. Since a single one of these files
     * is shared by every song in the folder, it's only used once a song has been
     * confirmed to have no embedded picture of its own.
     */
    private fun findGenericFolderCoverFile(songFilePath: String): File? {
        val songFile = File(songFilePath)
        val folder = songFile.parentFile ?: return null
        if (!folder.exists() || !folder.isDirectory) return null

        val extensions = listOf("jpg", "jpeg", "png", "webp")
        val genericNames = listOf("cover", "folder", "album", "art", "front", "artwork")
        for (name in genericNames) {
            for (ext in extensions) {
                val candidate = File(folder, "$name.$ext")
                if (candidate.exists() && candidate.isFile) return candidate
                val candidateCap = File(folder, "${name.replaceFirstChar { it.uppercase() }}.$ext")
                if (candidateCap.exists() && candidateCap.isFile) return candidateCap
            }
        }

        return null
    }

    private companion object {
        /** Covers are never kept larger than this (longest side, px) by the fallback decoders. */
        const val MAX_COVER_SIDE = 1536
        const val MIN_COVER_SIDE = 64
    }

    class Factory(private val context: Context) : Fetcher.Factory<Uri> {
        override fun create(data: Uri, options: Options, imageLoader: ImageLoader): Fetcher? {
            if (data.scheme == "content" && data.toString().contains("audio/media")) {
                return AudioThumbnailFetcher(data, options, context)
            }
            return null
        }
    }
}
