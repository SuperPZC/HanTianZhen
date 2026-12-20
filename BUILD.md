# 编译韩添帧 0.16.0 标准版

在 Windows x64 上使用 PowerShell 7 和 Git。将 JAVA_HOME 指向 JDK（本版使用 JDK 25），ANDROID_SDK_ROOT 指向 Android SDK。用 SDK Manager 安装 Android 35 平台、Build Tools 35.0.0、NDK 28.2.13676358 和 CMake 3.22.1（含 Ninja）。

## 准备依赖

在工作目录运行以下命令。原 DXBC 子模块地址失效，单独从存档提取该目录，避免递归拉取全部子模块。

~~~powershell
git clone --branch v0.16.0 https://github.com/SuperPZC/HanTianZhen.git
Set-Location HanTianZhen
git clone https://github.com/FrankBarretta/lsfg-vk-android.git vendor/lsfg-vk-android
git -C vendor/lsfg-vk-android checkout --detach b55b1820c81294b62c787384462eaef9bb6d6e7d
git -C vendor/lsfg-vk-android submodule update --init thirdparty/volk
git clone --no-checkout https://github.com/AlkaidLab/lsfg-vk-android-legacy.git vendor/legacy
git -C vendor/legacy checkout d35751e42ca44e11c46c7c33243faf7f88087081 -- thirdparty/dxbc
New-Item -ItemType Directory -Force vendor/lsfg-vk-android/thirdparty/dxbc
Copy-Item 'vendor/legacy/thirdparty/dxbc/*' vendor/lsfg-vk-android/thirdparty/dxbc -Recurse -Force
Get-Item vendor/lsfg-vk-android/thirdparty/dxbc/CMakeLists.txt
~~~

## 编译与测试

~~~powershell
pwsh -NoProfile -File ./build.ps1 -Scratch E:/Codex/Temp
~~~

脚本运行测试并生成 dist/HanTianZhen-0.16.0-unsigned.apk。未签名包不能直接安装。若依赖已有本地副本，可用 -Engine 指定引擎源码根目录，用 -BuildTools、-AndroidJar、-Ndk、-CmakeBin 覆盖工具路径。可选的 -TestDll 用于本地测试，DLL 不会打包。

## 自行签名

首次在仓库外创建密钥，妥善备份，后续升级复用。按提示输入密码。请按需替换盘符和目录。

~~~powershell
New-Item -ItemType Directory -Force E:/Keys
& "$env:JAVA_HOME/bin/keytool.exe" -genkeypair -keystore E:/Keys/my-release.p12 -storetype PKCS12 -alias release -keyalg RSA -keysize 3072 -validity 10000
pwsh -NoProfile -File ./build.ps1 -Scratch E:/Codex/Temp -Keystore E:/Keys/my-release.p12
~~~

签名和对齐校验通过后，安装 dist/HanTianZhen-0.16.0-arm64-v8a.apk。自签包不能直接覆盖不同签名的安装包。启动后按[使用说明](USAGE.md)导入自己的正版 DLL。
