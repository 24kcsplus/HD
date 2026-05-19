package com.nichoyonk.hd.hook

import com.highcapable.kavaref.KavaRef.Companion.asResolver
import com.highcapable.yukihookapi.annotation.xposed.InjectYukiHookWithXposed
import com.highcapable.yukihookapi.hook.factory.configs
import com.highcapable.yukihookapi.hook.factory.encase
import com.highcapable.yukihookapi.hook.log.YLog
import com.highcapable.yukihookapi.hook.xposed.proxy.IYukiHookXposedInit
import org.luckypray.dexkit.DexKitBridge
import java.lang.reflect.Modifier

@InjectYukiHookWithXposed
class HookEntry : IYukiHookXposedInit {

    companion object {
        init {
            System.loadLibrary("dexkit")
        }
    }

    override fun onInit() = configs {
    }

    override fun onHook() = encase {
        loadApp("com.ss.android.ugc.aweme", GetVideoLinkHook)
    }
}
