package com.nichoyonk.hd.hook

import android.app.DownloadManager
import android.app.Dialog
import android.content.Context
import android.net.Uri
import android.os.Environment
import android.os.Bundle
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.PopupWindow
import android.widget.TextView
import android.widget.Toast
import com.highcapable.yukihookapi.hook.entity.YukiBaseHooker
import com.highcapable.yukihookapi.hook.log.YLog
import java.util.Locale

object NativeLongPressMenuHook : YukiBaseHooker() {

    private const val INSERT_TAG = "com.nichoyonk.hd.NativeLongPressMenuHook.item"
    private const val ANCHOR_TEXT = "不感兴趣"
    private const val MENU_TEXT = "HD下载"

    override fun onHook() {
        loadApp("com.ss.android.ugc.aweme") {
            if (processName != packageName) return@loadApp

            appClassLoader?.let { hookLongPressPanelFragment(it) }
            hookDialogShow()
            hookPopupWindowShows()
        }
    }

    private fun hookLongPressPanelFragment(loader: ClassLoader) {
        val fragmentClass = runCatching { loader.loadClass("androidx.fragment.app.Fragment") }
            .onFailure { YLog.error("native long press menu Fragment class not found", it) }
            .getOrNull() ?: return

        hookFragmentViewReadyMethod(fragmentClass, "performViewCreated")
        hookFragmentViewReadyMethod(fragmentClass, "performResume")

        runCatching {
            fragmentClass.getDeclaredMethod("onViewCreated", View::class.java, Bundle::class.java).hook {
                after {
                    if (!instance.isLongPressPanelFragment()) return@after
                    (args.getOrNull(0) as? View)?.scheduleInsertHdMenuItem()
                }
            }
        }.onFailure { YLog.error("native long press menu hook onViewCreated failed", it) }
    }

    private fun hookFragmentViewReadyMethod(fragmentClass: Class<*>, methodName: String) {
        runCatching {
            fragmentClass.getDeclaredMethod(methodName).hook {
                after {
                    if (!instance.isLongPressPanelFragment()) return@after
                    (invokeNoArgMethod(instance, "getView") as? View)?.scheduleInsertHdMenuItem()
                }
            }
        }.onFailure { YLog.error("native long press menu hook $methodName failed", it) }
    }

    private fun Any?.isLongPressPanelFragment(): Boolean {
        val fragment = this ?: return false
        val className = fragment.javaClass.name
        val tag = invokeNoArgMethod(fragment, "getTag") as? String
        return "LongPressPanelFragment" in className || tag == "LongPressPanelFragment"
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

    private fun hookDialogShow() {
        Dialog::class.java.getDeclaredMethod("show").hook {
            after {
                val dialog = instance as? Dialog ?: return@after
                dialog.window?.decorView?.scheduleInsertHdMenuItem()
            }
        }
    }

    private fun hookPopupWindowShows() {
        val intType = Int::class.javaPrimitiveType ?: return
        hookPopupShowMethod("showAtLocation", View::class.java, intType, intType, intType)
        hookPopupShowMethod("showAsDropDown", View::class.java)
        hookPopupShowMethod("showAsDropDown", View::class.java, intType, intType)
        hookPopupShowMethod("showAsDropDown", View::class.java, intType, intType, intType)
    }

    private fun hookPopupShowMethod(name: String, vararg parameterTypes: Class<*>) {
        runCatching {
            PopupWindow::class.java.getDeclaredMethod(name, *parameterTypes).hook {
                after {
                    val popupWindow = instance as? PopupWindow ?: return@after
                    popupWindow.contentView?.scheduleInsertHdMenuItem()
                }
            }
        }.onFailure {
            YLog.info("native long press menu popup method not found: $name/${parameterTypes.size}")
        }
    }

    private fun LinearLayout.hasHdMenuItem(): Boolean {
        for (index in 0 until childCount) {
            if (getChildAt(index).tag == INSERT_TAG) return true
        }
        return false
    }

    private fun View.scheduleInsertHdMenuItem() {
        post { tryInsertHdMenuItem() }
        postDelayed({ tryInsertHdMenuItem() }, 80L)
        postDelayed({ tryInsertHdMenuItem() }, 180L)
        postDelayed({ tryInsertHdMenuItem() }, 320L)
        postDelayed({ tryInsertHdMenuItem() }, 600L)
        postDelayed({ tryInsertHdMenuItem() }, 1_000L)
    }

    private fun View.tryInsertHdMenuItem(): Boolean {
        val anchorTitle = findTextView(ANCHOR_TEXT) ?: return false
        val anchorRow = anchorTitle.findClickableMenuRow() ?: return false
        val container = anchorRow.parent as? LinearLayout ?: return false
        if (container.hasHdMenuItem()) return true

        val insertIndex = container.indexOfChild(anchorRow)
        if (insertIndex < 0) return false

        container.addView(createHdMenuItem(anchorRow.context, anchorRow, anchorTitle), insertIndex + 1)
        YLog.info("native long press menu item inserted after: $ANCHOR_TEXT")
        return true
    }

    private fun TextView.findClickableMenuRow(): ViewGroup? {
        var current = parent
        while (current is ViewGroup) {
            val parentContainer = current.parent
            if (current.tag != INSERT_TAG && current.isClickable && parentContainer is LinearLayout) return current
            current = parentContainer
        }
        return null
    }

    private fun View.findTextView(expected: String, depth: Int = 0): TextView? {
        if (depth > 12) return null
        if (this is TextView && text?.toString() == expected) return this
        if (this !is ViewGroup) return null
        if (childCount > 80) return null

        for (index in 0 until childCount) {
            getChildAt(index).findTextView(expected, depth + 1)?.let { return it }
        }
        return null
    }

    private fun createHdMenuItem(context: Context, anchorRow: ViewGroup, anchorTitle: TextView): View {
        val item = LinearLayout(context).apply {
            tag = INSERT_TAG
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            isClickable = true
            isFocusable = true
            contentDescription = MENU_TEXT
            setPadding(dp(context, 16), 0, dp(context, 16), 0)
            background = anchorRow.background?.constantState?.newDrawable()?.mutate()
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                anchorRow.nativeRowHeight(context)
            )
            setOnClickListener {
                startDownload(context)
            }
        }

        val icon = TextView(context).apply {
            text = "↓"
            gravity = Gravity.CENTER
            setTextColor(anchorTitle.currentTextColor)
            setTextSize(TypedValue.COMPLEX_UNIT_PX, anchorTitle.textSize)
            typeface = android.graphics.Typeface.DEFAULT_BOLD
            includeFontPadding = anchorTitle.includeFontPadding
            isSingleLine = true
        }
        item.addView(icon, LinearLayout.LayoutParams(dp(context, 20), ViewGroup.LayoutParams.MATCH_PARENT))

        val title = TextView(context).apply {
            text = MENU_TEXT
            applyTextStyleFrom(anchorTitle)
            gravity = Gravity.CENTER_VERTICAL
            isSingleLine = true
        }
        item.addView(
            title,
            LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1f).apply {
                marginStart = dp(context, 12)
            }
        )

        return item
    }

    private fun startDownload(context: Context) {
        val aid = AwemeVideoUrlStore.getCurrentAid().orEmpty()
        val title = AwemeVideoUrlStore.getCurrentTitle()
        val imageUrls = AwemeVideoUrlStore.getImageUrlsLikeXyner()
        if (imageUrls.isNotEmpty()) {
            YLog.info("native long press menu HD item clicked, imageCount=${imageUrls.size}")
            startImageDownloads(context, imageUrls, aid, title)
            return
        }

        val url = AwemeVideoUrlStore.getVideoUrlForAid(aid.takeIf { it.isNotBlank() })
        YLog.info("native long press menu HD item clicked, url=${url.safeLogValue()}")
        startVideoDownload(context, url, aid, title)
    }

    private fun startVideoDownload(context: Context, url: String?, aid: String, title: String?) {
        val appContext = context.applicationContext
        if (url.isNullOrBlank()) {
            Toast.makeText(appContext, "HD下载: 未获取到播放地址", Toast.LENGTH_SHORT).show()
            return
        }
        if (!url.startsWith("http://") && !url.startsWith("https://")) {
            YLog.info("native long press menu download skip: unsupported url=${url.safeLogValue()}")
            Toast.makeText(appContext, "HD下载: 地址格式不支持", Toast.LENGTH_SHORT).show()
            return
        }

        val fileName = buildVideoFileName(aid, title)
        val request = buildDownloadRequest(
            url = url,
            title = title ?: "HD视频下载",
            fileName = fileName,
            mimeType = "video/mp4",
            directory = Environment.DIRECTORY_MOVIES
        )

        runCatching {
            val manager = appContext.getSystemService(Context.DOWNLOAD_SERVICE) as DownloadManager
            manager.enqueue(request)
        }.onSuccess { id ->
            YLog.info("native long press menu download enqueued: id=$id, file=$fileName, url=${url.safeLogValue()}")
            Toast.makeText(appContext, "HD下载: 已开始下载", Toast.LENGTH_SHORT).show()
        }.onFailure { throwable ->
            YLog.error("native long press menu download failed", throwable)
            Toast.makeText(appContext, "HD下载: 启动下载失败", Toast.LENGTH_SHORT).show()
        }
    }

    private fun startImageDownloads(context: Context, urls: List<String>, aid: String, title: String?) {
        val appContext = context.applicationContext
        val manager = appContext.getSystemService(Context.DOWNLOAD_SERVICE) as DownloadManager
        var successCount = 0

        urls.forEachIndexed { index, url ->
            if (!url.startsWith("http://") && !url.startsWith("https://")) {
                YLog.info("native long press menu image download skip: unsupported url=${url.safeLogValue()}")
                return@forEachIndexed
            }

            val fileName = buildImageFileName(aid, title, index + 1, url)
            val request = buildDownloadRequest(
                url = url,
                title = title ?: "HD图集下载",
                fileName = fileName,
                mimeType = imageMimeType(fileName),
                directory = Environment.DIRECTORY_PICTURES
            )

            runCatching {
                manager.enqueue(request)
            }.onSuccess { id ->
                successCount += 1
                YLog.info("native long press menu image download enqueued: id=$id, file=$fileName, url=${url.safeLogValue()}")
            }.onFailure { throwable ->
                YLog.error("native long press menu image download failed: file=$fileName", throwable)
            }
        }

        Toast.makeText(
            appContext,
            if (successCount > 0) "HD下载: 已开始下载 $successCount 张图片" else "HD下载: 启动图集下载失败",
            Toast.LENGTH_SHORT
        ).show()
    }

    private fun buildDownloadRequest(
        url: String,
        title: String,
        fileName: String,
        mimeType: String,
        directory: String
    ): DownloadManager.Request {
        return DownloadManager.Request(Uri.parse(url)).apply {
            setTitle(title)
            setDescription(fileName)
            setMimeType(mimeType)
            setAllowedOverMetered(true)
            setAllowedOverRoaming(true)
            setNotificationVisibility(DownloadManager.Request.VISIBILITY_VISIBLE_NOTIFY_COMPLETED)
            allowScanningByMediaScanner()
            setDestinationInExternalPublicDir(directory, "HD/$fileName")
        }
    }

    private fun buildVideoFileName(aid: String, title: String?): String {
        return "${buildBaseFileName(aid, title)}.mp4"
    }

    private fun buildImageFileName(aid: String, title: String?, index: Int, url: String): String {
        return "${buildBaseFileName(aid, title)}_${index.toString().padStart(2, '0')}.${imageExtension(url)}"
    }

    private fun buildBaseFileName(aid: String, title: String?): String {
        val titlePart = title.toSafeFilePart(maxLength = 72)
        val aidPart = aid.toSafeFilePart(maxLength = 32)
        val suffix = aidPart.takeLast(6).takeIf { it.isNotBlank() }

        if (titlePart.isNotBlank()) {
            return if (suffix != null) "${titlePart}_$suffix" else titlePart
        }

        val fallback = aidPart.ifBlank { System.currentTimeMillis().toString() }
        return "douyin_$fallback"
    }

    private fun imageExtension(url: String): String {
        val lower = url.lowercase(Locale.ROOT)
        return when {
            ".png" in lower -> "png"
            ".jpeg" in lower -> "jpg"
            ".jpg" in lower -> "jpg"
            ".webp" in lower -> "webp"
            ".heic" in lower -> "heic"
            else -> "jpg"
        }
    }

    private fun imageMimeType(fileName: String): String {
        return when (fileName.substringAfterLast('.', "").lowercase(Locale.ROOT)) {
            "png" -> "image/png"
            "webp" -> "image/webp"
            "heic" -> "image/heic"
            else -> "image/jpeg"
        }
    }

    private fun String?.toSafeFilePart(maxLength: Int): String {
        val value = this?.trim().orEmpty()
        if (value.isBlank()) return ""

        val builder = StringBuilder()
        var lastWasUnderscore = false
        value.forEach { char ->
            val safeChar = when {
                char.isLetterOrDigit() || char == '_' || char == '-' -> char
                char.isWhitespace() -> '_'
                else -> '_'
            }
            if (safeChar == '_') {
                if (!lastWasUnderscore && builder.isNotEmpty()) builder.append(safeChar)
                lastWasUnderscore = true
            } else {
                builder.append(safeChar)
                lastWasUnderscore = false
            }
        }

        return builder.toString()
            .trim('_', '-')
            .take(maxLength)
            .trim('_', '-')
    }

    private fun ViewGroup.nativeRowHeight(context: Context): Int {
        val layoutHeight = layoutParams?.height ?: 0
        return when {
            height > 0 -> height
            layoutHeight > 0 -> layoutHeight
            else -> dp(context, 52)
        }
    }

    private fun TextView.applyTextStyleFrom(anchor: TextView) {
        setTextColor(anchor.currentTextColor)
        setTextSize(TypedValue.COMPLEX_UNIT_PX, anchor.textSize)
        typeface = anchor.typeface
        includeFontPadding = anchor.includeFontPadding
    }

    private fun dp(context: Context, value: Int): Int {
        return (value * context.resources.displayMetrics.density + 0.5f).toInt()
    }

    private fun Any?.safeLogValue(maxLength: Int = 500): String {
        val value = runCatching { this?.toString() ?: "null" }.getOrElse { "<toString failed: ${it.message}>" }
        return if (value.length <= maxLength) value else value.take(maxLength) + "...<truncated>"
    }
}
