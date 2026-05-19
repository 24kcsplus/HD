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

    private data class ReplaceSpec(
        val params: List<String>,
        val urlArgIndex: Int
    )

    private val replaceSpecs = listOf(
        ReplaceSpec(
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
        ReplaceSpec(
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

                val ownerClass = findDownloadOwnerClass(bridge, loader) ?: return@use
                YLog.info("found download owner class: ${ownerClass.name}")

                replaceSpecs.forEach { spec ->
                    ownerClass.declaredMethods
                        .filter { method -> method.matches(spec.params) }
                        .forEach { method ->
                            YLog.info("hook download url replace method: $method")
                            hookDownloadMethod(method, spec)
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

    private fun findDownloadOwnerClass(bridge: DexKitBridge, loader: ClassLoader): Class<*>? {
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

        YLog.info("found download anchor methods: $anchorMethods")

        return anchorMethods.firstNotNullOfOrNull { method ->
            runCatching { method.getMethodInstance(loader).declaringClass }
                .onFailure { YLog.error("get download owner class failed: $method", it) }
                .getOrNull()
        }
    }

    private fun Method.matches(params: List<String>): Boolean {
        if (Modifier.isAbstract(modifiers)) return false
        return parameterTypes.map { it.name } == params
    }

    private fun hookDownloadMethod(method: Method, spec: ReplaceSpec) {
        method.hook {
            before {
                val aidArg = args.getOrNull(1) as? String
                val noWatermarkUrl = AwemeVideoUrlStore.getVideoUrlForAid(aidArg) ?: return@before

                val oldUrl = args(spec.urlArgIndex).any()
                if (oldUrl == noWatermarkUrl) return@before

                val currentAid = AwemeVideoUrlStore.getCurrentAid()
                YLog.info(
                    "download args before: " +
                        args.mapIndexed { index, value -> "$index=${value?.javaClass?.name}:$value" }
                )
                YLog.info(
                    "replace download url arg${spec.urlArgIndex}, aidArg=$aidArg, " +
                        "currentAid=$currentAid, old=$oldUrl, new=$noWatermarkUrl"
                )

                args(spec.urlArgIndex).set(noWatermarkUrl)
                toastChanged(args.getOrNull(0) as? Context, currentAid ?: aidArg, spec.urlArgIndex)
            }
        }
    }

    private fun toastChanged(context: Context?, aid: String?, urlArgIndex: Int) {
        val appContext = context?.applicationContext ?: return
        val toastKey = "${aid.orEmpty()}:$urlArgIndex:${AwemeVideoUrlStore.currentVideoUrl.orEmpty()}"
        if (toastKey == lastToastKey) return
        lastToastKey = toastKey

        Handler(Looper.getMainLooper()).post {
            Toast.makeText(appContext, "已替换无水印下载地址", Toast.LENGTH_SHORT).show()
        }
    }
}
