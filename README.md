<p align="center">
  <img src="docs/themekeep.svg" width="80" height="80" alt="">
</p>
<h1 align="center">ThemeKeep</h1>
<p align="center">保留你在小米手机上搭好的本地主题，避免系统检查后又换回默认样式。</p>
<p align="center"><strong>1.0.0</strong> · HyperOS / MIUI · Android 14+</p>

## 🎨 主题保留与混搭

- **自由混搭。** 可以应用整套本地主题，也可以只换图标或时钟。照常在主题商店里操作，支持的组件会自动加入清单。
- **按文件内容识别。** 即使两套图标的文件同名，换了内容，旧记录也不会套用到新图标上。
- **保留结果看得见。** 「组件」页列出已登记的项目，「概览」里能看到最近一次检查有没有报错。需要排查时，可以从「日志」页复制记录。
- **多用户分开记录。** 每个用户在自己的空间初始化一次，就有各自的登记清单。整台手机共用一个总开关，关掉它会暂停保留，已有记录仍在。

## 📲 安装与使用

需要小米系统自带的主题商店、KernelSU 或 Magisk 提供的 Root 权限，以及支持 API 102 的 Vector（构建号 3114 或更高）。

1. **启用模块。** 安装 ThemeKeep，在 Vector 里启用它，然后重启手机。
2. **首次设置。** 打开 ThemeKeep，按提示允许 Root 权限，点「授权 Root 并初始化」，确认「启用主题保留总开关」已打开。
3. **应用主题。** 点「打开主题商店」，应用本地主题或混搭组件，再回到 ThemeKeep 点「刷新」。

首页显示 **「已激活」** 表示模块已加载。想确认刚换的图标或时钟有没有登记，打开 **「组件」** 页查看。若只看到「守护已激活」，先打开一次主题商店，再回来刷新。

<details>
<summary>🛠️ 从源码构建 APK</summary>

在 Windows 上准备 PowerShell 7、JDK 17 和 Android SDK（Platform 35、Build Tools 35.0.0）。设置好 `JAVA_HOME` 和 `ANDROID_HOME` 后，在仓库根目录运行下面两条命令。

```powershell
pwsh -File .\tests\run-tests.ps1
pwsh -File .\build-apk.ps1
```

安装包会生成在 `out/ThemeKeep-1.0.0.apk`。仓库已包含编译所需的接口依赖。[libxposed/api · Apache 2.0](https://github.com/libxposed/api)

</details>

## 🌌 宇宙免责声明

ThemeKeep 是独立开发的第三方模块。请只用它保留自己制作或有权使用的主题和组件。付费主题请从正规渠道购买，分享主题文件时也请遵守作者的授权条件。

系统、Vector 或主题商店更新后，模块可能失效。授予 Root 权限前，请先备份重要数据，尤其是自己做的主题原件。如果主题商店闪退或界面显示异常，可以先在 Vector 里停用 ThemeKeep，再重启手机。

至于宇宙热寂，目前还没找到对应的开关。
