param(
    [string]$Sdk=$env:ANDROID_SDK_ROOT,
    [string]$ToolsVersion='35.0.0',
    [string]$NdkVersion='28.2.13676358',
    [string]$CmakeVersion='3.22.1',
    [string]$BuildTools, [string]$AndroidJar, [string]$Ndk, [string]$CmakeBin,
    [string]$Engine="$PSScriptRoot\vendor\lsfg-vk-android",
    [string]$Scratch=$env:TEMP, [string]$Keystore, [string]$TestDll
)
$ErrorActionPreference='Stop'
$root=$PSScriptRoot
$jdk=Join-Path $env:JAVA_HOME 'bin'
$bt=if($BuildTools){$BuildTools}else{Join-Path $Sdk "build-tools\$ToolsVersion"}
$android=if($AndroidJar){$AndroidJar}else{Join-Path $Sdk "platforms\android-35\android.jar"}
if(!$Ndk){$Ndk=Join-Path $Sdk "ndk\$NdkVersion"}
if(!$CmakeBin){$CmakeBin=Join-Path $Sdk "cmake\$CmakeVersion\bin"}
$build=Join-Path $Scratch ("htz-"+[guid]::NewGuid())
$classes=Join-Path $build 'classes'
$tests=Join-Path $build 'tests'
$dist=Join-Path $root 'dist'
New-Item -ItemType Directory -Force -Path $classes,$tests,$dist | Out-Null
$env:TEMP=$env:TMP=$build
$env:ANDROID_USER_HOME=$build
$env:JAVA_TOOL_OPTIONS="-Djava.io.tmpdir=`"$build`" -Duser.home=`"$build`" -XX:-UsePerfData -Dfile.encoding=UTF-8"
if(Get-ChildItem "$root\assets","$root\res" -Recurse -File | Where-Object Extension -in '.dll','.apk','.p12','.jks','.keystore','.pem','.key'){throw 'Unexpected private asset'}
function Invoke-BuildTool([string]$File) {
    & $File @args
    if ($LASTEXITCODE -ne 0) { throw "$File exited with $LASTEXITCODE" }
}
Push-Location $root
try {
    Invoke-BuildTool "$jdk\javac.exe" --release 11 -encoding UTF-8 -d $tests src\HomeLayout.java tests\HomeLayoutTest.java src\WarmKey.java src\DoubleGuard.java src\RefreshTrial.java src\DiagWindow.java tests\WarmKeyTest.java tests\DoubleGuardTest.java tests\RefreshTrialTest.java tests\DiagWindowTest.java src\CaptureSize.java src\HudMetrics.java src\BadgeDock.java tests\BadgeDockTest.java tests\DisplayOptionsTest.java src\Cadence.java src\FrameSlots.java src\FrameGuard.java src\FramePacer.java src\SessionLog.java src\LsfgResources.java src\Lsfg4Hashes.java tests\LsfgResourcesTest.java tests\CadenceTest.java tests\FrameGuardTest.java tests\FramePacerTest.java tests\SessionLogTest.java
    foreach($name in 'HomeLayoutTest','WarmKeyTest','DoubleGuardTest','RefreshTrialTest','DiagWindowTest'){
        Invoke-BuildTool "$jdk\java.exe" -ea -cp $tests "cn.filmflow.lab.$name"
    }
    Invoke-BuildTool "$jdk\java.exe" -ea -cp $tests cn.filmflow.lab.BadgeDockTest
    Invoke-BuildTool "$jdk\java.exe" -ea -cp $tests cn.filmflow.lab.DisplayOptionsTest
    if($TestDll){
        Invoke-BuildTool "$jdk\java.exe" -ea -cp $tests cn.filmflow.lab.LsfgResourcesTest $TestDll
    }
    Invoke-BuildTool "$jdk\java.exe" -ea -cp $tests cn.filmflow.lab.CadenceTest
    Invoke-BuildTool "$jdk\java.exe" -ea -cp $tests cn.filmflow.lab.FrameGuardTest
    Invoke-BuildTool "$jdk\java.exe" -ea -cp $tests cn.filmflow.lab.FramePacerTest
    Invoke-BuildTool "$jdk\java.exe" -ea -cp $tests cn.filmflow.lab.SessionLogTest $tests
    Invoke-BuildTool "$bt\aapt2.exe" compile --dir res -o "$build\res.zip"
    Invoke-BuildTool "$bt\aapt2.exe" link -I $android --manifest AndroidManifest.xml --java $build -A assets -o "$build\base.apk" "$build\res.zip"
    $source = (Get-ChildItem -Path 'src\*.java' -File).FullName
    Invoke-BuildTool "$jdk\javac.exe" --release 11 -encoding UTF-8 -cp $android -d $classes "$build\cn\filmflow\lab\R.java" @source
    Invoke-BuildTool "$jdk\jar.exe" cf "$build\app.jar" -C $classes .
    Invoke-BuildTool "$jdk\java.exe" -cp "$bt\lib\d8.jar" com.android.tools.r8.D8 --min-api 34 --lib $android --output $build "$build\app.jar"
    $out=Join-Path $build native
    Invoke-BuildTool "$CmakeBin\cmake.exe" -G Ninja -S "$root\native" -B $out "-DENG:PATH=$Engine" "-DCMAKE_MAKE_PROGRAM=$CmakeBin\ninja.exe" "-DCMAKE_TOOLCHAIN_FILE=$Ndk\build\cmake\android.toolchain.cmake" -DANDROID_ABI=arm64-v8a -DANDROID_PLATFORM=android-34 -DANDROID_STL=c++_static -DANDROID_SUPPORT_FLEXIBLE_PAGE_SIZES=ON -DCMAKE_BUILD_TYPE=Release
    Invoke-BuildTool "$CmakeBin\cmake.exe" --build $out --target filmflow31 --parallel 6
    $arm=Join-Path $build 'lib\arm64-v8a'
    New-Item -ItemType Directory -Force -Path $arm | Out-Null
    $bin=Join-Path $Ndk 'toolchains\llvm\prebuilt\windows-x86_64\bin'
    Invoke-BuildTool "$bin\llvm-strip.exe" --strip-unneeded "$out\libfilmflow31.so" -o "$arm\libfilmflow31.so"
    Invoke-BuildTool "$jdk\jar.exe" uf "$build\base.apk" -C $build classes.dex -C $build lib
    $unsigned=Join-Path $dist 'HanTianZhen-0.20.0-unsigned.apk'
    Invoke-BuildTool "$bt\zipalign.exe" '-f' 4 "$build\base.apk" $unsigned
    if(!$Keystore){Get-FileHash $unsigned;return}
    $apk=Join-Path $dist 'HanTianZhen-0.20.0-arm64-v8a.apk'
    $options=@()
    if($env:HTZ_STORE_PASS){$options=@('--ks-pass','env:HTZ_STORE_PASS')}
    Invoke-BuildTool "$jdk\java.exe" -jar "$bt\lib\apksigner.jar" sign --ks $Keystore @options --v4-signing-enabled false --out $apk $unsigned
    Invoke-BuildTool "$jdk\java.exe" -jar "$bt\lib\apksigner.jar" verify --verbose $apk
    Invoke-BuildTool "$bt\zipalign.exe" -c 4 $apk
    Get-FileHash -LiteralPath $apk
} finally { Pop-Location }
