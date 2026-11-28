import AVFoundation
import SwiftUI
import VisionKit

@MainActor enum InviteScannerAccess {
  static func unavailableMessage() async -> String? {
    guard DataScannerViewController.isSupported else {
      return "这台设备暂不支持扫码，请输入邀请编码或粘贴邀请链接。"
    }
    let granted: Bool
    if AVCaptureDevice.authorizationStatus(for: .video) == .notDetermined {
      granted = await AVCaptureDevice.requestAccess(for: .video)
    } else {
      granted = AVCaptureDevice.authorizationStatus(for: .video) == .authorized
    }
    guard granted else { return "相机访问未开启，请在设置中允许同行使用相机，或粘贴邀请链接。" }
    guard DataScannerViewController.isAvailable else {
      return "相机暂时无法使用，请输入邀请编码或粘贴邀请链接。"
    }
    return nil
  }
}

struct InviteScannerView: View {
  @Environment(\.dismiss) private var dismiss
  let onCode: (String) -> Void
  let onError: (String) -> Void

  var body: some View {
    NavigationStack {
      InviteCamera(onCode: onCode, onError: onError).ignoresSafeArea(edges: .bottom)
        .navigationTitle("扫描邀请二维码").navigationBarTitleDisplayMode(.inline)
        .toolbar {
          ToolbarItem(placement: .cancellationAction) {
            Button("取消") { dismiss() }.accessibilityIdentifier("invite.scan.cancel")
          }
        }
    }
  }
}

private struct InviteCamera: UIViewControllerRepresentable {
  let onCode: (String) -> Void
  let onError: (String) -> Void

  func makeUIViewController(context: Context) -> InviteCameraController {
    InviteCameraController(onCode: onCode, onError: onError)
  }

  func updateUIViewController(_ controller: InviteCameraController, context: Context) {}

  static func dismantleUIViewController(_ controller: InviteCameraController, coordinator: ()) {
    controller.scanner.stopScanning()
  }
}

private final class InviteCameraController: UIViewController, DataScannerViewControllerDelegate {
  let scanner = DataScannerViewController(
    recognizedDataTypes: [.barcode(symbologies: [.qr])], qualityLevel: .balanced,
    recognizesMultipleItems: false, isPinchToZoomEnabled: true, isGuidanceEnabled: true,
    isHighlightingEnabled: true)
  let onCode: (String) -> Void
  let onError: (String) -> Void

  init(onCode: @escaping (String) -> Void, onError: @escaping (String) -> Void) {
    self.onCode = onCode
    self.onError = onError
    super.init(nibName: nil, bundle: nil)
    scanner.delegate = self
  }

  required init?(coder: NSCoder) { fatalError("init(coder:) has not been implemented") }

  override func viewDidLoad() {
    super.viewDidLoad()
    addChild(scanner)
    scanner.view.translatesAutoresizingMaskIntoConstraints = false
    view.addSubview(scanner.view)
    NSLayoutConstraint.activate([
      scanner.view.leadingAnchor.constraint(equalTo: view.leadingAnchor),
      scanner.view.trailingAnchor.constraint(equalTo: view.trailingAnchor),
      scanner.view.topAnchor.constraint(equalTo: view.topAnchor),
      scanner.view.bottomAnchor.constraint(equalTo: view.bottomAnchor),
    ])
    scanner.didMove(toParent: self)
  }

  override func viewDidAppear(_ animated: Bool) {
    super.viewDidAppear(animated)
    do { try scanner.startScanning() }
    catch { onError("相机暂时无法使用，请输入邀请编码或粘贴邀请链接。") }
  }

  override func viewWillDisappear(_ animated: Bool) {
    scanner.stopScanning()
    super.viewWillDisappear(animated)
  }

  func dataScanner(
    _ dataScanner: DataScannerViewController, didAdd addedItems: [RecognizedItem],
    allItems: [RecognizedItem]
  ) {
    for item in addedItems {
      if case .barcode(let barcode) = item, let value = barcode.payloadStringValue,
        dataScanner.isScanning
      {
        dataScanner.stopScanning()
        onCode(value)
        return
      }
    }
  }

  func dataScanner(
    _ dataScanner: DataScannerViewController,
    becameUnavailableWithError error: DataScannerViewController.ScanningUnavailable
  ) {
    dataScanner.stopScanning()
    onError("相机暂时无法使用，请输入邀请编码或粘贴邀请链接。")
  }
}
