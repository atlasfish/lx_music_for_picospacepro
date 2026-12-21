# LX Music XR

This third-party adaptation of [LX Music Mobile 1.9.4](https://github.com/lyswhut/lx-music-mobile/tree/c7ea485b7c4009fb708c043b4003269ddbe1b54f)
by 落雪无痕 and contributors adds a PICO OS 6 spatial interface, immersive scenes,
record player, audio processing and bundled listening samples. The upstream code
and modifications by [atlasfish](https://github.com/atlasfish/lx_music_for_picospacepro)
are distributed under the [Apache License, Version 2.0](Apache-2.0.txt).
The [upstream project terms](https://github.com/atlasfish/lx_music_for_picospacepro/blob/master/doc/UPSTREAM-TERMS.md)
are also available in the application.

## Scene models

The following models are licensed under [CC BY 4.0](https://creativecommons.org/licenses/by/4.0/).

- [MK2 1210 Turntable - Old](https://sketchfab.com/3d-models/mk2-1210-turntable-old-201817db6b0d45c29ead1b3b65b33b94)
  by [GRIP420](https://sketchfab.com/GRIP420). The tonearm, stylus and supports were extracted,
  split into moving and fixed parts, scaled, reoriented, recolored and relit.
- [国鉄キハ32形気動車 KIHA 32 Diesel](https://sketchfab.com/3d-models/32-kiha-32-diesel-95c5d6515ff04092987d698ab2c8442a)
  by [own.guest](https://sketchfab.com/own.guest). The passing train retains the original
  geometry and base textures with baked sunset lighting in place of reflective materials.

## Skies and surfaces

[Poly Haven](https://polyhaven.com/license) assets under [CC0 1.0](https://creativecommons.org/publicdomain/zero/1.0/).

- [The Sky Is On Fire](https://polyhaven.com/a/the_sky_is_on_fire) by Greg Zaal.
- [Kloofendal 48d Partly Cloudy (Pure Sky)](https://polyhaven.com/a/kloofendal_48d_partly_cloudy_puresky) by Greg Zaal and Jarod Guest.
- [Poly Wool Herringbone](https://polyhaven.com/a/poly_wool_herringbone) by colormass and Rico Cilliers.
- [White Maple Veneer](https://polyhaven.com/a/white_maple_veneer) by Jenelle van Heerden.

The three listening tracks were synthesized for this preview. The generated covers
have no separate open license declaration. The third-party asset licenses above
apply to their respective assets only.

## Album-cover depth estimation

- [ONNX Runtime for Android 1.24.3](https://github.com/microsoft/onnxruntime/releases/tag/v1.24.3)
  (`com.microsoft.onnxruntime:onnxruntime-android:1.24.3`) by Microsoft Corporation runs
  depth inference on the device. See the [MIT license](ONNX-Runtime-LICENSE.txt) and
  [third-party notices](ONNX-Runtime-ThirdPartyNotices.txt).
- [Depth Anything V2 Small](https://github.com/DepthAnything/Depth-Anything-V2) by Lihe Yang
  and coauthors is licensed under the [Apache License, Version 2.0](Apache-2.0.txt).
  The [quantized ONNX export](https://huggingface.co/onnx-community/depth-anything-v2-small/tree/4472b7362082ad9968fee890ca0f1e5aca36b93d/onnx)
  (`model_quantized.onnx`) from ONNX Community estimates relative depth for album-cover
  relief.
- The experimental PICO cover bridge adapts PicoConverter.kt from
  [DepthFlix for PICO](https://github.com/nautymac/DepthFlix-for-PICO/tree/1832a3e3ff70d2b4171bba842f05732e35774e3b)
  by nautymac ([MIT](DepthFlix-MIT.txt)). No system player code or weights are bundled.
