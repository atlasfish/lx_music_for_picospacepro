<h1 align="center">LX Music XR for PICO Space Pro</h1>

<p align="center">
  在房间里挑一张唱片，坐上黄昏的电车听完它。
</p>

<p align="center">
  <a href="#第一次使用">第一次使用</a> ·
  <a href="#从源码构建">从源码构建</a> ·
  <a href="xr/README.md">开发指南</a> ·
  <a href="https://github.com/atlasfish/lx_music_for_picospacepro/issues">反馈问题</a> ·
  <a href="#开源协议与致谢">协议与致谢</a>
</p>

**这是在 [洛雪音乐移动版（LX Music Mobile）](https://github.com/lyswhut/lx-music-mobile) 基础上 Fork 并修改的非官方 XR 版本。** 感谢落雪无痕（lyswhut）和所有上游贡献者。我们从 [v1.9.4](https://github.com/lyswhut/lx-music-mobile/tree/c7ea485b7c4009fb708c043b4003269ddbe1b54f) 出发，保留 LX 的播放器、歌单和同步功能，为 PICO OS 6 加入空间窗口、黑胶唱机和三种沉浸场景。

![弧形木质唱片柜里陈列着两排专辑，下方的黑胶唱机正在播放《海岸慢车》](doc/images/xr/cabinet.png)

> **当前为开发预览版 1.9.4-xr.4 · Build 112**，面向 PICO Space Pro / PICO OS 6 / ARM64。安装后可在头显上独立运行。本文图片均为 PICO OS 6 模拟器截图，唱片柜使用独立演示曲库。普通版本随包提供三首试听曲。

## 第一次使用

1. 安装[从本仓库构建的预览 APK](#从源码构建)，打开「洛雪 XR」。阅读使用协议后，点「开始试听」就能离线播放《海岸慢车》。
2. 点「歌单」找自己的列表，或从「队列」查看接下来会播放的歌。进入「唱机」可按封面挑选专辑。
3. 想看窗外的风景就点「沉浸」。要和其他应用一起用，点播放条右侧的「极简」，再按需打开「歌词」。

| 初次打开 | 我的歌单 |
| --- | --- |
| ![试听区展示《海岸慢车》封面和三首离线试听曲](doc/images/xr/window.png) | ![左侧选择个人歌单，右侧查找和播放歌曲](doc/images/xr/playlists.png) |

## 一面可以伸手挑选的唱片柜

唱片少时用一层大封面。超过 7 张后，柜子沿弧面排成两层，**每柜最多 14 张**。左右箭头可以循环翻柜。相同艺人、相同专辑的曲目会收进一张封套，缺少专辑信息的歌曲单独摆放。没有封面时，唱片柜会根据曲目信息画一张专属封套。

| 拿近看，再决定听哪首 | 把唱机摆到顺手的位置 |
| --- | --- |
| ![拿近一张封套，在专辑的两首曲目之间选择](doc/images/xr/inspect.png) | ![摆放模式可以旋转唱机，微调朝向和仰角后锁定](doc/images/xr/position.png) |
| 点封面拿近看。用左右键在专辑内选曲，点播放、加入队列，或把封套拖到转盘上松手。只浏览不会打断当前音乐。 | 唱机默认锁定。点「调整摆放」后可移动、旋转和微调仰角。点「锁定」保存，点「取消」回到上一次保存的位置。 |

从「歌单」或「队列」进入唱机，会优先展示对应内容。也可以在柜顶切换到收藏或试听。浏览别的专辑时，转盘中心仍显示正在播放的唱片。

**立体专辑封面（实验功能）**　在空间主窗口右上角打开「设置」→「声音与场景」，找到标有「实验功能」的「立体专辑封面」开关。新装或从 Build 108、109 升级后的首次启动默认关闭。关闭时，聚焦的封面保持平面，隐藏「2D」「3D」「3D+」「PICO」，也不会创建立体网格、读写深度缓存或运行推理。已有缓存和档位会保留。

开启后，唱机沿用已保存的档位，没有记录时默认使用「3D+」，并记住之后选择的 2D、3D 或 3D+ 档位。单击有封面的专辑，封套拿近后才在头显本地估计深度。模型随 APK 打包，可离线运行。「3D+」会尝试分离主体和背景，左右轻移头部即可观察视差。轮廓不明确时，画面保持连续。点「3D」查看浅浮雕，或点「2D」取消处理、保持平面。陈列、翻页、拖动和转盘标签始终使用平面原图。

**PICO 档（真机实验）**　点选专辑后，点「PICO」尝试用头显自带视频播放器的内部接口生成左右眼图像。这个选择只对当前聚焦生效，方便与「3D+」对照。转换在独立进程中按需运行，同一张封面可复用最近一次的双目纹理，不向磁盘写入双目图片。若系统播放器缺失、接口不兼容或转换超时，界面会提示并尝试切回本地立体效果。Build 112 已在 PICO 系统播放器 6.4.0 上验证两张随包封面能返回不同的左右眼图像。实际观看效果和舒适度请以头显体验为准。

转换桥接代码改编自 [DepthFlix for PICO](https://github.com/nautymac/DepthFlix-for-PICO)（[MIT](android/app/src/main/assets/licenses/DepthFlix-MIT.txt)）。APK 不含 PICO 系统播放器的转换代码或模型。

同一张封面的两档立体效果共用深度缓存。Build 108 的浅浮雕缓存仍可读取，首次开启增强时会补算更细的深度图。缓存按图像内容区分，替换封面或清除应用缓存后自动更新。单图补色无法完整恢复遮挡处，遇到细线、密集文字或偏大的侧视角，可以切回「3D」或「2D」。

## 从椭圆小窗进入音乐现场

| 椭圆预览 | 黄昏电车 |
| --- | --- |
| ![透视房间中央的椭圆小窗里出现夕阳和车窗](doc/images/xr/portal.png) | ![夕阳照在海面上，车窗上方的点阵屏滚动显示歌词](doc/images/xr/train.png) |
| 每次入场或换景都按需加载，先确定视高，再从小窗向外展开。 | 看树影掠过车窗，听重拍带动水面碎光。抬头就能在车内点阵屏看歌词。 |
| **雨后晴空** | **超空间** |
| ![飞鸟掠过镜面浅水，歌词和涟漪浮在倒影上方](doc/images/xr/lake.png) | ![彩色光轨与波环围绕歌词向远处延伸](doc/images/xr/hyperspace.png) |
| 云影、飞鸟和水面倒影缓慢移动，低频在浅水上激起涟漪。 | 不同频段分别带动光轨、波形和星光，镜头保持稳定。 |

「音乐律动」有关闭、柔和、标准、强烈四档。环境混音和唱机空间音频可以分别开关。坐下或站起后，打开「视高」重新校准，也可按 5 厘米步进微调。三个场景分别记住调整值。

## 日夜主题与极简模式

| 日间 | 夜间 |
| --- | --- |
| ![日间主题使用浅色面板和深琥珀色播放键](doc/images/xr/day.png) | ![夜间主题下的同一首歌与同步歌词](doc/images/xr/night.png) |

极简横条保留上一首、播放或暂停、下一首、进度、音量和桌面歌词开关。点最右侧的展开按钮，可以回到原来的页面。

![日间极简播放条上方显示单行歌词](doc/images/xr/compact.png)

## 从源码构建

本仓库当前发布 XR 源码。预览构建使用公开的开发签名，仅供测试。**上游 Releases 提供的是手机版 APK**。XR 版不会自动下载安装手机版更新。

准备 Git、Node.js 22、JDK 17、Android SDK Platform 36、Build Tools 35.0.0、NDK 24.0.8215888 和 CMake 3.22.1，设置 `JAVA_HOME` 和 `ANDROID_HOME`。首次构建会下载并校验约 27 MB 的 [Depth Anything V2 Small 量化模型](xr/ASSETS.md)。Windows PowerShell 下执行以下命令。

```powershell
git clone https://github.com/atlasfish/lx_music_for_picospacepro.git
cd lx_music_for_picospacepro
npm ci
cd android
.\gradlew.bat :app:assemblePreview -PlxNdkVersion=24.0.8215888 --max-workers=2
```

macOS 和 Linux 将最后一行的 `.\gradlew.bat` 换成 `./gradlew`。APK 输出到 `android/app/build/outputs/apk/preview/`，包名为 `cn.toside.music.mobile.xr`。安装前请确认目标设备和签名。不同签名无法覆盖安装，卸载前请先备份歌单和设置。

[开发环境与代码入口](xr/README.md) · [回归清单](xr/REGRESSION.md) · [提交 XR 问题](https://github.com/atlasfish/lx_music_for_picospacepro/issues/new/choose)

实体头显上的徒手抓取、空间声像、长时间帧率与温升仍需实测。反馈时请附设备型号、系统版本、构建号与复现步骤，截图和日志中请遮盖私人信息。

## 开源协议与致谢

- **上游与修改**　感谢 [lyswhut/lx-music-mobile](https://github.com/lyswhut/lx-music-mobile) 的作者与贡献者。此 Fork 由 [atlasfish](https://github.com/atlasfish) 维护，与洛雪音乐和 PICO 官方均无隶属关系。改动范围见 [NOTICE](NOTICE)。
- **代码与使用条款**　沿用 [Apache License 2.0](LICENSE)，XR 新增代码使用同一许可。请同时阅读并遵守[上游补充协议原文](doc/UPSTREAM-TERMS.md)，其中说明了数据来源、版权、使用限制与非商业性质。
- **模型与素材**　唱臂和会车列车分别改编自 GRIP420、own.guest 的 CC BY 4.0 作品。天空与部分纹理来自 Poly Haven。完整来源、改动及试听曲与封面的使用说明见[素材署名](xr/ASSETS.md)和[随包声明](android/app/src/main/assets/licenses/NOTICE.md)。
- **音乐与服务**　请使用有权播放的音乐和音源，尊重版权、支持正版。项目不附带第三方在线音源脚本。同步可使用 [LX Music Sync Server](https://github.com/lyswhut/lx-music-sync-server)。
