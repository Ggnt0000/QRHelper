import Foundation
import UIKit
import CoreImage
import ImageIO
import Vision

enum QrCodeUtil {

    /// 生成二维码图片
    static func generate(_ text: String, scale: CGFloat = 10) -> UIImage? {
        guard !text.isEmpty else { return nil }
        let ctx = CIContext()
        guard let filter = CIFilter(name: "CIQRCodeGenerator") else { return nil }
        filter.setValue(Data(text.utf8), forKey: "inputMessage")
        filter.setValue("M", forKey: "inputCorrectionLevel")
        guard let out = filter.outputImage else { return nil }
        let big = out.transformed(by: CGAffineTransform(scaleX: scale, y: scale))
        guard let cg = ctx.createCGImage(big, from: big.extent) else { return nil }
        return UIImage(cgImage: cg)
    }

    /// 从图片中识别所有条码/二维码
    static func detect(in image: UIImage) -> [String] {
        guard let cg = image.cgImage else { return [] }
        let request = VNDetectBarcodesRequest()
        request.symbologies = [
            .qr, .code128, .code39, .code39Checksum, .code93,
            .ean13, .ean8, .upce, .itf14,
            .dataMatrix, .pdf417, .aztec, .codabar
        ]
        let handler = VNImageRequestHandler(cgImage: cg, orientation: orientation(of: image), options: [:])
        do {
            try handler.perform([request])
        } catch {
            return []
        }
        return (request.results ?? []).compactMap { $0.payloadStringValue }
    }

    private static func orientation(of image: UIImage) -> CGImagePropertyOrientation {
        switch image.imageOrientation {
        case .up: return .up
        case .down: return .down
        case .left: return .left
        case .right: return .right
        case .upMirrored: return .upMirrored
        case .downMirrored: return .downMirrored
        case .leftMirrored: return .leftMirrored
        case .rightMirrored: return .rightMirrored
        @unknown default: return .up
        }
    }
}
