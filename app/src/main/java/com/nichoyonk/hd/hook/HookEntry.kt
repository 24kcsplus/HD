package com.nichoyonk.hd.hook

import android.util.Log
import com.highcapable.kavaref.KavaRef.Companion.asResolver
import com.highcapable.yukihookapi.annotation.xposed.InjectYukiHookWithXposed
import com.highcapable.yukihookapi.hook.factory.configs
import com.highcapable.yukihookapi.hook.factory.encase
import com.highcapable.yukihookapi.hook.param.PackageParam
import com.highcapable.yukihookapi.hook.xposed.proxy.IYukiHookXposedInit
import org.luckypray.dexkit.DexKitBridge
import java.lang.reflect.Method

@InjectYukiHookWithXposed
class HookEntry : IYukiHookXposedInit {

    override fun onInit() = configs {
    }

    override fun onHook() = encase {
        loadApp(DOUYIN_PACKAGE) {
            val loader = appClassLoader ?: return@loadApp
            runCatching { hookDouYinCurrentAweme(loader) }
                .onFailure { Log.e(TAG, "install douyin media hook failed", it) }
        }
    }

    private fun PackageParam.hookDouYinCurrentAweme(loader: ClassLoader) {
        val targetMethods = DexKitBridge.create(loader, true).use { bridge ->
            val awemeClassName = bridge.findAwemeClassName()
            val methods = bridge.findCurrentAwemeMethods(loader, awemeClassName)
            Log.i(TAG, "DexKit aweme=$awemeClassName currentAwemeMethods=${methods.size}")
            methods
        }

        targetMethods.forEach { method ->
            method.hook {
                after {
                    result?.let { aweme ->
                        DouYinMediaExtractor.logAwemeMedia("${method.declaringClass.name}.${method.name}", aweme)
                    }
                }
            }
        }
    }

    private fun DexKitBridge.findAwemeClassName(): String {
        return runCatching {
            findClass {
                searchPackages(DOUYIN_PACKAGE)
                matcher {
                    className(AWEME_CLASS_NAME)
                    addFieldForName("video")
                    addFieldForName("images")
                }
            }.firstOrNull()?.name
        }.getOrNull() ?: AWEME_CLASS_NAME
    }

    private fun DexKitBridge.findCurrentAwemeMethods(
        loader: ClassLoader,
        awemeClassName: String
    ): List<Method> {
        val strict = runCatching {
            findMethod {
                searchPackages(DOUYIN_PACKAGE)
                matcher {
                    name("getCurrentAweme")
                    returnType(awemeClassName)
                    paramCount(0)
                }
            }
        }.getOrNull().orEmpty()

        val fallback = if (strict.isNotEmpty()) emptyList() else runCatching {
            findMethod {
                searchPackages(DOUYIN_PACKAGE)
                matcher {
                    name("getCurrentAweme")
                    paramCount(0)
                }
            }
        }.getOrNull().orEmpty()

        return (strict + fallback)
            .mapNotNull { runCatching { it.getMethodInstance(loader) }.getOrNull() }
            .distinctBy { "${it.declaringClass.name}#${it.name}(${it.parameterTypes.joinToString { type -> type.name }})" }
    }

    private object DouYinMediaExtractor {

        fun logAwemeMedia(source: String, aweme: Any) {
            val items = extractAwemeMedia(aweme)
            if (items.isEmpty()) {
                Log.d(TAG, "[$source] no playable media url found")
                return
            }
            val message = items.joinToString(separator = "\n") { item ->
                when (item) {
                    is MediaItem.Video -> "video source=${item.source} codec=${item.codec} url=${item.url}"
                    is MediaItem.Image -> "image url=${item.url}"
                    is MediaItem.LivePhoto -> "livePhoto cover=${item.coverUrl} video=${item.videoUrl}"
                }
            }
            Log.i(TAG, "[$source] found ${items.size} media url(s):\n$message")
        }

        private fun extractAwemeMedia(aweme: Any): List<MediaItem> {
            val awemeType = aweme.intField("awemeType") ?: aweme.intField("aweme_type")
            return if (awemeType == 68) extractAlbumItems(aweme) else listOfNotNull(extractVideoItem(aweme))
        }

        private fun extractVideoItem(aweme: Any): MediaItem.Video? {
            val video = aweme.fieldValue("video") ?: return null
            return extractPreferredVideoUrl(video)
        }

        private fun extractAlbumItems(aweme: Any): List<MediaItem> {
            val images = aweme.fieldValue("images").asObjectList()
            return images.mapNotNull { resolveAlbumItem(it) }
        }

        private fun resolveAlbumItem(imageItem: Any): MediaItem? {
            val video = imageItem.fieldValue("video")
            val livePhotoType = imageItem.intField("livePhotoType") ?: 0
            if (livePhotoType == 1 && video != null) {
                val coverUrl = firstUrl(imageItem.fieldValue("urlList"))
                val videoUrl = firstUrl(video.fieldValue("_playAddr")?.fieldValue("urlList"))
                    ?: firstUrl(video.fieldValue("playAddr")?.fieldValue("urlList"))
                if (!coverUrl.isNullOrBlank() && !videoUrl.isNullOrBlank()) {
                    return MediaItem.LivePhoto(coverUrl, videoUrl)
                }
                if (!videoUrl.isNullOrBlank()) return MediaItem.Image(videoUrl)
            }

            if (video != null) {
                val imageVideoUrl = extractImageVideoUrls(video).firstOrNull()
                if (!imageVideoUrl.isNullOrBlank()) return MediaItem.Image(imageVideoUrl)
            }

            return firstUrl(imageItem.fieldValue("urlList"))?.let { MediaItem.Image(it) }
        }

        private fun extractPreferredVideoUrl(video: Any): MediaItem.Video? {
            firstUrl(video.fieldValue("_playAddr")?.fieldValue("urlList"))?.let {
                return MediaItem.Video(it, codec = "H.264/DASH", source = "_playAddr")
            }
            firstUrl(video.fieldValue("playAddr")?.fieldValue("urlList"))?.let {
                return MediaItem.Video(it, codec = "H.264/DASH", source = "playAddr")
            }

            val bitRateItems = video.fieldValue("bitRate")
                .asObjectList()
                .sortedByDescending { it.intField("bitRate") ?: 0 }
            bitRateItems.forEach { bitRateItem ->
                firstUrl(bitRateItem.fieldValue("playAddr")?.fieldValue("urlList"))?.let {
                    return MediaItem.Video(it, codec = "Standard", source = "bitRate")
                }
            }
            return null
        }

        private fun extractImageVideoUrls(video: Any): List<String> {
            val bitRateUrls = video.fieldValue("bitRate")
                .asObjectList()
                .sortedByDescending { it.intField("bitRate") ?: 0 }
                .mapNotNull { bitRateItem ->
                    if (bitRateItem.intField("isH265") == 2) null
                    else firstUrl(bitRateItem.fieldValue("playAddr")?.fieldValue("urlList"))
                }
            if (bitRateUrls.isNotEmpty()) return bitRateUrls

            return listOf("h264PlayAddr", "playAddrH265", "playAddr")
                .mapNotNull { fieldName -> firstUrl(video.fieldValue(fieldName)?.fieldValue("urlList")) }
        }

        private fun Any?.fieldValue(fieldName: String): Any? {
            val target = this ?: return null
            return runCatching {
                target.asResolver()
                    .optional(silent = true)
                    .firstFieldOrNull { name(fieldName) }
                    ?.getQuietly()
            }.getOrNull()
        }

        private fun Any?.intField(fieldName: String): Int? {
            return when (val value = fieldValue(fieldName)) {
                is Number -> value.toInt()
                is String -> value.toIntOrNull()
                else -> null
            }
        }

        private fun Any?.asObjectList(): List<Any> {
            return when (this) {
                is Iterable<*> -> filterNotNull()
                is Array<*> -> filterNotNull()
                else -> emptyList()
            }
        }

        private fun firstUrl(urlList: Any?): String? {
            return urlList.asObjectList().firstNotNullOfOrNull { it as? String }
                ?.takeIf { it.isNotBlank() }
        }

        private sealed class MediaItem {
            data class Video(val url: String, val codec: String, val source: String) : MediaItem()
            data class Image(val url: String) : MediaItem()
            data class LivePhoto(val coverUrl: String, val videoUrl: String) : MediaItem()
        }
    }

    private companion object {
        const val TAG = "HD-DouYinHook"
        const val DOUYIN_PACKAGE = "com.ss.android.ugc.aweme"
        const val AWEME_CLASS_NAME = "com.ss.android.ugc.aweme.feed.model.Aweme"
    }
}
