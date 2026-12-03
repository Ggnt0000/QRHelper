# 二维码助手 · iOS 版

基于同一份 OCR 内核的 iOS 客户端，功能与 Android 版对齐：单张识别、批量队列、二维码扫描与生成、历史记录。

## 目录结构

```
ios/
  project.yml               XcodeGen 工程描述（better than 手写 pbxproj）
  QRHelper/
    QRHelperApp.swift       入口 + 底部标签栏
    Ocr/
      OcrEngine.swift       识别流水线（Vision 取文字 + 共享层排版）
      ImageUtil.swift       图片解码、方向校正、缩放
    Features/
      RecognizeView.swift   单张识别
      BatchView.swift       批量识别
      QrView.swift          二维码识别与生成
      ScannerView.swift     相机实时扫码
      HistoryView.swift     历史记录
      SettingsView.swift    设置与关于
    Support/
      AppState.swift        全局状态与历史持久化
      QrCodeUtil.swift      二维码生成 / Vision 识别
  Frameworks/               Kotlin/Native 编译产物（构建时生成，不入库）
```

## 与 Android 的关系

两者共用 `android/shared` 这个 Kotlin Multiplatform 模块：

| 层 | 位置 | 说明 |
|---|---|---|
| 排版解析 | `shared/.../Tbpu.kt` | 同一份代码，两端排版结果逐字节一致 |
| 几何与采样 | `shared/.../Geometry.kt` | 连通域、凸包、最小外接矩形、透视变换、双线性/三次插值 |
| 推理流程 | `shared/.../OcrCore.kt` | 预处理参数、CTC 解码、检测后处理 |
| 平台桥接 | `shared/src/iosMain/.../OcrBridge.kt` | NSData ↔ Kotlin 数组的零拷贝转换 |

iOS 独有的只有三件事：`UIImage` 解码、文字识别（Vision）、SwiftUI 界面。

排版结构（分行、分段、分栏）由共享层保证与 Android 一致；**逐字文本可能有差异**——
Android 跑 PP-OCRv4 模型，iOS 用系统 Vision，两者并非同一模型。原因见下节。

## 构建

iOS 必须有 macOS 工具链。本项目在 Windows 上开发，因此走 GitHub Actions 云构建。

### 方式一：云构建（推荐）

推送到 GitHub 的 `main` 分支，或手动触发 workflow：

```
Actions → ios → Run workflow
```

产物是 `ios-ipa` artifact，内含未签名的 `QRHelper-unsigned.ipa`。

workflow 做的事：

1. `./gradlew :shared:linkDebugFrameworkIosArm64` 编译共享层
2. 把 `shared.framework` 拷进 `ios/Frameworks/`
3. `xcodegen generate`（无 CocoaPods 依赖）
4. `xcodebuild` 编译 Release（不签名）
5. 打包成 ipa

### 方式二：本地 Mac

```bash
# 1. 编译共享层
cd android
./gradlew :shared:linkDebugFrameworkIosArm64
mkdir -p ../ios/Frameworks
cp -R shared/build/bin/iosArm64/debugFramework/shared.framework ../ios/Frameworks/

# 2. 生成工程
cd ../ios
brew install xcodegen
xcodegen generate

# 3. 打开并运行
open QRHelper.xcodeproj
```

在 Xcode 里选自己的开发团队签名，连上 iPhone 直接运行。

## 安装到 iPhone

拿到的 ipa 是未签名的，需要自签才能装：

1. Windows 上装 [Sideloadly](https://sideloadly.io/)（或 AltStore）
2. iPhone 用数据线连电脑，信任此电脑
3. 把 ipa 拖进 Sideloadly，填入 Apple ID，点 Start
4. 手机上「设置 → 通用 → VPN与设备管理」里信任对应证书

免费 Apple ID 签名有效期 7 天，到期重新签一次即可；99 美元开发者账号可上传 TestFlight（90 天/版）。

## 与 Android 版的差异

| | Android | iOS |
|---|---|---|
| 包体积 | 56.6 MB（移除 OpenCV 后） | 预计 40 MB 左右 |
| 相机拍照 | `ACTION_IMAGE_CAPTURE` 拉起系统相机 | `UIImagePickerController` |
| 扫码 | CameraX + ML Kit + ZXing 兜底 | AVFoundation 元数据输出（系统级，最稳） |
| 二维码识别 | ML Kit | Vision |
| 分享进来 | 支持「其他应用分享到本应用」 | 暂未实现（需要 Share Extension） |
| 导出 | 保存 txt 到下载目录 | 系统分享面板（可存文件、发微信等） |

## 为什么 iOS 不用 ONNX Runtime

原计划在 iOS 上跑与 Android 完全相同的 PP-OCRv4 模型，但 2026 年 11 月
**微软下架了 ONNX Runtime 的 iOS 二进制归档，并删除了 `microsoft/onnxruntime` 仓库**：

- `download.onnxruntime.ai` 的 TLS 证书已与域名不匹配（证书指向 `*.azureedge.net`）
- CocoaPods 上 `onnxruntime-c` / `onnxruntime-objc` 的 spec 元数据还在，
  但 spec 指向的 zip 全部失效，`pod install` 必然失败：
  `Installing onnxruntime-c (1.19.2) → curl: (60) SSL: no alternative certificate subject name matches`

这是全生态故障，不是本项目配置问题。在拿不到运行时的前提下，`VNRecognizeTextRequest`
是唯一可靠选择：系统框架、零依赖、零体积、完全离线。若将来微软恢复发布（或改用
Core ML 重新转换模型），`shared` 里的检测/识别/CTC 解码实现仍然完整保留，
只需补一层前向调用即可切回。

## 已知风险

Kotlin/Native 框架已在 CI 上编译通过。Swift 侧仍以 CI 为唯一编译器，
若构建失败，workflow 会把日志作为 `ios-build-log` artifact 上传，可直接定位行号。
