# LX Music XR 素材来源与署名

除构建时生成的封面深度模型外，下列素材路径相对于 `android/app/src/main/assets/`。本清单涵盖 XR 场景所用的外部模型、天空、车厢纹理和随包试听素材。用户导入的音乐与在线内容另行授权。

## Sketchfab 模型

两份原始 GLB 的 `asset.extras` 均标明 [Creative Commons Attribution 4.0 International（CC BY 4.0）](https://creativecommons.org/licenses/by/4.0/)。分发时请随作品保留作者、原作链接、许可链接和修改说明。

| 随包文件 | 原作及作者 | 使用与改动 |
| --- | --- | --- |
| `space/mk2_arm.glb`、`space/mk2_pivot.glb` | [MK2 1210 Turntable - Old](https://sketchfab.com/3d-models/mk2-1210-turntable-old-201817db6b0d45c29ead1b3b65b33b94)，[GRIP420](https://sketchfab.com/GRIP420) | [adapt_tonearm.py](tools/adapt_tonearm.py) 提取唱臂、唱针和支架等部件，拆分活动件和固定件，调整尺寸、支点与角度，重新着色并烘焙光照。 |
| `space/kiha32.glb` | [国鉄キハ32形気動車 KIHA 32 Diesel](https://sketchfab.com/3d-models/32-kiha-32-diesel-95c5d6515ff04092987d698ab2c8442a)，[own.guest](https://sketchfab.com/own.guest) | [adapt_passing.py](tools/adapt_passing.py) 保留源几何、坐标变换与两份基础贴图，用逐顶点烘焙的晚霞光照替代清漆和金属反射材质。会车时只移动父节点。 |

构建 APK 已可直接使用仓库内的派生模型。如需重新处理原作，可从上表的原作页面获取，再用以下 SHA-256 核对输入。

| 原始文件 | SHA-256 |
| --- | --- |
| `201817.glb`（唱机） | `544c6deb2d5c9713b757a103aa43bcc9413bad6d13203e22e0ecd1551e12f824` |
| `95c5d6.glb`（列车） | `ab42e2722910f551167d781d2f661349231fd696f98b1b9a1e60cc526d0899c9` |

## Poly Haven 天空与车厢纹理

以下四项素材按 [Poly Haven 素材许可](https://polyhaven.com/license) 采用 [CC0 1.0](https://creativecommons.org/publicdomain/zero/1.0/)。表中标注原作页面列出的作者和分工。

| 随包文件 | 素材 | 作者及分工 |
| --- | --- | --- |
| `space/sunset.jpg` | [The Sky Is On Fire](https://polyhaven.com/a/the_sky_is_on_fire) | Greg Zaal（HDRI）。本项目未使用单独的背景照片。 |
| `space/blue.jpg` | [Kloofendal 48d Partly Cloudy (Pure Sky)](https://polyhaven.com/a/kloofendal_48d_partly_cloudy_puresky) | Greg Zaal（原作）、Jarod Guest（天空编辑） |
| `space/seat.glb`、`space/seat.rail` 内嵌纹理 | [Poly Wool Herringbone](https://polyhaven.com/a/poly_wool_herringbone) | colormass（摄影）、Rico Cilliers（处理） |
| `space/maple.glb`、`space/maple.rail` 内嵌纹理 | [White Maple Veneer](https://polyhaven.com/a/white_maple_veneer) | Jenelle van Heerden |

[bake_skies.py](tools/bake_skies.py) 校验两份 4K HDRI 的 SHA-256，调节曝光和色调并渲染成 4096 × 2048 JPEG。[domes.py](tools/domes.py) 将成品复制到资源目录。两张随包图片均与本机烘焙输出一致。[interior.py](tools/interior.py) 校验座椅与木饰面的原始 JPEG，设置纹理坐标和顶点颜色。两份原图均可在各自的 GLB 和 RAIL 中逐字节找到。

## 自制场景与唱机

[deck.py](tools/deck.py) 生成唱机底座和唱盘。[CabinetFrame.kt](../android/app/src/main/java/cn/toside/music/mobile/xr/CabinetFrame.kt) 在运行时生成弧形柜体。没有封面时，[SleeveArt.kt](../android/app/src/main/java/cn/toside/music/mobile/xr/SleeveArt.kt) 根据专辑或曲目绘制封套。

[carriage.py](tools/carriage.py)、[interior.py](tools/interior.py) 与 [sunlight.py](tools/sunlight.py) 生成车厢、木地板、座椅、灯光查找表和轨边投影。[coast.py](tools/coast.py) 可以单独重建沿海村落、山脊、架线、路基和钢轨。执行 `python xr/tools/coast.py` 即可。

[lightscapes.py](tools/lightscapes.py) 生成湖岸、光轨、星点和波环。[domes.py](tools/domes.py) 生成超空间天球。飞鸟和水波改由运行时网格生成，旧版静态鸟和独立水圈已移除。

## 封面深度模型

模型采用 Lihe Yang 等人发布的 [Depth Anything V2 Small](https://github.com/DepthAnything/Depth-Anything-V2#license) 和 [ONNX Community 的量化导出](https://huggingface.co/onnx-community/depth-anything-v2-small/tree/4472b7362082ad9968fee890ca0f1e5aca36b93d/onnx)。Small 权重采用 [Apache 2.0](../LICENSE)，其他规模权重的许可请查看上游。原始量化文件随构建复制到 APK 内的 `assets/depth/cover-small-int8.onnx`，SHA-256 为 `fcf51f1b230362b28690bb9d1809bf0431f29cad20534e3f589bd7285547f20d`。

[ONNX Runtime Android 1.24.3](https://github.com/microsoft/onnxruntime/releases/tag/v1.24.3) 由 Microsoft 提供。随包保留 [MIT 许可](../android/app/src/main/assets/licenses/ONNX-Runtime-LICENSE.txt)及[第三方声明](../android/app/src/main/assets/licenses/ONNX-Runtime-ThirdPartyNotices.txt)。设备上处理的用户封面仍归各自权利人所有。

## 离线试听

[render_music.py](tools/render_music.py) 用代码合成三首器乐试听曲 `listening/coast.ogg`、`listening/egret.ogg` 和 `listening/orbit.ogg`。曲目与歌词见 [audition.ts](../src/xr/audition.ts)。《无名轨道》无随包封面和歌词。

《海岸慢车》和《白鹭过境》的封面为本项目通过 Codex 生成的试听配图，随项目提供，没有单独声明 CC0 或 CC BY 许可。应用截图中的唱片柜使用随包封面、天空图和程序绘制的封套。上游主题、字体、图标及 SDK 各自保留原许可。

| 封面 | SHA-256 |
| --- | --- |
| 《海岸慢车》`listening/coast.png` | `3a5f33c7604cf8f6fadef10614c62b0a84f5c090587bbd97578e755c232ef799` |
| 《白鹭过境》`listening/egret.png` | `9c09672100c568b51999dbfb951ad5d67d54d926c6add65f62698119ac486204` |
