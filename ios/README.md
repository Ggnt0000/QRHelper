# 二维码助手 · iOS 版

基于同一份 OCR 内核的 iOS 客户端，功能与 Android 版对齐：单张识别、批量队列、二维码扫描与生成、历史记录。

## 目录结构

```
ios/
  project.yml               XcodeGen 工程描述（better than 手写 pbxproj）
  Podfile                   ONNX Runtime 依赖
  QRHelper/
    QRHelperApp.swift       入口 + 底部标签栏
    Ocr/
      OcrEngine.swift       推理流水线（调 ONNX Runtime + 共享层）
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
    Resources/models/       OCR 模型与字典（与 Android 共用同一份）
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

iOS 独有的只有三件事：`UIImage` 解码、ONNX Runtime 前向、SwiftUI 界面。
换句话说，**同一张图在两端识别出的文本完全相同**，这正是电子物证场景需要的性质。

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
3. `xcodegen generate` + `pod install`
4. `xcodebuild` 编译 Release（不签名）
5. 打包成 ipa

### 方式二：本地 Mac

```bash
# 1. 编译共享层
cd android
./gradlew :shared:linkDebugFrameworkIosArm64
mkdir -p ../ios/Frameworks
cp -R shared/build/bin/iosArm64/debugFramework/shared.framework ../ios/Frameworks/

# 2. 同步 OCR 模型（仓库里只存一份，在 Android assets 下）
cd ..
./ios/scripts/sync-models.sh

# 3. 生成工程
cd ios
brew install xcodegen
gem install cocoapods
xcodegen generate
pod install

# 4. 打开并运行
open QRHelper.xcworkspace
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

## 已知风险

**这份 iOS 代码尚未经过一次真实编译。** 开发环境是 Windows，没有 Xcode，
Swift 代码与 Kotlin/Native 的类型桥接是按 API 文档写的，首次 CI 构建可能会因以下原因失败：

1. `onnxruntime-objc` 的 Swift 接口签名与预期不符（如 `inputNames()` 是否返回 `[String]`）
2. Kotlin/Native 导出的类型名或参数标签与 Swift 侧调用不一致
3. Kotlin 2.0.21 与 macOS runner 上的 Xcode 版本兼容性告警

workflow 里已经把构建日志作为 artifact 上传（仅在失败时），有报错可以直接定位行号修改。
