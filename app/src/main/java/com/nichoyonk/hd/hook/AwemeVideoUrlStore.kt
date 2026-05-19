package com.nichoyonk.hd.hook

import com.highcapable.kavaref.KavaRef.Companion.asResolver
import com.highcapable.yukihookapi.hook.log.YLog
import java.util.concurrent.ConcurrentHashMap

object AwemeVideoUrlStore {

    private val urlByAid = ConcurrentHashMap<String, String>()

    @Volatile
    var currentAweme: Any? = null
        private set

    @Volatile
    var currentVideoUrl: String? = null
        private set

    fun updateAweme(aweme: Any?) {
        if (aweme == null) return
        if (aweme == currentAweme && currentVideoUrl != null) return

        currentAweme = aweme
        dumpVideoUrls(aweme)
        currentVideoUrl = getVideoUrlLikeXyner(aweme)
        val aid = getAid(aweme)
        if (!aid.isNullOrBlank() && !currentVideoUrl.isNullOrBlank()) {
            urlByAid[aid] = currentVideoUrl.orEmpty()
        }
        YLog.info("final video url = $currentVideoUrl")
    }

    fun getCurrentAid(): String? = getAid(currentAweme)

    fun getAid(aweme: Any?): String? = getFieldValue(aweme, "aid") as? String

    fun getVideoUrlForAid(aid: String?): String? {
        if (!aid.isNullOrBlank()) {
            urlByAid[aid]?.let { return it }
            if (aid != getCurrentAid()) return null
        }
        return currentVideoUrl ?: getVideoUrlLikeXyner()
    }

    fun getVideoUrlLikeXyner(aweme: Any? = currentAweme): String? {
        val video = getFieldValue(aweme, "video") ?: return null

        firstUrl(getFieldValue(video, "_playAddr"))?.let { return it }
        firstUrl(getFieldValue(video, "playAddr"))?.let { return it }

        val bitRates = getFieldValue(video, "bitRate") as? List<*> ?: return null
        return bitRates
            .sortedByDescending { (getFieldValue(it, "bitRate") as? Number)?.toInt() ?: 0 }
            .firstNotNullOfOrNull { bitRate ->
                firstUrl(getFieldValue(bitRate, "playAddr"))
            }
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
        val list = getFieldValue(model, "urlList") as? List<*>
        return list?.firstOrNull { it is String && it.isNotBlank() } as? String
    }

    private fun dumpVideoUrls(aweme: Any?) {
        val video = getFieldValue(aweme, "video") ?: return

        YLog.info("playAddr = ${firstUrl(getFieldValue(video, "playAddr"))}")
        YLog.info("_playAddr = ${firstUrl(getFieldValue(video, "_playAddr"))}")
        YLog.info("playAddrH265 = ${firstUrl(getFieldValue(video, "playAddrH265"))}")
        YLog.info("downloadAddr = ${firstUrl(getFieldValue(video, "downloadAddr"))}")

        val bitRates = getFieldValue(video, "bitRate") as? List<*> ?: return
        bitRates.forEachIndexed { index, item ->
            YLog.info(
                "bitRate[$index] " +
                    "br=${getFieldValue(item, "bitRate")} " +
                    "gear=${getFieldValue(item, "gearName")} " +
                    "h265=${getFieldValue(item, "isH265")} " +
                    "url=${firstUrl(getFieldValue(item, "playAddr"))}"
            )
        }
    }
}
