import Foundation
import CoreGraphics
import UIKit

/// 图像解码工具：把各种来源的图片统一成 RGBA8888 字节流，交给共享层做后续处理
enum ImageUtil {

    /// CGImage → 紧排的 RGBA8888 数据（行首对齐，无填充）
    ///
    /// 注意坐标：CGBitmapContext 的原点在左下角，位图第 0 行对应 y=0。
    /// 不翻转的话拿到的数据是上下颠倒的，OCR 会整体识别失败，
    /// 所以这里先做一次垂直翻转，让第 0 行对应图像顶部。
    static func rgbaData(from cg: CGImage) -> (Data, Int, Int)? {
        let w = cg.width
        let h = cg.height
        guard w > 0, h > 0, w * h <= 40_000_000 else { return nil }

        var data = Data(count: w * h * 4)
        let cs = CGColorSpaceCreateDeviceRGB()
        let info = CGImageAlphaInfo.noneSkipLast.rawValue

        let ok: Bool = data.withUnsafeMutableBytes { buf -> Bool in
            guard let base = buf.baseAddress else { return false }
            guard let ctx = CGContext(
                data: base, width: w, height: h,
                bitsPerComponent: 8, bytesPerRow: w * 4,
                space: cs, bitmapInfo: info
            ) else { return false }
            ctx.translateBy(x: 0, y: CGFloat(h))
            ctx.scaleBy(x: 1, y: -1)
            ctx.interpolationQuality = .high
            ctx.draw(cg, in: CGRect(x: 0, y: 0, width: w, height: h))
            return true
        }
        return ok ? (data, w, h) : nil
    }

    /// 限制最长边，避免超大图占用过多内存（1600 是检测网络的阈值，再大也会被缩回去）
    static func downsample(_ image: UIImage, maxSide: CGFloat = 2000) -> CGImage? {
        guard let cg = image.cgImage else { return nil }
        let w = CGFloat(cg.width)
        let h = CGFloat(cg.height)
        let m = max(w, h)
        if m <= maxSide { return cg }

        let scale = maxSide / m
        let tw = Int(w * scale)
        let th = Int(h * scale)
        guard tw > 0, th > 0 else { return cg }

        guard let ctx = CGContext(
            data: nil, width: tw, height: th,
            bitsPerComponent: 8, bytesPerRow: tw * 4,
            space: CGColorSpaceCreateDeviceRGB(),
            bitmapInfo: CGImageAlphaInfo.noneSkipLast.rawValue
        ) else { return cg }
        ctx.interpolationQuality = .high
        ctx.draw(cg, in: CGRect(x: 0, y: 0, width: tw, height: th))
        return ctx.makeImage() ?? cg
    }

    /// 把图片统一成正立方向，并压到尺寸上限
    static func normalized(_ image: UIImage) -> CGImage? {
        let upright: UIImage
        if image.imageOrientation == .up {
            upright = image
        } else {
            let format = UIGraphicsImageRendererFormat.default()
            format.scale = 1
            format.opaque = true
            upright = UIGraphicsImageRenderer(size: image.size, format: format).image { _ in
                image.draw(in: CGRect(origin: .zero, size: image.size))
            }
        }
        return downsample(upright)
    }

    static func toUIImage(_ cg: CGImage) -> UIImage {
        UIImage(cgImage: cg)
    }
}
