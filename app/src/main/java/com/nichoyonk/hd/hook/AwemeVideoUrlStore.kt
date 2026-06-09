package com.nichoyonk.hd.hook

import com.highcapable.kavaref.KavaRef.Companion.asResolver
import com.highcapable.yukihookapi.hook.log.YLog
import java.lang.reflect.Modifier
import java.util.Collections
import java.util.IdentityHashMap
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap

object AwemeVideoUrlStore {

    sealed class AlbumDownloadItem {
        data class StaticImage(val url: String) : AlbumDownloadItem()
        data class LivePhoto(val coverUrl: String, val videoUrl: String) : AlbumDownloadItem()
        data class VideoClip(val url: String) : AlbumDownloadItem()
    }

    private data class ImageUrlCandidate(
        val url: String,
        val score: Int,
        val path: String
    )

    private val urlByAid = ConcurrentHashMap<String, String>()

    private val imageRootFieldNames = setOf(
        "images",
        "imageInfos",
        "imageInfo",
        "imageAlbumInfo",
        "imagePostInfo",
        "imageList",
        "photoSearchInfo",
        "photoSearchEntrance",
        "pictureInfo",
        "pictureInfos"
    )

    private val imageRootMethodNames = setOf(
        "getImages",
        "getImageInfos",
        "getImageInfo",
        "getImageAlbumInfo",
        "getImagePostInfo",
        "getImageList",
        "getPhotoSearchInfo",
        "getPhotoSearchEntrance",
        "getPictureInfo",
        "getPictureInfos"
    )

    @Volatile
    var currentAweme: Any? = null
        private set

    @Volatile
    var currentVideoUrl: String? = null
        private set

    @Volatile
    private var currentAid: String? = null

    @Volatile
    private var currentTitle: String? = null

    @Volatile
    private var currentAuthorName: String? = null

    @Volatile
    private var lastLoggedAid: String? = null

    @Volatile
    private var lastLoggedUrl: String? = null

    @Volatile
    private var lastLoggedAt = 0L

    fun updateAweme(aweme: Any?) {
        if (aweme == null) return
        if (aweme == currentAweme) return

        val aid = getAid(aweme)
        if (aweme == currentAweme && aid == currentAid) return

        currentAweme = aweme
        currentAid = aid
        currentTitle = null
        currentAuthorName = null
        currentVideoUrl = aid?.let { urlByAid[it] }
        logAwemeChanged(aid)
    }

    fun getCurrentAid(): String? {
        currentAid?.let { return it }
        return getAid(currentAweme).also { aid ->
            if (!aid.isNullOrBlank()) currentAid = aid
        }
    }

    fun getCurrentTitle(): String? {
        currentTitle?.let { return it }
        return getTitle(currentAweme).also { title ->
            if (!title.isNullOrBlank()) currentTitle = title
        }
    }

    fun getCurrentAuthorName(): String? {
        currentAuthorName?.let { return it }
        return getAuthorName(currentAweme).also { authorName ->
            if (!authorName.isNullOrBlank()) currentAuthorName = authorName
        }
    }

    fun getAid(aweme: Any?): String? {
        return (getFieldValue(aweme, "aid") as? String)?.takeIf { it.isNotBlank() }
            ?: invokeNoArgMethod(aweme, "getAid").asNonBlankString()
    }

    fun getTitle(aweme: Any?): String? {
        if (aweme == null) return null

        listOf("desc", "description", "title", "itemTitle").forEach { name ->
            (getFieldValue(aweme, name) as? String).normalizeTitle()?.let { return it }
        }
        listOf("getDesc", "getDescription", "getTitle", "getItemTitle").forEach { name ->
            invokeNoArgMethod(aweme, name).asNonBlankString().normalizeTitle()?.let { return it }
        }

        val shareInfo = getFieldValue(aweme, "shareInfo") ?: invokeNoArgMethod(aweme, "getShareInfo")
        listOf("shareTitle", "title", "desc").forEach { name ->
            (getFieldValue(shareInfo, name) as? String).normalizeTitle()?.let { return it }
        }
        return null
    }

    fun getAuthorName(aweme: Any?): String? {
        if (aweme == null) return null

        listOf(
            "authorName",
            "authorNickname",
            "authorNickName",
            "nickname",
            "nickName"
        ).forEach { name ->
            (getFieldValue(aweme, name) as? String).normalizeTitle()?.let { return it }
        }

        val author = getFieldValue(aweme, "author") ?: invokeNoArgMethod(aweme, "getAuthor")
        listOf(
            "nickname",
            "nickName",
            "displayName",
            "name",
            "uniqueId",
            "unique_id",
            "shortId",
            "short_id",
            "uid"
        ).forEach { name ->
            (getFieldValue(author, name) as? String).normalizeTitle()?.let { return it }
        }
        listOf(
            "getNickname",
            "getNickName",
            "getDisplayName",
            "getName",
            "getUniqueId",
            "getUnique_id",
            "getShortId",
            "getShort_id",
            "getUid"
        ).forEach { name ->
            invokeNoArgMethod(author, name).asNonBlankString().normalizeTitle()?.let { return it }
        }
        return null
    }

    fun getVideoUrlForAid(aid: String?): String? {
        if (!aid.isNullOrBlank()) {
            urlByAid[aid]?.let { return it }
            if (aid != getCurrentAid()) return null
        }

        val resolved = currentVideoUrl ?: getVideoUrlLikeXyner().also { url ->
            currentVideoUrl = url
            val key = aid ?: getCurrentAid()
            if (!key.isNullOrBlank() && !url.isNullOrBlank()) urlByAid[key] = url
            logVideoUrlResolved(key, url)
        }
        return resolved
    }

    fun getImageUrlsLikeXyner(aweme: Any? = currentAweme): List<String> {
        return getAlbumDownloadItemsLikeXyner(aweme).mapNotNull { item ->
            (item as? AlbumDownloadItem.StaticImage)?.url
        }
    }

    fun getAlbumDownloadItemsLikeXyner(aweme: Any? = currentAweme): List<AlbumDownloadItem> {
        if (aweme == null) return emptyList()
        if (!isLikelyImageAweme(aweme)) return emptyList()

        val images = getAlbumImages(aweme)
        if (images.isEmpty()) return emptyList()

        val items = images.mapNotNull { resolveAlbumItemDownload(it) }

        if (items.isNotEmpty()) {
            val liveCount = items.count { it is AlbumDownloadItem.LivePhoto }
            val videoCount = items.count { it is AlbumDownloadItem.VideoClip }
            val imageCount = items.count { it is AlbumDownloadItem.StaticImage }
            YLog.info("album download items found: image=$imageCount, live=$liveCount, video=$videoCount")
        }
        return items
    }

    fun isLikelyImageAweme(aweme: Any? = currentAweme): Boolean {
        val awemeType = getAwemeType(aweme)
        if (awemeType == 0) return false
        return true
    }

    fun getVideoUrlLikeXyner(aweme: Any? = currentAweme): String? {
        invokeNoArgMethod(aweme, "getFirstPlayAddr")
            .asNonBlankString()
            ?.takeIf { it.isVideoUrlCandidate() }
            ?.let { return it }

        val video = invokeNoArgMethod(aweme, "getVideo") ?: getFieldValue(aweme, "video") ?: return null

        firstUrl(getFieldValue(video, "_playAddr"))?.takeIf { it.isVideoUrlCandidate() }?.let { return it }
        firstUrl(getFieldValue(video, "playAddr"))?.takeIf { it.isVideoUrlCandidate() }?.let { return it }

        val bitRates = getFieldValue(video, "bitRate") as? List<*> ?: return null
        return bitRates
            .sortedByDescending { (getFieldValue(it, "bitRate") as? Number)?.toInt() ?: 0 }
            .firstNotNullOfOrNull { bitRate ->
                firstUrl(getFieldValue(bitRate, "playAddr"))?.takeIf { it.isVideoUrlCandidate() }
            }
    }

    private fun getAwemeType(aweme: Any?): Int? {
        return (getFieldValue(aweme, "awemeType") as? Number)?.toInt()
            ?: (getFieldValue(aweme, "aweme_type") as? Number)?.toInt()
            ?: (invokeNoArgMethod(aweme, "getAwemeType") as? Number)?.toInt()
            ?: (invokeNoArgMethod(aweme, "getAweme_type") as? Number)?.toInt()
    }

    private fun getAlbumImages(aweme: Any): List<*> {
        val images = getFieldValue(aweme, "images")
            ?: invokeNoArgMethod(aweme, "getImages")
            ?: return emptyList<Any>()
        return when (images) {
            is List<*> -> images
            is Array<*> -> images.asList()
            else -> emptyList<Any>()
        }.filterNotNull()
    }

    private fun resolveAlbumItemDownload(item: Any?): AlbumDownloadItem? {
        if (item == null) return null

        val livePhotoType = (getFieldValue(item, "livePhotoType") as? Number)?.toInt()
            ?: (getFieldValue(item, "live_photo_type") as? Number)?.toInt()
            ?: (invokeNoArgMethod(item, "getLivePhotoType") as? Number)?.toInt()
        val video = getFieldValue(item, "video") ?: invokeNoArgMethod(item, "getVideo")

        if (livePhotoType == 1 && video != null) {
            val videoUrl = firstUrl(getFieldValue(video, "_playAddr"))
                ?: firstUrl(getFieldValue(video, "playAddr"))
                ?: firstImgVideoAddr(video)
            val coverUrl = firstAlbumImageUrl(item)

            if (!coverUrl.isNullOrBlank() && !videoUrl.isNullOrBlank()) {
                return AlbumDownloadItem.LivePhoto(coverUrl, videoUrl)
            }
            if (!videoUrl.isNullOrBlank()) return AlbumDownloadItem.VideoClip(videoUrl)
        }

        if (video != null) {
            firstImgVideoAddr(video)?.let { url ->
                return if (url.isVideoUrlCandidate()) AlbumDownloadItem.VideoClip(url) else AlbumDownloadItem.StaticImage(url)
            }
        }

        return firstAlbumImageUrl(item)
            ?.takeIf { it.isImageUrlCandidate() }
            ?.let { AlbumDownloadItem.StaticImage(it) }
    }

    private fun firstImgVideoAddr(video: Any?): String? {
        val bitRates = getFieldValue(video, "bitRate") as? List<*>
        bitRates
            ?.sortedByDescending { (getFieldValue(it, "bitRate") as? Number)?.toInt() ?: 0 }
            ?.firstNotNullOfOrNull { bitRate ->
                val isH265 = (getFieldValue(bitRate, "isH265") as? Number)?.toInt()
                    ?: (getFieldValue(bitRate, "is_h265") as? Number)?.toInt()
                if (isH265 == 2) null else firstUrl(getFieldValue(bitRate, "playAddr"))
            }
            ?.let { return it }

        listOf("h264PlayAddr", "playAddrH265", "playAddr").forEach { name ->
            firstUrl(getFieldValue(video, name))?.let { return it }
        }
        return null
    }

    private fun getFieldValue(obj: Any?, name: String): Any? {
        if (obj == null) return null

        return obj.asResolver()
            .optional(silent = true)
            .firstFieldOrNull {
                superclass()
                name(name)
            }
            ?.getQuietly<Any?>()
    }

    private fun firstUrl(model: Any?): String? {
        val list = (getFieldValue(model, "urlList") as? List<*>)
            ?: (invokeNoArgMethod(model, "getUrlList") as? List<*>)
        return list?.firstOrNull { it is String && it.isNotBlank() } as? String
    }

    private fun firstAlbumImageUrl(model: Any?): String? {
        val list = (getFieldValue(model, "urlList") as? List<*>)
            ?: (invokeNoArgMethod(model, "getUrlList") as? List<*>)
            ?: return null
        val urls = list.filterIsInstance<String>()
            .filter { it.isNotBlank() && it.isImageUrlCandidate() }
        return urls.firstOrNull { !it.isVvicImageUrl() } ?: urls.firstOrNull()
    }

    private fun findBestImageUrl(obj: Any?): ImageUrlCandidate? {
        val candidates = mutableListOf<ImageUrlCandidate>()
        collectImageCandidates(
            obj = obj,
            path = obj?.javaClass?.name.orEmpty(),
            depth = 0,
            visited = identitySet(),
            out = candidates
        )
        return candidates.maxByOrNull { it.score }
    }

    private fun collectImageCandidates(
        obj: Any?,
        path: String,
        depth: Int,
        visited: MutableSet<Any>,
        out: MutableList<ImageUrlCandidate>
    ) {
        if (obj == null || depth > 6 || out.size > 200) return

        if (obj is String) {
            if (obj.isImageUrlCandidate()) out += ImageUrlCandidate(obj, scoreImageUrl(path, obj), path)
            return
        }

        if (obj is Collection<*>) {
            obj.forEachIndexed { index, item ->
                collectImageCandidates(item, "$path[$index]", depth + 1, visited, out)
            }
            return
        }

        if (obj is Map<*, *>) {
            obj.values.forEachIndexed { index, item ->
                collectImageCandidates(item, "$path.value[$index]", depth + 1, visited, out)
            }
            return
        }

        val clazz = obj.javaClass
        if (clazz.isArray) {
            val size = java.lang.reflect.Array.getLength(obj)
            for (index in 0 until size) {
                collectImageCandidates(java.lang.reflect.Array.get(obj, index), "$path[$index]", depth + 1, visited, out)
            }
            return
        }
        if (obj.isSimpleValue() || !visited.add(obj)) return

        firstImageUrl(obj, path)?.let {
            out += it
            return
        }

        getAllFieldValues(obj)
            .filterNot { (name, _) -> name.isIgnoredImageFieldName() }
            .sortedByDescending { (name, _) -> imagePathScore(name) }
            .forEach { (name, value) ->
                collectImageCandidates(value, "$path.$name", depth + 1, visited, out)
            }
    }

    private fun firstImageUrl(model: Any?, path: String): ImageUrlCandidate? {
        val urlList = (getFieldValue(model, "urlList") as? List<*>)
            ?: (invokeNoArgMethod(model, "getUrlList") as? List<*>)
            ?: return null

        val url = urlList.firstOrNull { it is String && it.isImageUrlCandidate() } as? String ?: return null
        return ImageUrlCandidate(url, scoreImageUrl(path, url), path)
    }

    private fun findNamedImageFields(obj: Any): List<Any> {
        return getAllFieldValues(obj)
            .filter { (name, value) ->
                value != null && name.isImageRootName()
            }
            .mapNotNull { (_, value) -> value }
    }

    private fun getAllFieldValues(obj: Any): List<Pair<String, Any?>> {
        val values = mutableListOf<Pair<String, Any?>>()
        var clazz: Class<*>? = obj.javaClass
        while (clazz != null && clazz != Any::class.java) {
            clazz.declaredFields
                .filterNot { Modifier.isStatic(it.modifiers) }
                .forEach { field ->
                    val value = runCatching {
                        field.isAccessible = true
                        field.get(obj)
                    }.getOrNull()
                    values += field.name to value
                }
            clazz = clazz.superclass
        }
        return values
    }

    private fun dedupeImageCandidates(candidates: List<ImageUrlCandidate>): List<String> {
        val bestByKey = linkedMapOf<String, ImageUrlCandidate>()
        candidates.forEach { candidate ->
            val key = candidate.url.imageDedupeKey()
            val old = bestByKey[key]
            if (old == null || candidate.score > old.score) bestByKey[key] = candidate
        }
        return bestByKey.values
            .map { it.url }
    }

    private fun String.isImageRootName(): Boolean {
        val name = lowercase(Locale.ROOT)
        return "image" in name || "photo" in name || "picture" in name || name == "images"
    }

    private fun String.isImageUrlCandidate(): Boolean {
        if (!startsWith("http://") && !startsWith("https://")) return false

        val url = lowercase(Locale.ROOT)
        if ("aweme/v1/play" in url || ".mp4" in url || "mime_type=video" in url) return false
        if ("avatar" in url || "music" in url || "sticker" in url) return false

        return "douyinpic" in url ||
            "imagex" in url ||
            "/image/" in url ||
            "image" in url ||
            ".jpg" in url ||
            ".jpeg" in url ||
            ".png" in url ||
            ".webp" in url ||
            ".heic" in url ||
            "tos-cn-i-" in url
    }

    private fun String.isVideoUrlCandidate(): Boolean {
        if (!startsWith("http://") && !startsWith("https://")) return false

        val url = lowercase(Locale.ROOT)
        if ("mime_type=audio" in url || "audio_mp4" in url || "/audio/" in url) return false
        return "aweme/v1/play" in url || "mime_type=video" in url || ".mp4" in url || "douyinvod" in url
    }

    private fun String.isVvicImageUrl(): Boolean {
        val url = lowercase(Locale.ROOT)
        return "_vvic" in url || "vvic" in url
    }

    private fun String.isIgnoredImageFieldName(): Boolean {
        val name = lowercase(Locale.ROOT)
        return name == "video" ||
            "music" in name ||
            "author" in name ||
            "avatar" in name ||
            "cover" in name ||
            "share" in name ||
            "comment" in name ||
            "challenge" in name ||
            "sticker" in name ||
            "label" in name
    }

    private fun scoreImageUrl(path: String, url: String): Int {
        return imagePathScore(path) + imageUrlScore(url)
    }

    private fun imagePathScore(path: String): Int {
        val value = path.lowercase(Locale.ROOT)
        var score = 0
        if ("origin" in value || "original" in value || "raw" in value || "download" in value) score += 50
        if ("large" in value || "big" in value || "display" in value || "main" in value) score += 20
        if ("thumb" in value || "thumbnail" in value || "cover" in value || "avatar" in value || "small" in value) score -= 30
        return score
    }

    private fun imageUrlScore(url: String): Int {
        val value = url.lowercase(Locale.ROOT)
        var score = 0
        if ("douyinpic" in value) score += 40
        if ("imagex" in value || "image" in value) score += 20
        if (".jpg" in value || ".jpeg" in value || ".png" in value || ".webp" in value || ".heic" in value) score += 20
        if ("resize" in value || "q75" in value || "thumb" in value) score -= 10
        return score
    }

    private fun String.imageDedupeKey(): String {
        val noQuery = substringBefore('?')
        val noTemplate = noQuery.substringBefore('~')
        return noTemplate.substringAfter("://")
    }

    private fun Any.isSimpleValue(): Boolean {
        return this is Number ||
            this is Boolean ||
            this is Char ||
            this is Enum<*> ||
            this is Class<*>
    }

    private fun identitySet(): MutableSet<Any> {
        return Collections.newSetFromMap(IdentityHashMap())
    }

    private fun invokeNoArgMethod(obj: Any?, name: String): Any? {
        if (obj == null) return null

        var clazz: Class<*>? = obj.javaClass
        while (clazz != null) {
            val method = clazz.declaredMethods.firstOrNull {
                it.name == name && it.parameterTypes.isEmpty()
            }
            if (method != null) {
                return runCatching {
                    method.isAccessible = true
                    method.invoke(obj)
                }.getOrNull()
            }
            clazz = clazz.superclass
        }
        return null
    }

    private fun Any?.asNonBlankString(): String? {
        return (this as? String)?.takeIf { it.isNotBlank() }
    }

    private fun String?.normalizeTitle(): String? {
        val value = this
            ?.replace(Regex("\\s+"), " ")
            ?.trim()
            ?.takeIf { it.isNotBlank() && it.lowercase(Locale.ROOT) != "null" }
            ?: return null

        return if (value.length <= 120) value else value.take(120)
    }

    private fun Any?.safeLogValue(maxLength: Int = 500): String {
        val value = runCatching { this?.toString() ?: "null" }.getOrElse { "<toString failed: ${it.message}>" }
        return if (value.length <= maxLength) value else value.take(maxLength) + "...<truncated>"
    }

    private fun logAwemeChanged(aid: String?) {
        val now = System.currentTimeMillis()
        if (aid == lastLoggedAid && now - lastLoggedAt < 3_000L) return

        lastLoggedAid = aid
        lastLoggedAt = now

        YLog.info("current aweme changed: aid=$aid")
    }

    private fun logVideoUrlResolved(aid: String?, url: String?) {
        val now = System.currentTimeMillis()
        if (aid == lastLoggedAid && url == lastLoggedUrl && now - lastLoggedAt < 5_000L) return

        lastLoggedAid = aid
        lastLoggedUrl = url
        lastLoggedAt = now

        YLog.info("final video url = ${url.safeLogValue()}")
    }
}
