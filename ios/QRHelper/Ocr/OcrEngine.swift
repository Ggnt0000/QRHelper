import Foundation
import UIKit
import Vision
import shared

enum OcrError: LocalizedError {
    case badImage
    case engine(String)

    var errorDescription: String? {
        switch self {
        case .badImage: return "图片解码失败"
        case .engine(let m): return "识别引擎异常：\(m)"
        }
    }
}

struct OcrResult {
    let text: String
    let blockCount: Int
    let elapsedMs: Int
    let width: Int
    let height: Int
}

/// 排版模式，索引与共享层 LayoutMode 的枚举顺序一致
enum LayoutMode: Int, CaseIterable {
    case singleLine = 0
    case singlePara = 1
    case multiLine = 2
    case multiPara = 3
    case raw = 4

    var label: String {
        switch self {
        case .singleLine: return "单栏·单行"
        case .singlePara: return "单栏·自然段"
        case .multiLine: return "多栏·单行"
        case .multiPara: return "多栏·自然段"
        case .raw: return "不解析排版"
        }
    }
}

/// 离线 OCR 引擎（iOS）。
///
/// 分层：文字识别用 Apple Vision（`VNRecognizeTextRequest`），
/// **排版解析仍走 shared 模块的 `Tbpu`**——也就是和 Android 同一份分段/分栏算法。
///
/// ## 为什么不是 ONNX Runtime
///
/// 原本计划在 iOS 上跑与 Android 完全相同的 PP-OCRv4 模型，但 2026 年 11 月
/// 微软下架了 ONNX Runtime 的 iOS 二进制归档，且删除了 `microsoft/onnxruntime` 仓库：
///
/// - `download.onnxruntime.ai` 的 TLS 证书已与域名不匹配（指向 `*.azureedge.net`）
/// - CocoaPods 上 `onnxruntime-c` / `onnxruntime-objc` 的 spec 元数据还在，
///   但 spec 指向的 zip 全部失效，`pod install` 必然失败
///
/// 在拿不到运行时的前提下，Vision 是唯一可靠选择：系统框架、零依赖、零体积、
/// 完全离线。代价是识别结果与 Android 的 PP-OCRv4 会有细微差异（个别字符），
/// 但排版结构由共享层保证一致。
final class OcrEngine {

    /// 中英混排是主要场景，明确指定语言避免默认只走英文模型
    private static let languages = ["zh-Hans", "en-US"]

    private(set) var isReady = false

    func load() throws {
        if isReady { return }
        let supported = (try? VNRecognizeTextRequest.supportedRecognitionLanguages(
            for: .accurate,
            revision: VNRecognizeTextRequestRevision3
        )) ?? []
        if !supported.isEmpty && !supported.contains("zh-Hans") {
            throw OcrError.engine("当前系统不支持中文识别，可用语言：\(supported.joined(separator: "、"))")
        }
        isReady = true
    }

    func recognize(_ image: UIImage, mode: LayoutMode) throws -> OcrResult {
        try load()
        let t0 = Date()

        guard let cg = ImageUtil.normalized(image) else { throw OcrError.badImage }
        let w = cg.width
        let h = cg.height

        let request = VNRecognizeTextRequest()
        request.recognitionLevel = .accurate
        request.recognitionLanguages = Self.languages
        request.usesLanguageCorrection = true

        let handler = VNImageRequestHandler(cgImage: cg, orientation: .up, options: [:])
        do {
            try handler.perform([request])
        } catch {
            throw OcrError.engine(error.localizedDescription)
        }

        let layout = OcrBridge.shared.makeLayout()

        for obs in request.results ?? [] {
            guard let candidate = obs.topCandidates(1).first else { continue }
            let text = candidate.string.trimmingCharacters(in: .whitespacesAndNewlines)
            if text.isEmpty { continue }

            // Vision 的 boundingBox 是归一化坐标、原点在左下角；
            // 共享层的四分点要求像素坐标且原点在左上角，这里换算一次。
            let bb = obs.boundingBox
            let x0 = Double(bb.minX) * Double(w)
            let x1 = Double(bb.maxX) * Double(w)
            let y0 = (1.0 - Double(bb.maxY)) * Double(h)
            let y1 = (1.0 - Double(bb.minY)) * Double(h)

            let quad = KotlinDoubleArrayRef(
                x0: x0, y0: y0,
                x1: x1, y1: y0,
                x2: x1, y2: y1,
                x3: x0, y3: y1
            )
            layout.add(quad: quad, text: text, score: candidate.confidence)
        }

        let text = layout.render(modeIndex: Int32(mode.rawValue))
        let elapsed = Int(Date().timeIntervalSince(t0) * 1000)
        return OcrResult(
            text: text,
            blockCount: Int(layout.count),
            elapsedMs: elapsed,
            width: w,
            height: h
        )
    }
}
