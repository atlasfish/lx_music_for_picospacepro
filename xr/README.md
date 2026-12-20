# LX Music XR 开发指南

LX Music XR 开发预览版 1.9.4-xr.4 · Build 110 基于 LX Music Mobile 1.9.4，接入 PICO Spatial SDK 6.3.4。LX 继续维护播放、歌单、收藏、同步和设置，PICO 原生界面负责透视窗口、极简播放器、唱机和沉浸场景。随包提供三首离线试听曲，在线播放需用户配置有权使用的音源。[上游源码](https://github.com/lyswhut/lx-music-mobile/tree/c7ea485b7c4009fb708c043b4003269ddbe1b54f)

源码依照 Apache License 2.0 分发。模型、纹理与试听素材的来源和使用条件列于素材署名，APK 内也附有许可说明。[源码协议](../LICENSE) · [素材署名](ASSETS.md) · [随包许可说明](../android/app/src/main/assets/licenses/NOTICE.md)

## 从源码构建预览包

使用 Node.js 22.14.0、JDK 17，以及 Android SDK Platform 36、Build Tools 35.0.0、NDK 24.0.8215888 和 CMake 3.22.1。设置 `JAVA_HOME` 和 `ANDROID_HOME`，并将 Android SDK 的 `platform-tools` 加入 PATH。以下命令从干净检出的仓库根目录运行。

~~~powershell
npm ci
Push-Location android
try {
    .\gradlew.bat :app:assemblePreview -PlxNdkVersion=24.0.8215888 --max-workers=2
} finally {
    Pop-Location
}
~~~

npm ci 会通过 postinstall 执行依赖补丁，适配锁定版本的 Android 构建、TrackPlayer 和 React Native 导航。`preview` 使用开发签名，内置 JavaScript bundle，可独立运行。包名为 `cn.toside.music.mobile.xr`，当前发布目标为 `arm64-v8a`。输出目录为 `android/app/build/outputs/apk/preview`，具体 APK 文件名可查该目录的 `output-metadata.json`。[npm 配置](../package.json) · [依赖补丁](patch-dependencies.cjs)

安装前用 `adb devices` 确认目标设备，再执行 `adb -s SERIAL install -r APK路径`。SDK 与构建变体配置见 [Android 项目](../android/build.gradle) 和 [应用 Gradle 配置](../android/app/build.gradle)。

Windows 上还可以从仓库根目录运行 `./xr/tools/Build-Player.ps1 -Variant preview -Workers 1 -Output ./xr/build/packages`，脚本会检查包名、架构、签名和资源，并写出 APK 和 SHA-256 校验文件。依赖已缓存时可以加 `-Offline`。打包日志保存在 `xr/build/logs/`。使用 PowerShell 7。

正式分发请自行管理私有签名。上游调试密钥已公开，任何人都可以产生相同的开发签名。`lab` 和 `catalog` 使用各自的包名与测试入口，只用于隔离验证。

## 代码入口

| 功能 | 源码 |
| --- | --- |
| 空间入口、透视主窗和播放状态 | [SpatialEntry.kt](../android/app/src/main/java/cn/toside/music/mobile/xr/SpatialEntry.kt) · [ListeningRoom.kt](../android/app/src/main/java/cn/toside/music/mobile/xr/ListeningRoom.kt) |
| RN 与空间界面之间的曲目、队列、歌词和操作 | [useListeningRoom.ts](../src/xr/useListeningRoom.ts) · [ListeningBridge.kt](../android/app/src/main/java/cn/toside/music/mobile/xr/ListeningBridge.kt) · [wordTiming.ts](../src/xr/wordTiming.ts) |
| 极简播放器、歌词和进度条 | [CompactPlayer.kt](../android/app/src/main/java/cn/toside/music/mobile/xr/CompactPlayer.kt) · [VerseText.kt](../android/app/src/main/java/cn/toside/music/mobile/xr/VerseText.kt) · [ScrubberTrack.kt](../android/app/src/main/java/cn/toside/music/mobile/xr/ScrubberTrack.kt) |
| 唱机交互、姿态限制与放置存储 | [Turntable.kt](../android/app/src/main/java/cn/toside/music/mobile/xr/Turntable.kt) · [DeckMotion.kt](../android/app/src/main/java/cn/toside/music/mobile/xr/DeckMotion.kt) · [DeckPose.kt](../android/app/src/main/java/cn/toside/music/mobile/xr/DeckPose.kt) |
| 沉浸切换、椭圆预览与视高 | [Panorama.kt](../android/app/src/main/java/cn/toside/music/mobile/xr/Panorama.kt) · [PortalArrival.kt](../android/app/src/main/java/cn/toside/music/mobile/xr/PortalArrival.kt) · [StageEye.kt](../android/app/src/main/java/cn/toside/music/mobile/xr/StageEye.kt) · [StageHeight.kt](../android/app/src/main/java/cn/toside/music/mobile/xr/StageHeight.kt) |
| 主题、空间设置和场景音频 | [共享色表](../android/app/src/main/assets/room-colors.json) · [空间设置](../src/screens/Home/Views/Setting/SpatialSettings.tsx) · [音频处理](audio/cn/toside/xr/audio) · [节拍响应](../android/app/src/main/java/cn/toside/music/mobile/xr/RhythmDrive.java) |

## 唱片柜与唱机摆放

[Cabinet.kt](../android/app/src/main/java/cn/toside/music/mobile/xr/Cabinet.kt) 按艺人和专辑归组，保留每首歌的来源与队列位置。每页至多 14 张封套，超过 7 张自动分两层。翻页复用唱机、手势目标和材质。封面加载最多并发 3 个请求，迟到结果随旧页取消。转盘中心的标签单独跟随当前播放曲目。

[CabinetFrame.kt](../android/app/src/main/java/cn/toside/music/mobile/xr/CabinetFrame.kt) 生成弧形框架和托架。[SleeveArt.kt](../android/app/src/main/java/cn/toside/music/mobile/xr/SleeveArt.kt) 绘制缺图时的封套。检视时先将封套从槽位向前抽出，再移动和放大。上层与两端均可直接抓取。近看状态的左右键切换本张专辑的曲目，点播放或落盘才会切歌。

进入唱机时位置已锁定，仍可拿起封套检视或放到转盘播放。点「调整摆放」可移动唱机、水平旋转和调整俯仰。松手可预览位置和角度，点「锁定」后保存。取消调整会回到上次锁定的姿态，归位后也要锁定才会保存。旋转时唱臂、转盘与落盘判定跟随唱机，俯仰限于 0°–40°。保存值相对于播放器空间窗，旧版的有效平移位置会以默认角度载入。

### 立体专辑封面（实验功能）

「立体专辑封面」开关位于空间主窗口右上角的「设置」→「声音与场景」，旁边标有「实验功能」。新装和从 Build 108、109 升级后默认关闭。关闭时聚焦只显示平面封面，隐藏「2D」「3D」「3D+」，跳过立体网格创建、深度缓存读写和推理，保留已有的缓存与档位。

开启后，[Turntable.kt](../android/app/src/main/java/cn/toside/music/mobile/xr/Turntable.kt) 只在单击有图专辑、拿近动画结束后请求深度。陈列、翻柜、手势拖动和播放不触发推理。选片时底栏显示「2D」「3D」「3D+」，沿用本机保存的档位，没有记录时默认使用「3D+」。准备期间显示原图，可点「2D」取消。换片、拖动和暂停时取消旧请求并恢复平面。

[CoverDepth.kt](../android/app/src/main/java/cn/toside/music/mobile/xr/CoverDepth.kt) 在后台串行处理 Coil 解码后的封面。[DepthEngine.kt](../android/app/src/main/java/cn/toside/music/mobile/xr/DepthEngine.kt) 使用 252 × 252 RGB 输入和 ONNX Runtime CPU。一次推理经 [DepthRelief.kt](../android/app/src/main/java/cn/toside/music/mobile/xr/DepthRelief.kt) 同时生成原始浅浮雕和保留轮廓的相对逆深度。切换档位不重复运行模型。会话闲置 12 秒或窗口暂停后释放。深度计算不上传图片，原有在线图片仍由各音源加载。

按缩小后的像素指纹查找最近 80 份内存结果，然后读取应用私有的[深度缓存](../android/app/src/main/java/cn/toside/music/mobile/xr/ReliefCache.kt)。只有最近一张匹配的原始位图可复用已生成的彩色图层。`lx-cover-depth/v2` 每条 18,285 字节，包含版本、CRC32、49 × 49 浅浮雕和 126 × 126 深度值。磁盘不保存彩色图层、歌名或来源。与只读的旧 v1 缓存合计保留 256 份。命中 v1 时，3D 直接复用，首次选择 3D+ 时才补算较细的深度图。成功写入 v2 后再移除对应旧条目。更改模型、预处理或缓存内容时需更新格式版本。

- **3D** 沿用 Build 108 的 49 × 49 网格，拿近后的最大起伏约 5.9 毫米，展开时间 220 毫秒。
- **3D+** 用 [DepthCut.kt](../android/app/src/main/java/cn/toside/music/mobile/xr/DepthCut.kt) 检查相对深度突变与连通轮廓。[CoverMatte.kt](../android/app/src/main/java/cn/toside/music/mobile/xr/CoverMatte.kt) 结合原图色差修细边，在主体背后由相邻色逐级补色并生成接触阴影。[CoverLayers.kt](../android/app/src/main/java/cn/toside/music/mobile/xr/CoverLayers.kt) 生成两个独立的 64 × 64 网格。信号不足时使用一个连续曲面。单图无法恢复完全被遮住的背景，发丝、半透明物体、文字与大角度侧视可能出现误差。
- **空间与渲染** [CoverSpace.kt](../android/app/src/main/java/cn/toside/music/mobile/xr/CoverSpace.kt) 根据窗口余量限制局部高度并调整抓取盒。增强档默认摆放时上限约 31.2 毫米，展开时间 320 毫秒。[CoverReliefFace.kt](../android/app/src/main/java/cn/toside/music/mobile/xr/CoverReliefFace.kt) 管理立体封面节点。新纹理在后台准备，场景更新只提交焦点网格并切换可见性。双眼与侧移视差由空间运行时投影，不持续重算模型。

[模型构建脚本](../android/app/cover-depth.gradle) 将校验通过的权重以未压缩形式打包，便于运行时按需映射。使用 Gradle 的 `--offline` 时，需要先缓存构建工具和其他依赖。可提前将[固定版本的权重](https://huggingface.co/onnx-community/depth-anything-v2-small/resolve/4472b7362082ad9968fee890ca0f1e5aca36b93d/onnx/model_quantized.onnx) 保存为 `xr/build/depth/model_quantized.onnx`。运行库来自 Maven Central 的 `com.microsoft.onnxruntime:onnxruntime-android:1.24.3`，也可将官方 AAR 放在 `xr/build/depth/onnxruntime-android-1.24.3.aar` 供离线构建校验使用。

## 空间窗口与沉浸场景

- 「听歌」和「歌单」共用当前浏览选择。歌单页左侧按名称或来源筛选歌单，右侧按歌曲、歌手和专辑查找。播放条可切换到 856 × 180 dp 的极简播放器。它与完整窗口共用播放进度和队列。极简歌词在「全部设置 → 桌面歌词」中同步，Android 悬浮歌词有独立授权开关。
- 黄昏电车、雨后晴空和超空间按需载入。换景先借助轻量背景交接，再卸载旧景和载入目标。椭圆预览展开成功后保存场景偏好。失败后可重试、另选场景或返回透视窗口。
- 进入或切换沉浸场景时，在开窗前取稳定视高并应用该场景的已保存微调。「视高」每步 5 厘米，范围 ±60 厘米。「归零」清除微调，「重新校准」按当前坐姿或站姿重新取高。稳定播放时仍可正常探身、侧移和转头。
- 唱机空间音频、环境混音和音乐律动独立控制。调整环境混音时，节拍仍从播放的音乐中提取。

本地检查、设备操作与待验证项见 [回归清单](REGRESSION.md)。
