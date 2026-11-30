package com.mwmods.wardio

import android.app.Application
import coil.ImageLoader
import coil.ImageLoaderFactory
import coil.disk.DiskCache
import com.mwmods.wardio.tools.AppExit
import com.mwmods.wardio.tools.AudioThumbnailFetcher
import com.mwmods.wardio.tools.CrashHandler
import com.mwmods.wardio.ui.theme.ThemeColorState

class WardioApplication : Application(), ImageLoaderFactory {
    override fun onCreate() {
        super.onCreate()
        CrashHandler.install(this)
        ThemeColorState.init(this)
        // Closes the app by itself after 3 idle minutes (nothing playing, nobody touching it).
        AppExit.install(this)
    }

    override fun newImageLoader(): ImageLoader {
        return ImageLoader.Builder(this)
            .components {
                add(AudioThumbnailFetcher.Factory(this@WardioApplication))
            }
            .crossfade(true)
            .diskCache {
                DiskCache.Builder()
                    .directory(cacheDir.resolve("coil_cache"))
                    .maxSizeBytes(64L * 1024 * 1024)
                    .build()
            }
            .build()
    }
}
