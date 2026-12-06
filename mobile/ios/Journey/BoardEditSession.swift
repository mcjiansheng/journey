import Combine
import CoreGraphics
import Foundation

/// Selection and this opening's local history. Persisted changes use BoardStore's queue.
@MainActor final class BoardEditSession: ObservableObject {
  let store: BoardStore
  @Published var selectedIDs: Set<String> = []
  @Published var actionsOpen = false
  @Published var editingItem: JSON?
  @Published var error: String?
  @Published private(set) var deletionToast: String?
  @Published private(set) var undoStack: [History] = []
  @Published private(set) var redoStack: [History] = []
  private var deletedToastIDs: [String] = []
  private var toastTask: Task<Void, Never>?

  struct Change: Equatable {
    let id: String
    let before: JSON
    let after: JSON
  }
  enum History: Equatable {
    case patch([Change])
    case add([String])
    case delete([String])
  }

  init(store: BoardStore) { self.store = store }
  var canUndo: Bool { !undoStack.isEmpty }
  var canRedo: Bool { !redoStack.isEmpty }
  var selectedItems: [JSON] { store.activeItems.filter { selectedIDs.contains($0.id) } }
  var unlockedItems: [JSON] { selectedItems.filter { !BoardEditContent.isLocked($0) } }
  var recentItems: [JSON] {
    store.deletedItems.filter { $0["content"]["type"].string != "text" || !$0["content"]["text"].string.isEmpty }
  }

  func select(_ ids: Set<String>) {
    if selectedIDs != ids { actionsOpen = false }
    selectedIDs = ids
  }

  func beginEditing(_ item: JSON) {
    guard BoardEditContent.canEdit(item) else { return }
    select([item.id])
    actionsOpen = false
    editingItem = item
  }

  func clear() {
    selectedIDs = []
    actionsOpen = false
    editingItem = nil
    undoStack = []
    redoStack = []
    toastTask?.cancel()
    deletionToast = nil
  }

  private func push(_ entry: History) {
    undoStack = Array(undoStack.suffix(99)) + [entry]
    redoStack = []
  }

  func add(type: String, color: String = "yellow", char: String = "", at: CGPoint? = nil,
           viewport: BoardViewport, stage: CGSize) async {
    var data = BoardEditContent.template(type: type, color: color, char: char)
    guard !data.isNull else { return }
    let frame = data["frame"]
    let point = BoardEditContent.spawnPoint(size: CGSize(width: frame["w"].number, height: frame["h"].number),
                                            at: at, viewport: viewport, stage: stage, items: store.activeItems)
    data["frame"]["x"] = .number(point.x)
    data["frame"]["y"] = .number(point.y)
    data["z"] = .number(type == "section" ? BoardViewport.bottomZ(store.activeItems) : BoardViewport.topZ(store.activeItems))
    await create(data, edit: ["note", "todo", "section"].contains(type))
  }

  func addText(at point: CGPoint, zoom: CGFloat) async {
    var data = BoardEditContent.textTemplate(at: point, zoom: zoom)
    data["z"] = .number(BoardViewport.topZ(store.activeItems))
    await create(data, edit: true)
  }

  func addWidget(_ choice: BoardWidgetChoice, viewport: BoardViewport, stage: CGSize) async {
    var data = choice.item
    let frame = data["frame"]
    let size = CGSize(width: frame["w"].number, height: frame["h"].number)
    let point = BoardEditContent.spawnPoint(size: size, at: nil, viewport: viewport, stage: stage, items: store.activeItems)
    data["frame"]["x"] = .number(point.x)
    data["frame"]["y"] = .number(point.y)
    data["z"] = .number(BoardViewport.topZ(store.activeItems))
    await create(data, edit: false)
  }

  private func create(_ data: JSON, edit: Bool) async {
    do { try await insert(data, edit: edit) }
    catch { self.error = error.localizedDescription }
  }

  private func insert(_ data: JSON, edit: Bool = false, selecting: Bool = true) async throws {
    let item = try await store.add(data)
    push(.add([item.id]))
    if selecting { select([item.id]) }
    if edit { beginEditing(item) }
  }

  func addStroke(_ draft: JSON) async {
    var data = draft
    data["z"] = .number(BoardViewport.topZ(store.activeItems))
    do { try await insert(data, selecting: false) }
    catch { self.error = error.localizedDescription }
  }

  func createMedia(content: JSON, style: JSON, frame: CGRect) async throws {
    try await insert(.object([
      "content": content, "style": style,
      "frame": BoardEditFrame(x: frame.minX, y: frame.minY, w: frame.width, h: frame.height).json,
      "z": .number(BoardViewport.topZ(store.activeItems)),
    ]))
  }

  func applyPatches(_ changes: [(String, JSON)]) async {
    var completed: [Change] = []
    for (id, patch) in changes {
      guard let item = store.items.first(where: { $0.id == id }) else { continue }
      var before: [String: JSON] = [:]
      for key in patch.dictionary.keys {
        if key == "style" {
          var style = ["locked": JSON.bool(false)]
          for (key, value) in item["style"].dictionary { style[key] = value }
          before[key] = .object(style)
        } else { before[key] = item[key] }
      }
      let relevant = patch.dictionary.contains { item[$0.key] != $0.value }
      guard relevant else { continue }
      do {
        try await store.patch(id, patch)
        completed.append(Change(id: id, before: .object(before), after: patch))
      } catch {
        self.error = error.localizedDescription
        break
      }
    }
    if !completed.isEmpty { push(.patch(completed)) }
  }

  func changeColor(_ color: String) async {
    await applyPatches(unlockedItems.filter { BoardDisplay.colorableTypes.contains($0["content"]["type"].string) }.map {
      var style = $0["style"]
      style["color"] = .string(color)
      return ($0.id, .object(["style": style]))
    })
  }

  func changeStyle(_ patch: JSON) async {
    await applyPatches(unlockedItems.map { item in
      var style = item["style"].dictionary
      for (key, value) in patch.dictionary { style[key] = value }
      var changes: [String: JSON] = ["style": .object(style)]
      if item["content"]["type"].string == "gallery", let frameStyle = patch.dictionary["frameStyle"] {
        changes["frame"] = BoardGalleryResize.reframe(item, frameStyle: frameStyle.string)["frame"]
      }
      if item["content"]["type"].string == "text" {
        var restyled = item
        restyled["style"] = .object(style)
        let measured = BoardEditContent.reflow(restyled)
        if measured != item["frame"] { changes["frame"] = measured }
      }
      return (item.id, .object(changes))
    })
  }

  func bringToFront() async {
    let top = BoardViewport.topZ(store.activeItems)
    let list = selectedItems.sorted { $0["z"].number < $1["z"].number }
    await applyPatches(list.enumerated().map { ($0.element.id, .object(["z": .number(top + Double($0.offset))])) })
  }

  func sendToBack() async {
    let bottom = BoardViewport.bottomZ(store.activeItems)
    let list = selectedItems.sorted { $0["z"].number > $1["z"].number }
    await applyPatches(list.enumerated().map { ($0.element.id, .object(["z": .number(bottom - Double($0.offset))])) })
  }

  func duplicate() async {
    var z = BoardViewport.topZ(store.activeItems)
    var ids: Set<String> = []
    for item in selectedItems.sorted(by: { $0["z"].number < $1["z"].number }) {
      var frame = item["frame"]
      frame["x"] = .number(frame["x"].number + 24)
      frame["y"] = .number(frame["y"].number + 24)
      var style = item["style"]
      style["locked"] = .bool(false)
      let isSection = item["content"]["type"].string == "section"
      do {
        let copy = try await store.add(.object(["content": item["content"], "style": style, "frame": frame,
                                               "z": isSection ? item["z"] : .number(z)]))
        push(.add([copy.id]))
        ids.insert(copy.id)
        if !isSection { z += 1 }
      } catch { self.error = error.localizedDescription; break }
    }
    if !ids.isEmpty { select(ids) }
  }

  func toggleLock() async {
    let list = selectedItems
    let locked = !list.allSatisfy(BoardEditContent.isLocked)
    await applyPatches(list.map {
      var style = $0["style"]
      style["locked"] = .bool(locked)
      return ($0.id, .object(["style": style]))
    })
  }

  func deleteSelected() async {
    await deleteItems(selectedItems.map(\.id), showToast: true)
    select([])
  }

  func eraseStrokes(_ ids: [String]) async {
    let targets = Set(store.activeItems.filter(BoardDrawingInteraction.canErase).map(\.id))
    await deleteItems(ids.filter(targets.contains), showToast: false)
  }

  private func deleteItems(_ ids: [String], showToast: Bool) async {
    var completed: [String] = []
    for id in ids {
      do { try await store.delete(id); completed.append(id) }
      catch { self.error = error.localizedDescription; break }
    }
    if !completed.isEmpty {
      push(.delete(completed))
      guard showToast else { return }
      deletedToastIDs = completed
      deletionToast = completed.count == 1 ? "已删除" : "已删除 \(completed.count) 个对象"
      toastTask?.cancel()
      toastTask = Task { [weak self] in
        try? await Task.sleep(for: .seconds(5))
        guard !Task.isCancelled else { return }
        self?.deletionToast = nil
      }
    }
  }

  func undoDeletion() async {
    for id in deletedToastIDs { await restore(id) }
    deletionToast = nil
    toastTask?.cancel()
  }

  func restore(_ id: String) async {
    do { try await store.restore(id) }
    catch { self.error = error.localizedDescription }
  }

  func undo() async {
    guard let entry = undoStack.popLast() else { return }
    redoStack.append(entry)
    select([])
    _ = await runHistory(entry, undo: true)
  }

  func redo() async {
    guard let entry = redoStack.popLast() else { return }
    undoStack.append(entry)
    _ = await runHistory(entry, undo: false)
  }

  private func runHistory(_ entry: History, undo: Bool) async -> Bool {
    do {
      switch entry {
      case .patch(let changes):
        for change in changes { try await store.patch(change.id, undo ? change.before : change.after, replaceStyle: undo) }
      case .add(let ids):
        for id in ids {
          if undo { try await store.delete(id) } else { try await store.restore(id) }
        }
      case .delete(let ids):
        for id in ids {
          if undo { try await store.restore(id) } else { try await store.delete(id) }
        }
      }
      return true
    } catch { self.error = error.localizedDescription; return false }
  }

  func commitContent(_ id: String, content: JSON, noteFontSize: String? = nil) async {
    guard let item = store.activeItems.first(where: { $0.id == id }), !BoardEditContent.isLocked(item) else { return }
    if content["type"].string == "text" && content["text"].string.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty {
      do {
        try await store.delete(id)
        undoStack.removeAll { if case .add(let ids) = $0 { return ids == [id] }; return false }
        redoStack.removeAll { if case .add(let ids) = $0 { return ids == [id] }; return false }
        select([])
      } catch { self.error = error.localizedDescription }
      return
    }
    var patch: [String: JSON] = [:]
    if item["content"] != content { patch["content"] = content }
    var measuredItem = item
    if let noteFontSize, item["style"]["fontSize"].string != noteFontSize {
      var style = item["style"].dictionary
      style["fontSize"] = .string(noteFontSize)
      measuredItem["style"] = .object(style)
      patch["style"] = measuredItem["style"]
    }
    let frame = BoardEditContent.reflow(measuredItem, content: content)
    if frame != item["frame"] { patch["frame"] = frame }
    if !patch.isEmpty { await applyPatches([(id, .object(patch))]) }
  }

  func toggleNoteChecklist(_ item: JSON, index: Int) async {
    guard let latest = store.activeItems.first(where: { $0.id == item.id }), !BoardEditContent.isLocked(latest),
          let html = BoardNoteDocument.togglingChecklist(index, in: BoardNoteTypography.source(latest["content"]))
    else { return }
    let content = BoardNoteTypography.content(html)
    await applyPatches([(item.id, .object(["content": content]))])
  }

  func toggleTodo(_ item: JSON, rowID: String) async {
    guard let latest = store.activeItems.first(where: { $0.id == item.id }), !BoardEditContent.isLocked(latest) else { return }
    var content = latest["content"]
    content["items"] = .array(content["items"].array.map { row in
      guard row.id == rowID else { return row }
      var updated = row
      updated["done"] = .bool(!row["done"].bool)
      return updated
    })
    await commitContent(latest.id, content: content)
  }

  func wrapInSection() async {
    let list = selectedItems.filter { $0["content"]["type"].string != "section" }
    guard let bounds = BoardEditGeometry.groupBounds(list.map { BoardEditFrame($0["frame"]) }) else { return }
    var data = BoardEditContent.template(type: "section", color: "blue")
    data["frame"] = .object(["x": .number(BoardEditContent.rounded(bounds.minX - 40)),
                              "y": .number(BoardEditContent.rounded(bounds.minY - 64)),
                              "w": .number(BoardEditContent.rounded(bounds.width + 80)),
                              "h": .number(BoardEditContent.rounded(bounds.height + 104)), "scale": .number(1)])
    data["z"] = .number(BoardViewport.bottomZ(store.activeItems))
    await create(data, edit: true)
  }
}
