import PhotosUI
import SwiftUI
import UniformTypeIdentifiers

struct BoardPhotoSource {
  let load: @MainActor () async throws -> Data

  init(load: @escaping @MainActor () async throws -> Data) {
    self.load = load
  }

  init(_ provider: NSItemProvider) {
    self.init {
      let type = provider.registeredTypeIdentifiers.first { name in
        UTType(name)?.conforms(to: .image) == true && name != UTType.image.identifier
      } ?? UTType.image.identifier
      return try await withCheckedThrowingContinuation { continuation in
        provider.loadDataRepresentation(forTypeIdentifier: type) { data, error in
          if let data { continuation.resume(returning: data) }
          else { continuation.resume(throwing: error ?? APIError(message: "这张图片无法读取，换一张试试")) }
        }
      }
    }
  }
}

struct BoardPhotoPicker: UIViewControllerRepresentable {
  let limit: Int
  let choose: ([BoardPhotoSource]) -> Void

  func makeUIViewController(context: Context) -> PHPickerViewController {
    var configuration = PHPickerConfiguration(photoLibrary: .shared())
    configuration.filter = .images
    configuration.selection = .ordered
    configuration.preferredAssetRepresentationMode = .current
    configuration.selectionLimit = limit
    let picker = PHPickerViewController(configuration: configuration)
    picker.delegate = context.coordinator
    return picker
  }

  func updateUIViewController(_ controller: PHPickerViewController, context: Context) {}
  func makeCoordinator() -> Coordinator { Coordinator(choose: choose) }

  final class Coordinator: NSObject, PHPickerViewControllerDelegate {
    let choose: ([BoardPhotoSource]) -> Void

    init(choose: @escaping ([BoardPhotoSource]) -> Void) { self.choose = choose }

    func picker(_ picker: PHPickerViewController, didFinishPicking results: [PHPickerResult]) {
      choose(results.map { BoardPhotoSource($0.itemProvider) })
    }
  }
}

struct BoardCameraPicker: UIViewControllerRepresentable {
  let choose: ([BoardPhotoSource]) -> Void

  func makeUIViewController(context: Context) -> UIImagePickerController {
    let picker = UIImagePickerController()
    picker.sourceType = .camera
    picker.delegate = context.coordinator
    return picker
  }

  func updateUIViewController(_ controller: UIImagePickerController, context: Context) {}
  func makeCoordinator() -> Coordinator { Coordinator(choose: choose) }

  final class Coordinator: NSObject, UIImagePickerControllerDelegate, UINavigationControllerDelegate {
    let choose: ([BoardPhotoSource]) -> Void

    init(choose: @escaping ([BoardPhotoSource]) -> Void) { self.choose = choose }

    func imagePickerControllerDidCancel(_ picker: UIImagePickerController) { choose([]) }

    func imagePickerController(_ picker: UIImagePickerController,
                               didFinishPickingMediaWithInfo info: [UIImagePickerController.InfoKey: Any]) {
      if let image = info[.originalImage] as? UIImage {
        choose([BoardPhotoSource {
          guard let data = image.jpegData(compressionQuality: 0.94)
          else { throw APIError(message: "这张照片无法读取，请再拍一次") }
          return data
        }])
      } else {
        choose([])
      }
    }
  }
}
