# HD

HD 是一个基于 LSPosed/YukiHookAPI 的抖音 Hook 试验模块，用于在抖音长按菜单中添加 `HD下载` 入口，并从当前作品对象里提取视频、图集和动图下载地址。

## 功能

- 只在抖音主进程 `com.ss.android.ugc.aweme` 中启用 Hook。
- 长按视频或图文内容后，在原生长按菜单中插入 `HD下载`。
- 普通视频保存到 `Movies/HD/`。
- 图集图片保存到 `Pictures/HD/`。
- 动图/live photo 优先保存视频部分到 `Movies/HD/`。
- 下载文件名格式为 `作者_标题_短aid.ext`，图集会追加序号，如 `作者_标题_短aid_01.heic`。
- DownloadManager 通知标题使用最终文件名，描述使用作品标题。

## 技术栈

- YukiHookAPI: Xposed/LSPosed 模块入口和 Hook 封装。
- DexKit: 运行时查找抖音内部类和方法。
- KavaRef: 反射读取混淆类字段。
- Android DownloadManager: 执行本地下载任务。

## 关键代码

- `HookEntry.kt`: 模块入口，加载抖音 Hook。
- `DownloadUrlReplaceHook.kt`: 跟踪当前 Aweme，并替换抖音原生下载参数中的播放地址。
- `NativeLongPressMenuHook.kt`: 在抖音原生长按菜单中插入 `HD下载`，并创建下载任务。
- `AwemeVideoUrlStore.kt`: 保存当前 Aweme，解析 aid、标题、作者、视频地址和图集/动图地址。

## 构建

```bash
./gradlew :app:assembleDebug
```

Debug APK 输出路径：

```text
app/build/outputs/apk/debug/app-debug.apk
```

## 安装和启用

```bash
adb install -r app/build/outputs/apk/debug/app-debug.apk
```

安装后在 LSPosed 中启用模块，并将作用域勾选为抖音。更新模块后建议强停抖音，让 LSPosed 重新加载 Hook：

```bash
adb shell am force-stop com.ss.android.ugc.aweme
```

## 使用

1. 打开抖音。
2. 长按当前视频或图文内容。
3. 在长按菜单中点击 `HD下载`。
4. 视频和动图会进入 `Movies/HD/`，图集图片会进入 `Pictures/HD/`。

## 说明

- 图集解析只读取 Aweme 的 `images` 列表，避免把封面、头像、话题图标等无关图片下载下来。
- 图片 URL 会优先避开 `vvic` 格式；如果只能拿到 vvic/HEIF 容器，会保存为 `.heic`，避免伪装成 `.jpg` 后被系统识别为损坏文件。
- 文件名会把空格和不适合文件名的字符替换为下划线。

## 排查

查看模块日志：

```bash
adb logcat -v time | rg "YukiHookAPI|native long press|album download|download replace|current aweme"
```

查看下载目录：

```bash
adb shell ls -lt /sdcard/Movies/HD
adb shell ls -lt /sdcard/Pictures/HD
```

如果修改后没有生效，先确认 APK 已重新安装、LSPosed 中模块已启用且作用域包含抖音，然后强停抖音重新打开。
