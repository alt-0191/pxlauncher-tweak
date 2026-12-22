# PXLauncher Tweak

[English](README.md)

适用于 Pixel Launcher 和兼容 Android 17 Launcher3 构建的 LSPosed 模块。它可以打断应用和文件夹的打开动画，并改善主题图标蒙版。

## 功能

- **打断动画**：应用打开时上滑，会收回到图标或小组件；收回途中再点一次，会从当前位置重新打开。文件夹同样支持打开途中关闭。
- **主题图标蒙版**：为没有自带单色图层的已启用用户应用生成蒙版，并修正明暗颠倒。
- **逐应用反转遮罩**：可在「应用范围」中为已启用的应用勾选「反转遮罩」。反转只用于深色模式，浅色模式继续使用标准蒙版。
- **预览与诊断**：可切换浅色、深色和原图查看效果，区分系统图标和模块蒙版，并查看 Hook 状态与最近动画日志。

## 安装和使用

1. 安装 APK，并在 LSPosed 中启用 `dev.alt0191.pxlaunchertweak`。
2. 在模块作用域中勾选当前默认桌面并重启桌面。默认列出 Pixel Launcher 和 AOSP Launcher3，其他 Launcher3 分支需手动添加。
3. 打开 PXLauncher Tweak，选择需要的功能。
4. 使用主题图标时，先在桌面设置中开启主题图标，再打开模块的「主题图标修复」。选择图标样式，在「应用范围」中启用应用，并可用「图标预览」检查效果。
5. 点按「应用并重启桌面」。

## 下载

请从 [GitHub Releases](https://github.com/alt-0191/pxlauncher-tweak/releases/latest) 下载最新 APK。

## 兼容性

- 仅支持 Android 17，需要 LSPosed 和 Xposed API 101 或更高版本。
- 已在 Pixel 7 Pro 的 Pixel Launcher 907 上测试。
- Android 17 AOSP Launcher3QuickStep 预期支持动画、主题图标和文件夹，但未做实机验证。
- 不含 Quickstep 的 AOSP Launcher3 可使用文件夹和主题图标；应用窗口动画依赖 `com.android.quickstep`。
- 第三方 Launcher3 分支需要匹配 Android 17 内部接口。请手动勾选作用域，并在「Hook 诊断」中检查状态。
- 不支持 Android 16 及更早版本；Android 18 和 Canary 尚未测试。

## 构建

```bash
./gradlew :app:lintDebug :app:assembleDebug :app:assembleRelease
```

需要 JDK 21、Android SDK Platform 37 和 Build Tools 37.0.0。设置 `releaseStoreFile`、`releaseStorePassword`、`releaseKeyAlias` 和 `releaseKeyPassword` Gradle 属性后会自动签名 Release；配置仓库 Secrets 后，GitHub Actions 会在打标签时发布签名 APK。

## 许可

项目采用 [MIT](LICENSE) 许可。APK 内置的 libxposed service 采用 Apache 2.0 许可，许可证文本位于 `assets/licenses/libxposed-service-APACHE-2.0.txt`。
