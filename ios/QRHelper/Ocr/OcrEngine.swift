import Foundation
import CoreGraphics
import UIKit
import onnxruntime_objc
import shared

enum OcrError: LocalizedError {
    case badImage
    case modelMissing(String)
    case engine(String)

    var errorDescription: String? {
        switch self {
        case .badImage: return "图片解码失败"
        case .modelMissing(let n): return "缺少模型文件：\(n)"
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

/// 离线 OCR 引擎。
///
/// 平台相关的只有两件事：把 UIImage 解成 RGBA 字节、调用 ONNX Runtime 前向。
/// 检测后处理、透视裁剪、归一化、CTC 解码、排版解析全部在 shared 模块里，
/// 与 Android 跑同一份代码，因此同一张图两端输出完全一致。
final class OcrEngine {

    private let lock = NSLock()
    private var loaded = false

    private var env: ORTEnv?
    private var det: ORTSession?
    private var cls: ORTSession?
    private var rec: ORTSession?

    private var detInputName = "x"
    private var clsInputName = "x"
    private var recInputName = "x"
    private var detOutputNames: Set<String> = []
    private var clsOutputNames: Set<String> = []
    private var recOutputNames: Set<String> = []


    var isReady: Bool {
        lock.lock(); defer { lock.unlock() }
        return loaded
    }

    // MARK: - 加载

    func load() throws {
        lock.lock(); defer { lock.unlock() }
        if loaded { return }

        let e = try ORTEnv(loggingLevel: .warning)
        env = e

        let opts = try ORTSessionOptions()
        try opts.setIntraOpNumThreads(Int32(max(1, ProcessInfo.processInfo.activeProcessorCount / 2)))
        try opts.setGraphOptimizationLevel(.all)

        det = try makeSession(e, "det", opts)
        cls = try makeSession(e, "cls", opts)
        rec = try makeSession(e, "rec_ch", opts)

        detInputName = (try det!.inputNames()).first ?? "x"
        clsInputName = (try cls!.inputNames()).first ?? "x"
        recInputName = (try rec!.inputNames()).first ?? "x"
        detOutputNames = Set(try det!.outputNames())
        clsOutputNames = Set(try cls!.outputNames())
        recOutputNames = Set(try rec!.outputNames())

        if let url = Bundle.main.url(forResource: "dict_ch", withExtension: "txt", subdirectory: "models") {
            let n = OcrBridge.shared.loadDict(path: url.path)
            if n == 0 { throw OcrError.modelMissing("dict_ch.txt") }
        } else {
            throw OcrError.modelMissing("dict_ch.txt")
        }

        loaded = true
    }

    private func makeSession(_ env: ORTEnv, _ name: String, _ opts: ORTSessionOptions) throws -> ORTSession {
        guard let url = Bundle.main.url(forResource: name, withExtension: "onnx", subdirectory: "models") else {
            throw OcrError.modelMissing("\(name).onnx")
        }
        return try ORTSession(env: env, modelPath: url.path, sessionOptions: opts)
    }

    // MARK: - 识别

    func recognize(_ image: UIImage, mode: LayoutMode) throws -> OcrResult {
        try load()
        let t0 = Date()

        guard let cg = ImageUtil.normalized(image),
              let (rgba, w, h) = ImageUtil.rgbaData(from: cg) else {
            throw OcrError.badImage
        }

        let img = OcrBridge.shared.makeImage(
            rgba: rgba as NSData, width: Int32(w), height: Int32(h)
        )

        // ---------- 检测 ----------
        let size = OcrBridge.shared.detInputSize(width: Int32(w), height: Int32(h))
        let nw = Int(size.get(index: 0))
        let nh = Int(size.get(index: 1))

        let detIn = img.detInput(nw: Int32(nw), nh: Int32(nh)) as Data
        let (probData, _) = try run(
            session: det!, inputName: detInputName, outputNames: detOutputNames,
            data: detIn, shape: [1, 3, nh, nw]
        )
        let prob = OcrBridge.shared.dataToFloats(data: probData as NSData)
        let quads = OcrBridge.shared.detBoxes(
            prob: prob, nw: Int32(nw), nh: Int32(nh), srcW: Int32(w), srcH: Int32(h)
        )

        // ---------- 逐行方向分类 + 识别 ----------
        let count = Int(quads.size) / 8
        let layout = OcrBridge.shared.makeLayout()

        for i in 0..<count {
            let base = Int32(i * 8)
            let quad = KotlinDoubleArrayRef(
                x0: quads.get(index: base + 0), y0: quads.get(index: base + 1),
                x1: quads.get(index: base + 2), y1: quads.get(index: base + 3),
                x2: quads.get(index: base + 4), y2: quads.get(index: base + 5),
                x3: quads.get(index: base + 6), y3: quads.get(index: base + 7)
            )

            var rotate = false
            if let clsRun = try? run(
                session: cls!, inputName: clsInputName, outputNames: clsOutputNames,
                data: img.clsInput(quad: quad) as Data,
                shape: [1, 3, Int(OcrBridge.shared.recHeight), Int(OcrBridge.shared.clsWidth)]
            ) {
                let logits = OcrBridge.shared.dataToFloats(data: clsRun.0 as NSData)
                rotate = OcrBridge.shared.clsNeedsRotate(logits: logits)
            }

            let rw = Int(img.recWidth(quad: quad))
            guard let recRun = try? run(
                session: rec!, inputName: recInputName, outputNames: recOutputNames,
                data: img.recInput(quad: quad, dstW: Int32(rw), rotate180: rotate) as Data,
                shape: [1, 3, Int(OcrBridge.shared.recHeight), rw]
            ), recRun.1.count >= 3 else { continue }

            let t = recRun.1[1]
            let c = recRun.1[2]
            let logits = OcrBridge.shared.dataToFloats(data: recRun.0 as NSData)
            let out = OcrBridge.shared.ctcDecode(logits: logits, t: Int32(t), c: Int32(c))

            let text = out.text.trimmingCharacters(in: .whitespacesAndNewlines)
            if !text.isEmpty {
                layout.add(quad: quad, text: text, score: out.score)
            }
        }

        let text = layout.render(modeIndex: Int32(mode.rawValue))
        let elapsed = Int(Date().timeIntervalSince(t0) * 1000)
        return OcrResult(text: text, blockCount: layout.count, elapsedMs: elapsed, width: w, height: h)
    }

    // MARK: - ORT 调用

    private func run(
        session: ORTSession,
        inputName: String,
        outputNames: Set<String>,
        data: Data,
        shape: [Int]
    ) throws -> (Data, [Int]) {
        let value = try ORTValue(
            tensorData: NSMutableData(data: data),
            elementType: .float,
            shape: shape.map { NSNumber(value: $0) }
        )
        let outputs = try session.run(
            withInputs: [inputName: value],
            outputNames: outputNames,
            runOptions: nil
        )
        guard let first = outputs.values.first else {
            throw OcrError.engine("模型没有输出")
        }
        let outData = try first.tensorData() as Data
        let outShape = first.shape.map { $0.intValue }
        return (outData, outShape)
    }

}
