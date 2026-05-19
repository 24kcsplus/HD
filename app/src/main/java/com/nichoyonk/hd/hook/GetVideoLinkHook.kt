package com.nichoyonk.hd.hook

import com.highcapable.kavaref.KavaRef.Companion.asResolver
import com.highcapable.yukihookapi.hook.entity.YukiBaseHooker
import com.highcapable.yukihookapi.hook.log.YLog
import org.luckypray.dexkit.DexKitBridge
import java.lang.reflect.Modifier

/**  
 * description ： TODO:类的作用
 * author : 24kcsplus
 * email : 24kcsplus@gmail.com
 * date : 2026/5/18 21:12
 */
object GetVideoLinkHook : YukiBaseHooker() {
    override fun onHook() {
        loadApp("com.ss.android.ugc.aweme") {
            YLog.info("start hooking")
            appClassLoader?.let { it ->
                DexKitBridge.create(it, useMemoryDexFile = true).use { bridge ->
                    val Aweme = bridge.findClass {
                        matcher {
                            className("com.ss.android.ugc.aweme.feed.model.Aweme")
                        }
                    }.single()
                    YLog.info("found Aweme: $Aweme")
                    val getCurrentAweme = bridge.findMethod {
                        matcher {
                            name = "getCurrentAweme"
                            paramCount = 0
                            returnType = "com.ss.android.ugc.aweme.feed.model.Aweme"
                            declaredClass("com.ss.android.ugc.aweme.feed.panel.BaseListFragmentPanel")
                            noneOf {
                                add {
                                    modifiers = Modifier.ABSTRACT
                                }
                            }
                        }
                    }.single()
                    YLog.info("found getCurrentAweme: $getCurrentAweme")
                    var aweme: Any? = null
                    var video: Any? = null
                    val getCurrentAwemeInstance =
                        appClassLoader?.let { getCurrentAweme.getMethodInstance(it) }
                    getCurrentAwemeInstance?.hook {
                        after {
                            if (aweme != result) {
//                                YLog.info("getCurrentAweme result changed: $result")
                                aweme = result
                                dumpVideoUrls(aweme)
                                val url = getVideoUrlLikeXyner(aweme)
                                YLog.info("final video url = $url")
                                setDownloadAddr(video, url ?: "")
                            }
                        }
                    }

                }
            }
        }
    }

    private fun setDownloadAddr(video: Any?, originalLink: String){
        video?.asResolver()
            ?.firstFieldOrNull {
                name("downloadAddr")
            }
            ?.setQuietly(originalLink)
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

    private fun getVideoUrlLikeXyner(aweme: Any?): String? {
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
