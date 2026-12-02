import SwiftUI
import AVFoundation

/// 全屏扫码界面：AVFoundation 元数据输出，识别到即回调
struct ScannerView: UIViewControllerRepresentable {
    let onResult: (String) -> Void

    func makeUIViewController(context: Context) -> ScannerController {
        let c = ScannerController()
        c.onResult = onResult
        return c
    }

    func updateUIViewController(_ uiViewController: ScannerController, context: Context) {}
}

final class ScannerController: UIViewController, AVCaptureMetadataOutputObjectsDelegate {

    var onResult: ((String) -> Void)?

    private let session = AVCaptureSession()
    private var preview: AVCaptureVideoPreviewLayer?
    private var handled = false
    private let hint = UILabel()
    private let frameLayer = CAShapeLayer()

    override func viewDidLoad() {
        super.viewDidLoad()
        view.backgroundColor = .black
        setupHint()
        requestAndStart()
    }

    private func setupHint() {
        hint.text = "将二维码放入框内，自动识别"
        hint.textColor = .white
        hint.font = .systemFont(ofSize: 14)
        hint.textAlignment = .center
        hint.backgroundColor = UIColor.black.withAlphaComponent(0.5)
        hint.layer.cornerRadius = 18
        hint.layer.masksToBounds = true
        hint.translatesAutoresizingMaskIntoConstraints = false
        view.addSubview(hint)
        NSLayoutConstraint.activate([
            hint.centerXAnchor.constraint(equalTo: view.centerXAnchor),
            hint.bottomAnchor.constraint(equalTo: view.safeAreaLayoutGuide.bottomAnchor, constant: -60),
            hint.widthAnchor.constraint(lessThanOrEqualTo: view.widthAnchor, multiplier: 0.85),
            hint.heightAnchor.constraint(equalToConstant: 36)
        ])
    }

    private func requestAndStart() {
        switch AVCaptureDevice.authorizationStatus(for: .video) {
        case .authorized:
            configure()
        case .notDetermined:
            AVCaptureDevice.requestAccess(for: .video) { [weak self] ok in
                DispatchQueue.main.async {
                    if ok { self?.configure() } else { self?.hint.text = "相机权限被拒绝，请在系统设置中开启" }
                }
            }
        default:
            hint.text = "相机权限被拒绝，请在系统设置中开启"
        }
    }

    private func configure() {
        guard let device = AVCaptureDevice.default(for: .video),
              let input = try? AVCaptureDeviceInput(device: device),
              session.canAddInput(input) else {
            hint.text = "无法访问相机"
            return
        }
        session.addInput(input)

        let output = AVCaptureMetadataOutput()
        guard session.canAddOutput(output) else { return }
        session.addOutput(output)
        output.setMetadataObjectsDelegate(self, queue: .main)
        output.metadataObjectTypes = [.qr, .code128, .code39, .ean13, .ean8,
                                      .dataMatrix, .pdf417, .aztec, .upce, .itf14]

        let layer = AVCaptureVideoPreviewLayer(session: session)
        layer.frame = view.bounds
        layer.videoGravity = .resizeAspectFill
        view.layer.insertSublayer(layer, at: 0)
        preview = layer

        drawFrame()
        DispatchQueue.global(qos: .userInitiated).async { self.session.startRunning() }
    }

    private func drawFrame() {
        let side = min(view.bounds.width, view.bounds.height) * 0.62
        let rect = CGRect(
            x: (view.bounds.width - side) / 2,
            y: (view.bounds.height - side) / 2,
            width: side, height: side
        )
        let path = UIBezierPath(roundedRect: rect, cornerRadius: 16)
        frameLayer.path = path.cgPath
        frameLayer.strokeColor = UIColor.white.withAlphaComponent(0.9).cgColor
        frameLayer.fillColor = UIColor.clear.cgColor
        frameLayer.lineWidth = 2
        view.layer.addSublayer(frameLayer)
    }

    override func viewDidLayoutSubviews() {
        super.viewDidLayoutSubviews()
        preview?.frame = view.bounds
        frameLayer.removeFromSuperlayer()
        drawFrame()
    }

    override func viewWillDisappear(_ animated: Bool) {
        super.viewWillDisappear(animated)
        if session.isRunning { session.stopRunning() }
    }

    func metadataOutput(
        _ output: AVCaptureMetadataOutput,
        didOutput metadataObjects: [AVMetadataObject],
        from connection: AVCaptureConnection
    ) {
        guard !handled,
              let obj = metadataObjects.first as? AVMetadataMachineReadableCodeObject,
              let value = obj.stringValue, !value.isEmpty else { return }
        handled = true
        if session.isRunning { session.stopRunning() }
        onResult?(value)
    }
}
