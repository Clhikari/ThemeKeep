<p align="center">
  <img src="docs/themekeep.svg" width="80" height="80" alt="">
</p>
<h1 align="center">ThemeKeep</h1>
<p align="center">保留你在小米手机上搭好的本地主题，避免系统检查后又换回默认样式。</p>
<p align="center">
  <img src="https://img.shields.io/badge/version-v1.0.0-007ec6?style=flat" alt="版本 v1.0.0">
  <img src="https://img.shields.io/badge/tested_on-HyperOS_4.0.4.0_%C2%B7_Android_17-4c9b46?style=flat" alt="真机实测环境 HyperOS 4.0.4.0、Android 17">
</p>
<p align="center">
  <a href="https://github.com/Clhikari/ThemeKeep/releases/latest"><strong>下载最新版 APK</strong></a> · 在发布页的 Assets 中选择 <code>.apk</code> 文件
</p>

## 🎨 主题保留与混搭

- **自由混搭。** 可以应用整套本地主题，也可以只换图标或时钟。照常在主题商店里操作，支持的组件会自动加入清单。
- **按文件内容识别。** 即使两套图标的文件同名，换了内容，旧记录也不会套用到新图标上。
- **保留结果看得见。** 「组件」页列出已登记的项目，「概览」里能看到最近一次检查有没有报错。需要排查时，可以从「日志」页复制记录。
- **多用户分开记录。** 每个用户在自己的空间初始化一次，就有各自的登记清单。整台手机共用一个总开关，关掉它会暂停保留，已有记录仍在。

## 📱 适配范围

**只受理 HyperOS 4 的适配请求，其他系统（含 MIUI 和其他 HyperOS 大版本）不予受理。**

请使用系统自带的小米主题商店。

模块使用 **libxposed API 102**。还会检查 Xposed 框架报告的构建号，低于 `3114` 时模块不会启用。这项检查适用于所有框架，各框架的构建号由各自项目定义。

## 📲 安装与使用

安装前请准备好 KernelSU 或 Magisk，并安装符合上述要求的 Xposed 框架。

当前包名为 `io.github.clhikari.themekeep`。如果装过旧包 `dev.themekeep`，请先在框架管理器里停用旧模块，再按下面的步骤安装新版。两个包会被 Android 识别为不同的应用。

1. **启用模块。** 安装 ThemeKeep，在你使用的 Xposed 框架管理器里启用它，然后重启手机。
2. **首次设置。** 打开 ThemeKeep，按提示允许 Root 权限，点「授权 Root 并初始化」，确认「启用主题保留总开关」已打开。
3. **应用主题。** 点「打开主题商店」，应用本地主题或混搭组件，再回到 ThemeKeep 点「刷新」。

首页显示 **「已激活」** 表示模块已加载。想确认刚换的图标或时钟有没有登记，打开 **「组件」** 页查看。若只看到「守护已激活」，先打开一次主题商店，再回来刷新。

如果启用后主题商店闪退或界面显示异常，可以在框架管理器里停用 ThemeKeep，再重启手机。

<details>
<summary>🛠️ 从源码构建 APK</summary>

在 Windows 上准备 PowerShell 7、JDK 17 和 Android SDK（Platform 35、Build Tools 35.0.0）。设置好 `JAVA_HOME` 和 `ANDROID_HOME` 后，在仓库根目录运行下面两条命令。

```powershell
pwsh -File .\tests\run-tests.ps1
pwsh -File .\build-apk.ps1
```

安装包会生成在 `out/ThemeKeep-1.0.0.apk`。仓库已包含编译所需的接口依赖。[libxposed/api · Apache 2.0](https://github.com/libxposed/api)

</details>

## 注意

ThemeKeep 是独立开发的第三方模块，与小米官方没有隶属关系。模块按现状提供，无法保证主题永久保留。

- **主题与素材授权。** 请只保留自己制作或有权使用的主题。付费主题请从正规渠道购买，试用主题请遵守试用期限。拆分、改编、转载或出售他人的图标、壁纸等素材前，请确认作者的授权涵盖相应用途。
- **Root 与设备风险。** 只在自己有权管理的设备上使用，并确认安装包来源可信。初始化会用 Root 权限写入系统目录、调整文件权限和 SELinux 标签。模块随系统进程加载，运行异常可能影响系统界面或主题商店。请先备份重要数据。
- **主题原件请单独备份。** 登记清单保存的是组件路径、大小和文件摘要。主题文件一旦被覆盖或删除，仅凭清单无法恢复原件。
- **反馈时保护隐私。** 在「日志」页点「复制」，运行记录会进入剪贴板，其中可能有设备代号、系统版本和文件路径。公开反馈前请检查内容，只贴与问题有关的几行。
