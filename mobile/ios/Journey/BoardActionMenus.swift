import SwiftUI

struct BoardActionMenus: View {
  @Environment(\.journeyPalette) private var palette
  @ObservedObject var session: BoardEditSession
  @Binding var popupVisible: Bool
  @State private var popup: String?
  let bounds: CGRect
  let stage: CGSize
  var context = false
  var close: () -> Void = {}
  let align: (String) -> Void
  let onOpen: (BoardWidgetDestination) -> Void
  let onSchedule: (JSON) -> Void
  let onGalleryAdd: (JSON) -> Void
  let onSaveSticker: (JSON) -> Void

  private var items: [JSON] { session.selectedItems }
  private var unlocked: [JSON] { session.unlockedItems }
  private var one: JSON? { items.count == 1 ? items.first : nil }
  private var allLocked: Bool { unlocked.isEmpty }
  private var canColor: Bool {
    !items.isEmpty && !allLocked
      && items.allSatisfy { BoardDisplay.colorableTypes.contains($0["content"]["type"].string) }
  }
  private var variants: [[String]] {
    guard let one, !allLocked else { return [] }
    return BoardDisplay.variantsFor(one) ?? []
  }
  private var mapLooks: [[String]] {
    if let one, !allLocked, one["content"]["type"].string == "widget",
       ["place", "places", "route"].contains(one["content"]["kind"].string) { return BoardDisplay.mapStyles }
    return []
  }
  private var frames: [[String]] {
    guard let one, !allLocked else { return [] }
    return BoardDisplay.framesFor(one) ?? []
  }
  private var hasStyles: Bool { !variants.isEmpty || !mapLooks.isEmpty || !frames.isEmpty }
  private var canAddGalleryPhoto: Bool {
    guard let one else { return false }
    return !allLocked && one["content"]["type"].string == "gallery"
      && one["content"]["images"].array.count < 30
  }
  private var canSaveSticker: Bool {
    guard let one else { return false }
    return one["content"]["type"].string == "image" && !one["content"]["assetId"].string.isEmpty
  }
  private var target: BoardWidgetDestination? { one.flatMap(BoardWidgetDestination.init) }
  private var canSchedule: Bool { one.map(BoardWidgetScheduling.canSchedule) == true }
  private var canWrap: Bool { !items.isEmpty && !items.contains { $0["content"]["type"].string == "section" } }
  private var canEdit: Bool { one.map(BoardEditContent.canEdit) == true && !allLocked }

  private let alignments = [
    ("left", "左对齐", "align.horizontal.left"), ("hcenter", "水平居中", "align.horizontal.center"),
    ("right", "右对齐", "align.horizontal.right"), ("top", "顶端对齐", "align.vertical.top"),
    ("vcenter", "垂直居中", "align.vertical.center"), ("bottom", "底端对齐", "align.vertical.bottom"),
    ("hspace", "水平等距", "distribute.horizontal.center"), ("vspace", "垂直等距", "distribute.vertical.center"),
  ]

  var body: some View {
    Group {
      if context { contextActions } else { overlayActions }
    }
    .onChange(of: popup) { _, value in popupVisible = value != nil }
    .onDisappear { if popup != nil { popupVisible = false } }
  }

  private var overlayActions: some View {
    let baseY = bounds.minY - 68
    let y = min(max(80, stage.height - 80), baseY >= 80 ? baseY : max(80, bounds.maxY + 42))
    let actionCount = (canEdit ? 1 : 0) + (canColor ? 1 : 0) + (hasStyles ? 1 : 0)
      + ((items.count > 1 && !allLocked) ? 1 : 0) + (canWrap ? 1 : 0) + (target != nil ? 1 : 0)
      + (canAddGalleryPhoto ? 1 : 0) + (canSaveSticker ? 1 : 0)
    let hasTop = actionCount > 0 || canSchedule
    let halfBar = CGFloat(actionCount) * 22 + (canSchedule ? 48 : 0) + 10
    let x = min(max(halfBar, bounds.midX), max(halfBar, stage.width - halfBar))
    let railX = bounds.maxX + 35 <= stage.width - 26 ? bounds.maxX + 35 : max(27, bounds.minX - 33)
    let railY = min(max(bounds.midY, 175), max(175, stage.height - 172))
    return ZStack(alignment: .topLeading) {
      if hasTop {
        HStack(spacing: 0) {
          if let one, canSchedule {
            Button("加入行程") { onSchedule(one) }
              .font(.subheadline.weight(.semibold)).padding(.horizontal, 10).frame(minHeight: 44)
              .buttonStyle(.plain).foregroundStyle(palette.accent).fixedSize()
              .accessibilityIdentifier("board.action.schedule")
          }
          if let target {
            icon(target.title, "arrow.up.right.square", "open") { onOpen(target) }
          }
          if let one, canEdit {
            icon(editTitle(one), "pencil", "edit") { session.beginEditing(one) }
          }
          if let one, canAddGalleryPhoto {
            icon("添加图片", "photo.badge.plus", "gallery-add") { onGalleryAdd(one) }
          }
          if let one, canSaveSticker {
            icon("收藏到我的表情", "heart", "save-sticker") { onSaveSticker(one) }
          }
          if canColor {
            menu("颜色", "paintpalette", "color") { self.colorChoices }
          }
          if hasStyles {
            menu("样式", "sparkles", "style") { self.styleChoices }
          }
          if items.count > 1, !allLocked {
            menu("对齐与分布", "align.horizontal.left", "align") { self.alignmentChoices }
          }
          if canWrap {
            icon("框进分区", "rectangle.dashed", "wrap") { Task { await session.wrapInSection() } }
          }
        }
        .padding(4).modifier(BoardMenuSurface()).boardInputExcluded()
        .position(x: x, y: y)
        .accessibilityElement(children: .contain)
        .accessibilityIdentifier("board.actions")
      }
      VStack(spacing: 0) {
        icon("置于顶层", "arrow.up.to.line", "front") { Task { await session.bringToFront() } }
        icon("置于底层", "arrow.down.to.line", "back") { Task { await session.sendToBack() } }
        icon("复制一份", "plus.square.on.square", "copy") { Task { await session.duplicate() } }
        icon(allLocked ? "解锁" : "锁定", allLocked ? "lock.open" : "lock", "lock") { Task { await session.toggleLock() } }
        icon("删除", "trash", "delete", role: .destructive) { Task { await session.deleteSelected() } }
      }
      .padding(4).modifier(BoardMenuSurface()).boardInputExcluded()
      .position(x: railX, y: railY)
      .accessibilityElement(children: .contain)
      .accessibilityIdentifier("board.arrangement")
    }
  }

  private var contextActions: some View {
    VStack(alignment: .leading, spacing: 0) {
      if let one, canEdit {
        row(editTitle(one), "pencil") { session.beginEditing(one) }
      }
      if let one, canAddGalleryPhoto { row("添加图片", "photo.badge.plus") { onGalleryAdd(one) } }
      if let one, canSaveSticker { row("收藏到我的表情", "heart") { onSaveSticker(one) } }
      if let target { row(target.title, "arrow.up.right.square") { onOpen(target) } }
      if canColor || hasStyles {
        popupButton("context-style") {
          if canColor { Section("颜色") { self.colorChoices } }
          if hasStyles { Section("样式") { self.styleChoices } }
        } label: { contextLabel("外观与样式…", "paintpalette") }
      }
      row("复制一份", "plus.square.on.square") { Task { await session.duplicate() } }
      row("置于顶层", "arrow.up.to.line") { Task { await session.bringToFront() } }
      row("置于底层", "arrow.down.to.line") { Task { await session.sendToBack() } }
      if items.count > 1, !allLocked {
        popupButton("context-align") { self.alignmentChoices } label: { contextLabel("对齐", "align.horizontal.left") }
      }
      if canWrap {
        row("框进分区", "rectangle.dashed") { Task { await session.wrapInSection() } }
      }
      row(allLocked ? "解锁" : "锁定", allLocked ? "lock.open" : "lock") { Task { await session.toggleLock() } }
      Divider()
      row("删除", "trash", role: .destructive) { Task { await session.deleteSelected() } }
    }
    .buttonStyle(.plain)
  }

  @ViewBuilder private var alignmentChoices: some View {
    ForEach(alignments, id: \.0) { mode, title, symbol in
      Button(title, systemImage: symbol) { dismissPopup(); align(mode) }
        .accessibilityIdentifier("board.align." + mode)
        .disabled(unlocked.count < (mode.hasSuffix("space") ? 3 : 2))
    }
  }

  private var colorChoices: some View {
    ForEach(["yellow", "green", "blue", "pink", "purple", "gray"], id: \.self) { color in
      Button(BoardDisplay.noteNames[color] ?? color) { dismissPopup(); Task { await session.changeColor(color) } }
        .accessibilityIdentifier("board.color." + color)
    }
  }

  @ViewBuilder private var styleChoices: some View {
    ForEach(variants, id: \.self) { entry in
      Button(entry[1]) { dismissPopup(); Task { await session.changeStyle(.object(["variant": .string(entry[0])])) } }
        .accessibilityIdentifier("board.variant." + entry[0])
    }
    ForEach(frames, id: \.self) { entry in
      Button(entry[1]) { dismissPopup(); Task { await session.changeStyle(.object(["frameStyle": .string(entry[0])])) } }
        .accessibilityIdentifier("board.frame." + entry[0])
    }
    if !variants.isEmpty && !mapLooks.isEmpty { Divider() }
    ForEach(mapLooks, id: \.self) { entry in
      Button("地图：" + entry[1]) { dismissPopup(); Task { await session.changeStyle(.object(["mapStyle": .string(entry[0])])) } }
        .accessibilityIdentifier("board.mapStyle." + entry[0])
    }
  }

  private func editTitle(_ item: JSON) -> String {
    switch item["content"]["type"].string {
    case "gallery": "调整显示"
    case "todo": "编辑清单"
    case "section": "重命名分区"
    default: "编辑文字"
    }
  }

  private func icon(_ title: String, _ symbol: String, _ id: String,
                    role: ButtonRole? = nil, action: @escaping () -> Void) -> some View {
    Button(role: role, action: action) {
      Image(systemName: symbol).font(.subheadline.weight(.medium))
        .foregroundStyle(role == .destructive ? Color.red : palette.text)
        .frame(width: 44, height: 44).contentShape(Rectangle())
    }
    .buttonStyle(.plain)
    .accessibilityLabel(title)
    .accessibilityIdentifier("board.action." + id)
  }

  private func menu<Choices: View>(_ title: String, _ symbol: String, _ id: String,
                                  @ViewBuilder choices: @escaping () -> Choices) -> some View {
    popupButton(id, choices: choices) {
      Image(systemName: symbol).font(.subheadline.weight(.medium))
        .foregroundStyle(palette.text).frame(width: 44, height: 44).contentShape(Rectangle())
    }
    .accessibilityLabel(title)
    .accessibilityIdentifier("board.action." + id)
  }

  private func popupButton<Choices: View, Caption: View>(
    _ id: String, @ViewBuilder choices: @escaping () -> Choices, @ViewBuilder label: () -> Caption
  ) -> some View {
    Button { popup = id } label: { label() }
      .buttonStyle(.plain)
      .popover(isPresented: Binding(
        get: { popup == id }, set: { if !$0 { popup = nil } })) {
          VStack(alignment: .leading, spacing: 12) { choices() }
            .padding(16).frame(minWidth: 132, alignment: .leading)
            .presentationCompactAdaptation(.popover)
      }
  }

  private func dismissPopup() {
    popup = nil
    close()
  }

  private func row(_ title: String, _ symbol: String, role: ButtonRole? = nil, action: @escaping () -> Void) -> some View {
    Button(role: role) { close(); action() } label: { contextLabel(title, symbol) }
      .foregroundStyle(role == .destructive ? Color.red : palette.text)
  }

  private func contextLabel(_ title: String, _ symbol: String) -> some View {
    Label(title, systemImage: symbol).frame(maxWidth: .infinity, minHeight: 44, alignment: .leading)
      .padding(.horizontal, 12).contentShape(Rectangle())
  }
}

struct BoardMenuSurface: ViewModifier {
  @Environment(\.journeyPalette) private var palette

  func body(content: Content) -> some View {
    content
      .foregroundStyle(palette.text)
      .background(palette.surface, in: RoundedRectangle(cornerRadius: 16))
      .overlay { RoundedRectangle(cornerRadius: 16).strokeBorder(palette.border).allowsHitTesting(false) }
      .shadow(color: palette.shadow, radius: 8, y: 3)
  }
}
