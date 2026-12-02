# 二维码助手 · Android 版

Power By 南海电子物证

基于 [Umi-OCR](https://github.com/hiroi-sora/Umi-OCR) v2.1.5 的移动端离线 OCR 应用。
界面用 Kotlin + Jetpack Compose 重写，推理用 ONNX Runtime 直接加载 Umi-OCR 自带的 PP-OCR 模型，
排版解析算法从 `py_src/ocr/tbpu/` 移植为 Kotlin。**全部推理在本机完成，无任何网络请求。**

## 安装哪一个

| 文件 | 大小 | 适用 |
|---|---|---|
| `dist/QRHelper-1.2.1-universal.apk` | 57 MB | 通用包，arm64 + armeabi-v7a，任何 Android 手机都能装（推荐） |
| `dist/QRHelper-1.2.1-arm64.apk` | 41 MB | 纯 64 位精简包，2018 年后的手机选这个 |

要求 Android 7.0 (API 24) 及以上。

## 为什么不是直接打包

Umi-OCR 是 Windows 桌面应用，原样打包成 APK 走不通，有三处硬障碍：

1. **PySide2 (Qt5) 没有 Android wheel**，启动器 PyStand 是 Windows PE 文件
2. **OCR 引擎不是库而是独立进程**（`RapidOCR-json.exe` 16.8 MB，通过 stdin/stdout 交换 JSON），Android 禁止 fork 可执行文件
3. `platform/win32` 的截图 API、pynput 全局热键、系统托盘在 Android 上没有对应物

但有三份资产可以直接复用，所以重写是可行的：

- **模型是标准 ONNX**（`ch_PP-OCRv4_det` / `cls` / `rec_ch_PP-OCRv4`），ONNX Runtime 能直接加载，不需要 Paddle 框架
- **`ocr/tbpu/` 999 行纯 Python，零 Qt 依赖** —— 多栏切分、段落合并、语种连接符是 Umi-OCR 的核心价值
- 输出格式规则

## 架构

工程分两个模块：

- `shared/` —— Kotlin Multiplatform，放与平台无关的算法：排版解析（`Tbpu`）、
  几何与采样（`Geometry`：连通域、凸包、最小外接矩形、透视变换、双线性/三次插值）、
  推理流程（`OcrCore`：预处理参数、检测后处理、CTC 解码）
- `app/` —— Android 外壳，只负责读图成 RGB 字节、调 ONNX Runtime 前向、Compose 界面

这样划分的好处是 iOS 版可以直接复用 `shared/`，两端对同一张图给出逐字节相同的文本。
`shared/src/iosMain` 里另有一层 `OcrBridge`，负责 NSData 与 Kotlin 数组的零拷贝转换。

**OpenCV 已移除。** 原有的 `findContours` / `minAreaRect` / `warpPerspective` 被
`Geometry` 里的纯 Kotlin 实现替代，在同一张测试图上与 OpenCV 版逐框比对，四点偏差为 0，
最终排版文本 748 字符完全一致。代价是少了 39 MB 依赖，识别速度还快了约 2.4 倍
（省掉了 Bitmap→Mat 的转换）。

## 架构

```
UI (Compose)          RecognizeScreen / BatchScreen / QrScreen / HistoryScreen
                         │
引擎流水线 (OcrEngine)   检测 det → 方向分类 cls → 识别 rec → 解码
                         │
后处理 (Tbpu)          行预处理 → 分行 → 自然段分析 / 多栏切分 → 拼接
```

### 推理参数（与 Umi-OCR 内置 RapidOCR 插件一致）

| 阶段 | 参数 |
|---|---|
| 检测 | `thresh=0.3` `box_thresh=0.5` `unclip_ratio=1.6` 最长边上限 1600，边长对齐 32 |
| 分类 | 输入 3×48×192，`score>0.9` 时旋转 180° |
| 识别 | 高 48，宽按比例，归一化 `(x/127.5)-1`，CTC 贪心解码 |
| 字典 | `dict_chinese.txt` 6623 字 + 空格，`chars.size + 1 == C` |

预处理用 RGB + ImageNet 均值方差，与 RapidOCR 的实现对齐（PaddleOCR 原生是 BGR，这里跟随 RapidOCR）。

### 排版解析移植对照

| Kotlin | Python 原版 |
|---|---|
| `Tbpu.preprocess()` | `parser_tools/line_preprocessing.py` |
| `Tbpu.groupLines()` | `parser_single_line.py: get_lines()` |
| `Tbpu.parseParagraphs()` | `parser_tools/paragraph_parse.py` |
| `Tbpu.splitColumns()` | `parser_tools/gap_tree.py`（简化） |
| `Tbpu.wordSeparator()` | `paragraph_parse.py: word_separator()` |

`splitColumns` 与原版 `GapTree` 有差异：原版是递归建树，这里改为**单次最大间隙切分**。
原因是递归会把表格的列间隙继续切开，破坏表格的阅读顺序；单次切分对"页眉 + 两栏正文"这类典型版式更稳。
判据也做了适配：检测框经 unclip 外扩后真实栏间距会被压缩到约一个字高，所以阈值取 1 倍字高而不是 2 倍。

## 已实现

- 相册选图 / 拍照 / **从其他 App 分享图片直接识别**
- 单张识别，结果可编辑、复制、导出 txt 到 `下载/UmiOCR/`
- 批量识别（最多 30 张，队列处理）：
  - 每条结果可单独复制，点条目看全文（支持长按选取部分文字），也可一键「复制全部」或导出 txt
- 排版模式 5 种：单栏单行 / 单栏自然段 / 多栏单行 / 多栏自然段 / 不解析
- 二维码：**相机实时扫码**（CameraX 预览 + 逐帧解码，识别到即自动返回）、图片识别、生成并保存到相册
  - 识别引擎：**Google ML Kit 条码识别**（bundled 模型，离线、不依赖 GMS，华为可用）为主，ZXing 兜底
- 本地历史记录（上限 300 条，可复制/删除/清空）
- 完全离线，无网络权限申请

## 二维码识别引擎与能力边界

识别走两级：**ML Kit 条码识别**（bundled 模型，离线、不依赖 Google Play 服务）为主，
ML Kit 没结果时 ZXing 兜底（相机路径每 3 帧抽样一次，兼顾反色码与性能）。

**圆形小程序码（太阳码）无法识别，这是能力边界，不是 bug。**
微信小程序码采用私有 WXA 协议，编码结构未公开，`scene` 参数还经过 AES-GCM 加密、密钥由微信后台托管；
任何离线 SDK（ML Kit / ZXing / ZBar / 商用 Scandit）都解不出，只能由微信客户端联网还原。
界面上已在扫码页和识别失败提示里写明这一点。

能正常识别的是：标准二维码、**方形小程序二维码**（本质是普通二维码，内含 `weixin://` 链接）、
Code128/39、EAN-13、DataMatrix、PDF417、Aztec。

## 与原版的差异

- **不支持**：PDF 文档识别（分层 PDF 输出依赖 PyMuPDF）、公式识别（需额外模型）、系统级截图 OCR（Android 用分享/相册替代）
- **语言**：目前内置简体中文模型（含英文/数字/符号）。原版的繁体、日文、韩文、俄文、泰米尔文模型未打包，替换 `assets/models/rec_ch.onnx` 与 `dict_ch.txt` 即可切换
- 多栏切分是简化实现（见上），三栏以上版式可能退化

## 构建

```bash
cd android
export ANDROID_HOME=/path/to/Android/Sdk

# 通用包（arm64 + v7a）
gradle assembleRelease

# 纯 arm64 精简包
gradle assembleRelease -Parm64

# 模拟器测试包（x86_64）
gradle assembleRelease -Pemu
gradle connectedAndroidTest -Pemu   # 需先启动模拟器
```

产物在 `app/build/outputs/apk/release/`。

签名信息从 `keystore.properties` 读取（`storeFile` / `storePassword` / `keyAlias` / `keyPassword`），
该文件与 `app/umi-release.jks` 一起被 `.gitignore` 排除，不会进入仓库。
没有这个文件时构建仍能进行，只是 release 包不带签名，用于 CI 或本地调试验证。

仓库里不存放任何签名凭证，这是刻意的：签名密钥一旦公开，任何人都能签出看起来"来自你"的安装包。

### 本机环境的一个坑

SDK 里装的是 `platforms/android-37.0`（Android 17 新的次版本号方案），而 AGP 8.7 只认
`platforms/android-37`。解决办法是复制一份并改三处声明为整数：

- 目录名 → `android-37`
- `source.properties` 的 `Platform.Version` / `AndroidVersion.ApiLevel` → `37`
- `package.xml` 的 `<path>platforms;android-37.0</path>` → `platforms;android-37`，`<api-level>37.0</api-level>` → `37`

`gradle.properties` 里的 `android.suppressUnsupportedCompileSdk=37` 用来关掉 compileSdk 超版本的告警。

### CAMERA 权限：必须「声明 + 运行时授权」成对出现

1.0.0 版本不声明 CAMERA，因为拍照只是用 `ACTION_IMAGE_CAPTURE` 拉起系统相机。
但 1.1.0 加入了**实时扫码**（CameraX 直接驱动相机），所以必须声明 `android.permission.CAMERA`。

这里有个必须注意的副作用：**一旦声明了 CAMERA 却未在运行时授予，系统连
`ACTION_IMAGE_CAPTURE` 也会拒绝**，报

```
Permission Denial: starting Intent { act=android.media.action.IMAGE_CAPTURE ... }
with revoked permission android.permission.CAMERA
```

也就是说「声明了但没授权」比「完全不声明」更糟。所以两个相机入口（识别页「拍照」、
二维码页「扫码」）都必须先过 `ui/CameraGate.kt` 里的 `rememberCameraGate()`：
已授权直接执行，未授权先弹授权框，授权成功后继续。

手动给模拟器授权：`adb shell pm grant com.umiocr.mobile android.permission.CAMERA`。

### 为什么相册不用 PickVisualMedia

选图统一走 `ACTION_GET_CONTENT`（`ActivityResultContracts.GetContent` / `GetMultipleContents`），
没有用 androidx 推荐的 `PickVisualMedia`。

原因是 `PickVisualMedia` 会优先拉起 Android 13+ 的 `MediaStore.ACTION_PICK_IMAGES`。部分国产 ROM
（华为、荣耀等）满足 androidx 的版本探测条件，却并未真正注册该 Activity，拉起时抛
`ActivityNotFoundException`，用户看到的就是「点相册没反应」甚至闪退。

`ACTION_GET_CONTENT` 从 Android 1.5 就存在，所有 ROM 都实现；而 Android 14+ 系统会自动把它
重定向到新的系统相册选择器，所以体验并不会落后。相关代码在 `ui/Pickers.kt`，注释里写了原因。

## 二次开发

| 想做的事 | 改哪里 |
|---|---|
| 换 OCR 模型 | 替换 `app/src/main/assets/models/` 下的 `det.onnx` / `cls.onnx` / `rec_ch.onnx` / `dict_ch.txt` |
| 加新语言 | 同上，换 rec 模型 + 对应字典；字典末尾会自动追加空格字符 |
| 调检测灵敏度 | `OcrEngine.kt` 顶部的 `DET_THRESH` / `DET_BOX_THRESH` / `DET_UNCLIP_RATIO` |
| 调排版逻辑 | `Tbpu.kt`，注释里标注了对应的 Python 原文件 |
| 加输出格式 | 参考 `ocr/output/output_*.py`，在 UI 层做拼装 |

`OcrEngine` 是纯计算类，不依赖 Android UI，可以单独在测试里跑。
`app/src/androidTest/` 下有一个端到端测试：读入 `assets/test_ocr.png`，断言识别结果包含
`Umi` 与 `Python` 关键字，并把每行结果打到 logcat（`adb logcat -s OCRTEST`）。

## 验证记录

在 Android 17 (API 37) x86_64 模拟器上，对 883×516 的中英混排截图：

- 55 个文本块，735 字，耗时 2946 ms
- 识别内容准确：`人生苦短，我用Python`、`7-Zip is free software with open source`、`BSD 3-clause License` 等全部正确
- release（R8 压缩）包同样验证通过，dex 从 52 MB 压到 3 MB
- 拍照链路验证：调起系统相机 → 拍摄 → 确认 → 图片回传预览，识别按钮正常激活
- 相册链路验证：`ACTION_GET_CONTENT` → 系统相册 → 选中 → 预览 → 识别（55 行 / 735 字 / 2344 ms）
- 扫码链路验证：
  - 相机预览渲染正常，分析线程确实在跑（首帧日志 `640x480 rot=90 rowStride=640 pixelStride=1`）
  - `packYPlane` 的 Y 平面重排有 4 个 JVM 单测（无填充 / 行填充 / pixelStride=2 / 非法参数）
  - 把二维码渲染成**带行填充的 Y 平面帧**，走 `packYPlane → PlanarYUVLuminanceSource → HybridBinarizer → MultiFormatReader` 全链路，解出原文（含中文与 URL 参数）
- 二维码解码鲁棒性矩阵（`QrDecodeTest`，7 个场景全绿）：干净码 / 2400×1800 大图内嵌 300px 小码 / 3600×2400 内嵌小码 / **反色码** / 旋转 90° / JPEG q45 压缩 / 缩到 240px

## 许可

排版解析算法与模型来自 Umi-OCR，遵循 MIT License（Copyright (c) 2023 hiroi-sora）。
分发时请保留原作者的版权声明。
