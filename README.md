<img src="res/drawable-nodpi/portrait.png" width="96" align="right" alt="韩添帧图标">

# 韩添帧

为看《凡人修仙传》而做的安卓视频插帧工具，看韩天尊用韩添帧~

在你常用的播放器里看电影、电视剧或动漫。韩添帧通过 Android 单应用共享获取画面，在设备上生成中间帧，再用悬浮层显示。无需转换原视频。

**[下载 0.16.0 标准版](https://github.com/SuperPZC/HanTianZhen/releases/download/v0.16.0/HanTianZhen-0.16.0-arm64-v8a.apk)** · [使用说明](USAGE.md) · [编译教程](BUILD.md) · [反馈问题](https://github.com/SuperPZC/HanTianZhen/issues)

## 适用设备

- Android 14 及以上，ARM64，系统共享面板需支持只共享单个应用。
- 以骁龙 8 Elite 为主要开发和测试平台。其他芯片、图形驱动及系统的兼容性与性能可能不同。
- 面向视频播放，有缓冲延迟，不适合游戏。受保护的视频可能无法采集。

## 快速开始

1. 安装标准版，允许显示悬浮窗。第一次可以直接用独立算法体验。
2. 如果要使用 LSFG，请自行从 Steam 正版 Lossless Scaling 安装目录取得 `Lossless.dll`，复制到手机，在「引擎」中导入并选择版本。
3. 点击「选择播放器」，系统弹窗中**只共享播放器这一个应用**。选择整个屏幕可能导致回录或黑屏。
4. 全屏播放，长按悬浮窗开启插帧。再次长按或三指轻触视频可关闭。结束观看后，在菜单或系统通知中停止共享。

## 如何选择引擎

| 引擎 | 所需文件 | 使用建议 |
| --- | --- | --- |
| 独立算法 | 无 | 首次体验、检查采集和显示是否正常 |
| LSFG 3.1 | 兼容的正版 DLL | 可选两倍或三倍 |
| LSFG 4.0 | 兼容的正版 DLL | SDR 视频，固定两倍，优先优化 25 FPS 片源 |

骁龙 8 Elite 可先试 **原尺寸采集、75% 运动分辨率、异步插帧、垂直同步**。25 FPS 两倍输出目标为 50 FPS，实际效果取决于播放器送帧、系统采集和 GPU 负载。

## 开发与贡献

`src/` 包含 Android 客户端、帧节奏和渲染逻辑，`native/` 包含 JNI 与 Vulkan 适配，`assets/` 包含独立算法着色器和许可说明。欢迎提交其他处理器的兼容性测试与改进。提交前请按[编译教程](BUILD.md)运行测试，提供设备、播放器、参数和可复现步骤。

## 作者与许可

作者 **上行八度** · [哔哩哔哩](https://b23.tv/IH1x3Oa) · [抖音](https://v.douyin.com/hoyukp5y4kw/) · [小红书](https://xhslink.cn/o/Ac6V0LesdNh) · 微信公众号「上行八度」

感谢 [LSFG-Android](https://github.com/FrankBarretta/LSFG-Android)、[lsfg-vk-android](https://github.com/FrankBarretta/lsfg-vk-android)、[volk](https://github.com/zeux/volk) 和 [DXBC 存档](https://github.com/AlkaidLab/lsfg-vk-android-legacy)。本项目由第三方独立开发，与 Lossless Scaling 官方无隶属关系。

原创代码采用 [MIT 许可证](LICENSE)。图标和第三方组件不在原创代码的授权范围内，详见[中文许可说明](assets/LICENSES_ZH.txt)和[第三方声明](assets/THIRD_PARTY_NOTICES.txt)。仓库和标准版不附带商业 DLL、模型或签名私钥。
