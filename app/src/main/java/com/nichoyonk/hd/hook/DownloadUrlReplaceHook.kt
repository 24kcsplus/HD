package com.nichoyonk.hd.hook

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.widget.Toast
import com.highcapable.yukihookapi.hook.entity.YukiBaseHooker
import com.highcapable.yukihookapi.hook.log.YLog
import org.luckypray.dexkit.DexKitBridge
import java.lang.reflect.Method
import java.lang.reflect.Modifier

object DownloadUrlReplaceHook : YukiBaseHooker() {

    private data class KnownDownloadShape(
        val params: List<String>,
        val urlArgIndex: Int
    )

    private val knownDownloadShapes = listOf(
        KnownDownloadShape(
            params = listOf(
                "android.content.Context",
                "java.lang.String",
                "java.lang.String",
                "java.lang.String",
                "java.lang.String",
                "java.lang.String"
            ),
            urlArgIndex = 3
        ),
        KnownDownloadShape(
            params = listOf(
                "android.content.Context",
                "java.lang.String",
                "java.lang.String",
                "java.lang.String",
                "java.lang.String",
                "boolean"
            ),
            urlArgIndex = 2
        )
    )

    @Volatile
    private var lastToastKey: String? = null

    override fun onHook() {
        loadApp("com.ss.android.ugc.aweme") {
            if (processName != packageName) return@loadApp

            val loader = appClassLoader ?: return@loadApp
            DexKitBridge.create(loader, useMemoryDexFile = true).use { bridge ->
                hookCurrentAwemeTracker(bridge, loader)

                val ownerClasses = findDownloadOwnerClasses(bridge, loader)
                if (ownerClasses.isEmpty()) {
                    YLog.info("download probe: no owner class found by feed_video_long")
                    return@use
                }

                val hooked = hashSetOf<String>()
                ownerClasses.forEach { ownerClass ->
                    YLog.info("download probe owner class: ${ownerClass.name}")
                    logOwnerCandidateMethods(ownerClass)
                    ownerClass.declaredMethods
                        .filter { method -> method.isProbeCandidate() }
                        .forEach { method ->
                            val key = method.signatureKey()
                            if (hooked.add(key)) {
                                YLog.info("download replace hook method: ${method.prettySignature()}")
                                hookDownloadMethod(method)
                            }
                        }
                }
            }
        }
    }

    private fun hookCurrentAwemeTracker(bridge: DexKitBridge, loader: ClassLoader) {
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
        }.firstOrNull() ?: return

        val method = runCatching { getCurrentAweme.getMethodInstance(loader) }
            .onFailure { YLog.error("getCurrentAweme instance failed: $getCurrentAweme", it) }
            .getOrNull() ?: return

        YLog.info("hook download current aweme tracker: $method")
        method.hook {
            after {
                AwemeVideoUrlStore.updateAweme(result)
            }
        }
    }

    private fun findDownloadOwnerClasses(bridge: DexKitBridge, loader: ClassLoader): List<Class<*>> {
        val anchorMethods = bridge.findMethod {
            matcher {
                paramCount = 6
                usingEqStrings("feed_video_long")
            }
        }.ifEmpty {
            bridge.findMethod {
                matcher {
                    paramCount = 6
                    usingStrings("feed_video_long")
                }
            }
        }

        YLog.info("download probe anchor count=${anchorMethods.size}")
        anchorMethods.forEachIndexed { index, method ->
            YLog.info("download probe anchor[$index]=$method")
        }

        return anchorMethods.mapNotNull { method ->
            runCatching { method.getMethodInstance(loader).declaringClass }
                .onFailure { YLog.error("get download owner class failed: $method", it) }
                .getOrNull()
        }.distinctBy { it.name }
    }

    private fun logOwnerCandidateMethods(ownerClass: Class<*>) {
        ownerClass.declaredMethods
            .filter { method -> method.parameterTypes.size == 6 }
            .forEach { method ->
                val knownShape = method.knownShape()
                YLog.info(
                    "download probe owner 6-param method: ${method.prettySignature()}, " +
                        "knownUrlArg=${knownShape?.urlArgIndex ?: "unknown"}"
                )
            }
    }

    private fun Method.isProbeCandidate(): Boolean {
        if (Modifier.isAbstract(modifiers)) return false
        if (parameterTypes.size != 6) return false

        val paramNames = parameterTypes.map { it.name }
        if (knownDownloadShapes.any { it.params == paramNames }) return true

        val firstParamIsContext = paramNames.firstOrNull() == "android.content.Context"
        val stringParamCount = paramNames.count { it == "java.lang.String" }
        return firstParamIsContext && stringParamCount >= 4
    }

    private fun hookDownloadMethod(method: Method) {
        method.hook {
            before {
                val aidArg = args.getOrNull(1) as? String
                val knownShape = method.knownShape()
                val currentAid = AwemeVideoUrlStore.getCurrentAid()
                val currentUrl = AwemeVideoUrlStore.getVideoUrlForAid(aidArg)

                YLog.info(
                    "download replace called: ${method.prettySignature()}, " +
                        "knownUrlArg=${knownShape?.urlArgIndex ?: "unknown"}, " +
                        "aidArg=$aidArg, currentAid=$currentAid, currentUrl=${currentUrl.safeLogValue()}"
                )
                args.forEachIndexed { index, value ->
                    val mark = if (knownShape?.urlArgIndex == index) " <- knownUrlArg" else ""
                    YLog.info(
                        "download probe arg[$index] " +
                            "type=${value?.javaClass?.name ?: "null"} " +
                            "value=${value.safeLogValue()}$mark"
                    )
                }

                if (knownShape == null) {
                    YLog.info("download replace skip: unknown method shape")
                    return@before
                }
                if (currentUrl.isNullOrBlank()) {
                    YLog.info("download replace skip: current url is empty")
                    return@before
                }

                val oldUrl = args(knownShape.urlArgIndex).any()
                if (oldUrl == currentUrl) {
                    YLog.info("download replace skip: arg${knownShape.urlArgIndex} already replaced")
                    return@before
                }

                args(knownShape.urlArgIndex).set(currentUrl)
                YLog.info(
                    "download replace success: arg${knownShape.urlArgIndex}, " +
                        "old=${oldUrl.safeLogValue()}, new=${currentUrl.safeLogValue()}"
                )
                toastChanged(args.getOrNull(0) as? Context, currentAid ?: aidArg, knownShape.urlArgIndex, currentUrl)
            }
        }
    }

    private fun Method.knownShape(): KnownDownloadShape? {
        val paramNames = parameterTypes.map { it.name }
        return knownDownloadShapes.firstOrNull { it.params == paramNames }
    }

    private fun Method.prettySignature(): String {
        return "${Modifier.toString(modifiers)} ${returnType.name} " +
            "${declaringClass.name}.${name}(${parameterTypes.joinToString { it.name }})"
    }

    private fun Method.signatureKey(): String {
        return "${declaringClass.name}#$name(${parameterTypes.joinToString { it.name }})"
    }

    private fun toastChanged(context: Context?, aid: String?, urlArgIndex: Int, url: String) {
        val appContext = context?.applicationContext ?: return
        val toastKey = "${aid.orEmpty()}:$urlArgIndex:$url"
        if (toastKey == lastToastKey) return
        lastToastKey = toastKey

        Handler(Looper.getMainLooper()).post {
            Toast.makeText(appContext, "已替换无水印下载地址", Toast.LENGTH_SHORT).show()
        }
    }

    private fun Any?.safeLogValue(maxLength: Int = 500): String {
        val value = runCatching { this?.toString() ?: "null" }.getOrElse { "<toString failed: ${it.message}>" }
        return if (value.length <= maxLength) value else value.take(maxLength) + "...<truncated>"
    }
}
