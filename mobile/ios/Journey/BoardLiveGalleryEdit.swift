import SwiftUI

struct BoardLiveGalleryEdit: View {
  @ObservedObject var store: BoardStore
  @State private var showPhotos = false
  let itemID: String
  let context: BoardMediaContext
  let baseURL: String
  let initialIndex: Int
  let imports: BoardMediaImports

  var body: some View {
    if let item = store.activeItems.first(where: { $0.id == itemID && !BoardEditContent.isLocked($0) }) {
      BoardGalleryEditor(item: item, tripID: context.tripID, accountID: context.accountID,
                         baseURL: baseURL, initialIndex: initialIndex) { content in
        Task { await context.session.applyPatches([(itemID, .object(["content": content]))]) }
      } onAdd: {
        showPhotos = item["content"]["images"].array.count < 30
      }
      .sheet(isPresented: $showPhotos) {
        BoardPhotoPicker(limit: max(1, 30 - item["content"]["images"].array.count)) { sources in
          showPhotos = false
          Task { await imports.append(sources, to: itemID, context: context) }
        }
      }
    } else {
      ContentUnavailableView("图库无法编辑", systemImage: "photo.on.rectangle")
    }
  }
}
