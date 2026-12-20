# LX Music XR 回归清单

本清单覆盖开发预览版 1.9.4-xr.4 · Build 110。用独立测试设备或沙箱，以随包试听和临时歌单测试播放、导入、删除及同步。在线复测使用获授权的音源。记录 APK 的 SHA-256、Git 提交、设备型号、系统版本，以及每项操作和结果。

## 仓库内检查

按 [开发指南](README.md) 安装依赖并构建。以下命令从仓库根目录运行。APK 检查从 Gradle 输出元数据读取文件名。

~~~powershell
$previewDir = 'android/app/build/outputs/apk/preview'
$metadata = Get-Content "$previewDir/output-metadata.json" -Raw | ConvertFrom-Json
$apk = Join-Path $previewDir $metadata.elements[0].outputFile
python -B xr/tests/apk_check.py --require-depth $apk
python -B xr/tests/check_cabin.py $apk
python -B xr/tests/check_route.py $apk

npm install --ignore-scripts --no-save --prefix xr/build/panel-tests react@18.2.0 react-test-renderer@18.2.0
node --test xr/tests/compact-lyrics-check.cjs xr/tests/playlist-browser-check.cjs xr/tests/queue-check.cjs xr/tests/panel-check.cjs xr/tests/player-options-check.cjs xr/tests/word-timing-check.cjs
node xr/tests/roomAppearance.cjs
python -B -m unittest discover -s xr/tests -p test_apk_check.py
python -B -m unittest discover -s xr/tests -p test_height_entry.py

$gradleCache = $env:GRADLE_USER_HOME
if (!$gradleCache) { $gradleCache = Join-Path $env:USERPROFILE '.gradle' }
& ./xr/tests/Test-Motion.ps1 -JavaHome $env:JAVA_HOME -GradleHome $gradleCache
& ./xr/tests/Test-Rhythm.ps1 -JavaHome $env:JAVA_HOME
~~~

[Test-Motion.ps1](tests/Test-Motion.ps1) 使用 Gradle 构建已经下载的 Kotlin 编译器，运行 [DeckPlacementTest.kt](tests/DeckPlacementTest.kt)、[DeckPoseTest.kt](tests/DeckPoseTest.kt)、[DeckMotionTest.kt](tests/DeckMotionTest.kt) 等测试。它们覆盖锁定、编辑所有权、旋转轴、放置保存与恢复、落盘和避碰。[Test-Rhythm.ps1](tests/Test-Rhythm.ps1) 验证音频和场景计算，PATH 中有 FFmpeg 时还会检查随包音频。

## 立体专辑封面（实验功能）

运行 Test-Motion.ps1。它包含 [DepthReliefTest.kt](tests/DepthReliefTest.kt) 的高度方向与裁尾、[DepthCutTest.kt](tests/DepthCutTest.kt) 的轮廓和细线、[CoverLayersTest.kt](tests/CoverLayersTest.kt) 的补色与层间距、[CoverSpaceTest.kt](tests/CoverSpaceTest.kt) 的窗口和抓取范围，以及 [ReliefCacheTest.kt](tests/ReliefCacheTest.kt) 的旧版升级、读写和淘汰。使用 [DepthEngineTest.kt](tests/DepthEngineTest.kt) 和相同版本的桌面 ONNX Runtime 可单独测量推理与网格生成耗时。

- [ ] 全新安装后，从空间主窗口右上角进入「设置」→「声音与场景」，确认「立体专辑封面」标有「实验功能」，且开关默认关闭。点选有图专辑，确认聚焦封面为平面，底栏没有「2D」「3D」「3D+」。结合日志和缓存目录检查没有创建立体网格、读写深度缓存或执行推理。
- [ ] 开启功能，确认未保存过档位时默认使用「3D+」。断网并使用随包封面检查模型可离线运行。打开唱机、翻柜和直接拖动，确认陈列和唱片中心维持平面。点选有图专辑后，先显示原图，再仅为焦点封面生成起伏。等待时点「2D」应取消处理，后续专辑保持平面。
- [ ] 选择「3D」并生成缓存，重启应用后确认开关仍开启、档位仍为「3D」。关闭开关并再次重启，确认开关仍关闭，聚焦保持平面且不显示档位，原有缓存仍在。重新开启后确认恢复「3D」，并能复用已有缓存。
- [ ] 分别在 Build 108 和 109 保存档位并生成深度缓存，以相同应用 ID 和签名保留数据升级到 Build 110。首次启动确认开关关闭，聚焦保持平面，不读写或清除旧缓存。开启后确认恢复各自保存的档位并可复用对应缓存。
- [ ] 轻微左右侧移，确认近景与远景有视差，图片方向、边缘、抓取和播放不变。对比「3D+」「3D」「2D」，核对下次开窗记住选择。观察白鹭的喙、腿、羽尖及列车窗框，检查是否拉伸、重影或裁切。
- [ ] Build 108 旧缓存用「3D」无需推理。切至「3D+」时应只有一次 `source=upgrade`，随后两档共用结果。新封面在计算中切换 3D 与 3D+ 不应重复启动模型。
- [ ] 切到同一专辑另一首歌，观察封套不重复处理。放回、快速切换、换页和关闭窗口时不应闪现上一张的深度图。
- [ ] 同图在窗口内再次点开，Lab 日志应出现 `cover depth source=memory`。关闭重开或重启进程后应出现 `source=disk`。未命中缓存时才出现 `source=model`。检查 `cover texture` 在后台执行、`split` 与素材相符，核查 `uploadUs` 和主线程掉帧。
- [ ] 换图使原缓存失效。无封面时使用程序生成的平面封套。缓存不可写、损坏、第三方图片失效时，仍可浏览和播放。

## 唱片柜与唱机

运行 `./xr/tests/Build-CatalogLab.ps1 -Cabinet` 可生成独立、无网络权限的演示包。它向唱片柜提供 17 张虚构专辑，共 18 首曲目，只用于检查排版、选择和翻页。播放测试请切到「试听」使用真实的随包曲目。[演示曲库](tests/cabinet-fixture.js) · [唱片柜测试](tests/CabinetTest.kt)

- [ ] 检查首柜 14 张、末柜 3 张和首尾循环。切换到队列和试听后，确认没有上一柜的错图、空位误触或播放中断。
- [ ] 点按首张专辑，左右切换同专辑的两首曲目，核对歌名及序号。放回后确认播放进度正常，当前转盘中心图案与正在播放的曲目一致。
- [ ] 检查 1、7、8、14、15 张的布局。分别从上下两层的左右边缘取片，确认抽出、检视、落盘、取消和归位时没有穿过柜框。

- [ ] 首次打开和重开时确认唱机已锁定。对底座捏合拖动，姿态保持。点按封套可近看，抓起封套时原曲继续播放。
- [ ] 在「调整摆放」中移动唱机，松手后预览停在新位置。测试水平旋转、俯仰和按钮微调，检查唱臂、转盘和落盘引导随姿态更新。分别在最大俯仰、靠近两侧和靠近封套架时观察穿插。
- [ ] 拖动中断开跟踪，确认本次抓取回到起点，之前已预览的改动仍保留。尝试用第二只手抓取，确认当前手势保持控制权。
- [ ] 点取消或退出唱机，重新打开后回到上次锁定姿态。点「锁定」保存另一组位置和角度，关闭重开并重启应用，确认两者一同恢复。验证归位后取消和归位后锁定的结果。
- [ ] 用保留数据的旧版安装验证升级。旧版保存的平移恢复，默认水平角 0°、俯仰 27°。测试包需要使用相同应用 ID 和签名。
- [ ] 在默认和旋转后的姿态各测试一次失跟、离开转盘松手和正确落盘。观察曲目与队列，确认只有有效落盘才触发一次播放。移动已锁定位置后左右试听，再关闭空间音频检查立体声恢复。

## 设备功能

| 范围 | 操作与预期结果 |
| --- | --- |
| 首启与外部入口 | 检查使用协议、拒绝与重新进入、通知权限、系统返回和键盘。用测试媒体、歌单备份和有效 lxmusic 链接验证 Android 入口及错误提示。 |
| 歌单与发现 | 搜索和筛选个人歌单，切换「听歌」「歌单」，从「管理」进入当前列表。确认只有选曲或明确的队列操作才改变播放。用临时歌单检查增删、重命名、排序、局部导入和重复条目。验证在线搜索、榜单、歌单详情和评论。 |
| 播放与歌词 | 用三首随包曲验证播放、暂停、上下一首、顺序、队列、进度拖动及冷启动恢复。检查逐字歌词、歌词偏移和无歌词曲目的回退。切换主题和窗口尺寸后核对曲目、队列、进度以及歌词滚动。 |
| 窗口与设置 | 检查日夜主题，重启后核对字号和语言。验证极简横条和桌面歌词开关联动。单独检查 Android 悬浮窗授权、转到其他应用后歌词追上进度，以及返回原窗口。 |
| 本地文件和同步 | 导入获授权的本地音频和同名 LRC，核对元数据、外置歌词和权限。用两个隔离安装与同一个测试同步服务验证增量、冲突选择、断连恢复及重启。 |
| 三种沉浸场景 | 分别首次进入黄昏电车、雨后晴空和超空间，并执行六种有向切换。检查播放进度连续、椭圆预览前完成视高定位、稳定后保持原位、各景微调独立保存。切换中按系统返回或 Home，再回到应用，检查原场景、选择和播放状态。 |
| 空间音频与场景混音 | 用同一乐段比较三景的关闭、柔和、标准和强烈四档。交叉切换环境混音与唱机空间音频，确认各自控制对应声道或声场，暂停或切歌时检查节拍响应。 |

有可用的 Lab 日志时，用 [check_height_entry.py](tests/check_height_entry.py) 检查视高事件。先记录入场、换景、手动调整与返回的完整日志，再执行 `python -B xr/tests/check_height_entry.py 日志路径 --require-all`。转场复核可比较开窗和就绪记录，并确认退出后场景数回到零。

## 仍需真机验收

Build 105 在 PICO OS 6 模拟器中验证了双层柜、首尾翻页、专辑内选曲、旋转和锁定、重开后恢复角度、试听落盘和播放中换柜。[唱片柜](../doc/images/xr/cabinet.png) · [选曲](../doc/images/xr/inspect.png) · [摆放](../doc/images/xr/position.png)

实际捏合、失跟、多手输入、近距离遮挡、空间声像和多应用失焦仍需在 PICO Space Pro 上验证。头显端获授权的在线播放、系统悬浮窗授权也需要独立实测。

以交付画质连续运行至少 20 分钟，覆盖浏览、抓放、唱机移动和旋转、三景切换，以及播放与同步并发。记录刷新率、CPU/GPU 帧时间 P50/P95/P99、超过单帧预算的帧数、连续掉帧、重投影和热稳定性，单列首尾五分钟。模拟器应用更新日志只提供应用侧计时，头显提交率和 GPU 帧时由真机采集。
