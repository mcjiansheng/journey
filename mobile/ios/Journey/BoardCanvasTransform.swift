import SwiftUI

struct BoardSelectionShape {
  let frame: BoardEditFrame
  let anchors: [String]

  init?(items: [JSON], resizing: [String: BoardEditFrame] = [:], widgetSizes: [String: String] = [:]) {
    guard let first = items.first else { return nil }
    let corners = ["nw", "ne", "se", "sw"]
    if items.count == 1 {
      frame = resizing[first.id] ?? Self.displayFrame(first)
      guard !BoardEditContent.isLocked(first) else {
        anchors = []
        return
      }
      var item = first
      if let size = widgetSizes[item.id] { item["style"]["size"] = .string(size) }
      let type = item["content"]["type"].string
      let sides: [String] = switch type {
      case "widget": BoardWidgetRules.edgeHandles(item).map { "side-" + $0 }
      case "text": ["side-w", "side-e"]
      case "note", "todo", "section", "gallery": ["side-n", "side-e", "side-s", "side-w"]
      default: []
      }
      anchors = corners + sides + (type == "section" ? [] : ["rotate"])
    } else {
      guard let bounds = BoardEditGeometry.groupBounds(items.map({ resizing[$0.id] ?? BoardEditFrame($0["frame"]) }))
      else { return nil }
      frame = BoardEditFrame(x: bounds.minX, y: bounds.minY, w: bounds.width, h: bounds.height)
      anchors = items.allSatisfy(BoardEditContent.isLocked) ? [] : corners + ["rotate"]
    }
  }

  var bounds: CGRect { BoardEditGeometry.frameBounds(frame) }

  func point(for anchor: String, zoom: CGFloat) -> CGPoint {
    let edge = anchor.replacingOccurrences(of: "side-", with: "")
    let x = edge.contains("w") ? frame.x : edge.contains("e") && edge != "rotate" ? frame.x + frame.w : frame.center.x
    let y = edge == "rotate" ? frame.y - 32 / zoom
      : edge.contains("n") ? frame.y : edge.contains("s") ? frame.y + frame.h : frame.center.y
    return BoardEditGeometry.rotatePoint(CGPoint(x: x, y: y), center: frame.center, degrees: frame.rotation)
  }

  func handle(at screenPoint: CGPoint, viewport: BoardViewport) -> String? {
    anchors.compactMap { anchor -> (String, CGFloat)? in
      let location = viewport.toScreen(point(for: anchor, zoom: viewport.k))
      let dx = screenPoint.x - location.x
      let dy = screenPoint.y - location.y
      guard abs(dx) <= 22, abs(dy) <= 22 else { return nil }
      return (anchor, hypot(dx, dy))
    }.min { $0.1 < $1.1 }?.0
  }

  static func displayFrame(_ item: JSON) -> BoardEditFrame {
    var frame = BoardEditFrame(item["frame"])
    frame.rotation = BoardDisplay.itemRotation(item)
    return frame
  }

  static func hit(_ point: CGPoint, items: [JSON], zoom: CGFloat) -> JSON? {
    items.reversed().first { item in
      let frame = displayFrame(item)
      let local = BoardEditGeometry.toLocal(point, frame: frame)
      if item["content"]["type"].string == "section" {
        let edge = 8 / zoom
        let border = frame.rect.insetBy(dx: -edge, dy: -edge).contains(local)
          && !frame.rect.insetBy(dx: edge, dy: edge).contains(local)
        let title = CGRect(x: frame.x, y: frame.y - 36 / min(1, zoom / 0.75),
                           width: min(frame.w, max(96, CGFloat(item["content"]["title"].string.count) * 15 + 24)),
                           height: 36 / min(1, zoom / 0.75))
        return border || title.contains(local)
      }
      if item["content"]["type"].string == "stroke" {
        let stroke = BoardDisplay.strokeLook(
          tool: BoardDisplay.isHighlighter(item) ? "highlighter" : "pen",
          color: item["style"]["color"].string,
          size: item["style"]["size"].isNull ? nil : item["style"]["size"].number)
        let style = StrokeStyle(lineWidth: max(stroke.width, 12 / zoom), lineCap: .round, lineJoin: .round)
        let relative = CGPoint(x: local.x - frame.x, y: local.y - frame.y)
        return BoardStrokePath(item: item).path.strokedPath(style).contains(relative)
      }
      return frame.rect.contains(local)
    }
  }
}

struct BoardObjectTransform {
  enum Mode {
    case move(bounds: CGRect, targets: [CGRect])
    case handle(anchor: String, group: CGRect?)
  }

  let mode: Mode
  let start: CGPoint
  let items: [String: JSON]
  let frames: [String: BoardEditFrame]

  var anchor: String? {
    if case .handle(let anchor, _) = mode { return anchor }
    return nil
  }

  static func move(
    _ selected: [JSON], around items: [JSON], visible: CGRect, start: CGPoint
  ) -> Self? {
    var moving = selected.filter { !BoardEditContent.isLocked($0) }
    var ids = Set(moving.map(\.id))
    for section in moving where section["content"]["type"].string == "section" {
      let frame = BoardEditFrame(section["frame"])
      for item in items where !ids.contains(item.id) && !BoardEditContent.isLocked(item) {
        let bounds = BoardEditGeometry.frameBounds(BoardEditFrame(item["frame"]))
        if BoardEditGeometry.inSection(frame, bounds: bounds, isSection: item["content"]["type"].string == "section") {
          ids.insert(item.id)
          moving.append(item)
        }
      }
    }
    let frames = Dictionary(uniqueKeysWithValues: moving.map { ($0.id, BoardEditFrame($0["frame"])) })
    guard let bounds = BoardEditGeometry.groupBounds(Array(frames.values)) else { return nil }
    let targets = items.compactMap { item -> CGRect? in
      guard !ids.contains(item.id), item["content"]["type"].string != "stroke" else { return nil }
      let bounds = BoardEditGeometry.frameBounds(BoardEditFrame(item["frame"]))
      return BoardEditGeometry.intersects(bounds, visible) ? bounds : nil
    }
    return Self(mode: .move(bounds: bounds, targets: targets), start: start,
                items: Dictionary(uniqueKeysWithValues: moving.map { ($0.id, $0) }), frames: frames)
  }

  static func handle(_ anchor: String, selection: [JSON], start: CGPoint) -> Self? {
    let items = selection.filter { !BoardEditContent.isLocked($0) }
    guard !items.isEmpty else { return nil }
    let frames = Dictionary(uniqueKeysWithValues: items.map { item in
      (item.id, selection.count == 1 ? BoardSelectionShape.displayFrame(item) : BoardEditFrame(item["frame"]))
    })
    let group = selection.count == 1 ? nil : BoardEditGeometry.groupBounds(Array(frames.values))
    return Self(mode: .handle(anchor: anchor, group: group), start: start,
                items: Dictionary(uniqueKeysWithValues: items.map { ($0.id, $0) }), frames: frames)
  }

  @MainActor func preview(at point: CGPoint, zoom: CGFloat, snapping: Bool,
                          previousWidgetSizes: [String: String] = [:]) -> BoardTransformPreview {
    switch mode {
    case .move(let bounds, let targets):
      var dx = point.x - start.x
      var dy = point.y - start.y
      let guides: [BoardEditGeometry.Guide]
      if snapping {
        let snap = BoardEditGeometry.snapToGuides(bounds.offsetBy(dx: dx, dy: dy), others: targets,
                                                 threshold: 6 / zoom, near: 240 / zoom)
        dx += snap.dx
        dy += snap.dy
        guides = snap.guides
      } else {
        guides = []
      }
      let moved = frames.mapValues { frame in
        var next = frame
        next.x = BoardEditGeometry.round(frame.x + dx)
        next.y = BoardEditGeometry.round(frame.y + dy)
        return next
      }
      return BoardTransformPreview(frames: moved, guides: guides)
    case .handle(let anchor, let group):
      if let group {
        if anchor == "rotate" {
          let center = CGPoint(x: group.midX, y: group.midY)
          let delta = BoardEditGeometry.snapAngle(angleDelta(around: center, to: point))
          return BoardTransformPreview(
            frames: BoardEditGeometry.rotateFrames(frames, center: center, delta: delta), angle: delta)
        }
        let fixed = CGPoint(x: anchor.contains("w") ? group.maxX : group.minX,
                            y: anchor.contains("n") ? group.maxY : group.minY)
        return BoardTransformPreview(
          frames: BoardEditGeometry.groupScale(frames, items: items, bounds: group, fixed: fixed, point: point))
      }
      guard let (id, frame) = frames.first, let item = items[id] else { return BoardTransformPreview() }
      if anchor == "rotate" {
        var next = frame
        next.rotation = BoardEditGeometry.snapAngle(frame.rotation + angleDelta(around: frame.center, to: point))
        return BoardTransformPreview(frames: [id: next], angle: next.rotation)
      }
      if anchor.hasPrefix("side-") {
        let edge = String(anchor.suffix(1))
        if item["content"]["type"].string == "widget" {
          let draft = BoardWidgetResize.drag(item, frame: frame, point: point, edge: edge, previous: previousWidgetSizes[id])
          return BoardTransformPreview(frames: [id: draft.frame], widgetSizes: [id: draft.size])
        }
        if item["content"]["type"].string == "gallery" {
          let draft = BoardGalleryResize.drag(item, frame: frame, point: point, side: edge)
          return BoardTransformPreview(frames: [id: draft.frame], galleryRatios: [id: draft.ratio])
        }
        var next = BoardEditGeometry.sideResize(item, frame: frame, point: point, side: edge)
        if item["content"]["type"].string == "text" {
          var reflow = item
          reflow["frame"] = next.json
          reflow["style"]["autoWidth"] = .bool(false)
          next.h = BoardEditContent.reflow(reflow)["h"].number
        }
        return BoardTransformPreview(frames: [id: next])
      }
      return BoardTransformPreview(frames: [id: BoardEditGeometry.cornerResize(item, frame: frame, point: point, anchor: anchor)])
    }
  }

  private func angleDelta(around center: CGPoint, to point: CGPoint) -> CGFloat {
    BoardEditGeometry.handleAngle(center, point) - BoardEditGeometry.handleAngle(center, start)
  }

  static func patch(_ item: JSON, frame: BoardEditFrame, rotation: Bool, fixedTextWidth: Bool,
                    widgetSize: String? = nil, galleryRatio: String? = nil) -> JSON {
    let original = BoardEditFrame(item["frame"])
    var patch: JSON = .object(["frame": frame.json])
    if item["content"]["type"].string == "stroke", frame.w != original.w || frame.h != original.h {
      var content = item["content"]
      content["points"] = BoardEditGeometry.scaleStrokePoints(content["points"], from: original, to: frame)
      patch["content"] = content
    }
    var style = item["style"]
    if let widgetSize { style["size"] = .string(widgetSize) }
    if let galleryRatio { style["ratio"] = .string(galleryRatio) }
    if fixedTextWidth, item["content"]["type"].string == "text" {
      style["autoWidth"] = .bool(false)
    }
    if JSRules.truthy(style["tilt"]), rotation || frame.rotation != original.rotation {
      style["tilt"] = .number(0)
    }
    if style != item["style"] { patch["style"] = style }
    return patch
  }
}

struct BoardTransformPreview {
  var frames: [String: BoardEditFrame] = [:]
  var widgetSizes: [String: String] = [:]
  var galleryRatios: [String: String] = [:]
  var guides: [BoardEditGeometry.Guide] = []
  var angle: CGFloat?
}
