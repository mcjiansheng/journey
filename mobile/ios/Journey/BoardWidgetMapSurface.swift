import SwiftUI

struct BoardWidgetMapSurface: View {
  @Environment(\.colorScheme) private var colorScheme
  @Environment(\.journeyPalette) private var palette
  @Environment(\.boardImageExportResources) private var exportResources
  @StateObject private var imagery = BoardWidgetMapImagery()
  @ObservedObject private var connectivity = BoardWidgetMapConnectivity.shared
  let seed: String
  let width: Double
  let height: Double
  let stops: [JSON]
  let legs: [JSON]
  let box: CGRect?
  let location: [Double]?
  let anchor: CGPoint?
  let style: String
  let zoom: CGFloat
  let baseURL: String

  private var located: [JSON] { stops.filter { !$0["lng"].isNull && !$0["lat"].isNull } }
  private var view: JSON {
    if let location {
      let pin = anchor ?? CGPoint(x: width / 2, y: height / 2)
      return BoardWidgetGeometry.geoFit(
        [location], box: CGRect(x: pin.x, y: pin.y, width: 0, height: 0), width: width,
        height: height, singleZoom: 16)
    }
    if let box, !located.isEmpty {
      return BoardWidgetGeometry.geoFit(
        located.map { [$0["lng"].number, $0["lat"].number] }, box: box, width: width, height: height
      )
    }
    return .null
  }
  /// An export loads the real map whatever the zoom (Board.jsx `mapDetail`).
  private var exportMap: BoardImageExportResources.Map? {
    exportResources?.maps[
      BoardImageExportResources.mapKey(view: view, width: width, height: height, style: style)]
  }
  private var layer: BoardWidgetMapImagery.ImageLayer {
    exportResources == nil ? imagery.layer : exportMap?.layer ?? .sketch
  }
  private var fallback: Bool { exportResources == nil ? imagery.fallback : exportMap?.fallback ?? false }
  private var detailed: Bool { exportResources != nil || zoom >= 0.4 }
  private var real: Bool {
    switch layer {
    case .sketch: return false
    default: return true
    }
  }
  private var requestID: String {
    "\(view["lng"].number)|\(view["lat"].number)|\(view["zoom"].number)|\(width)|\(height)|\(style)|\(zoom >= 0.4)|\(connectivity.online)|\(baseURL)"
  }

  var body: some View {
    if let collector = exportResources?.collector, !view.isNull, style != "sketch" {
      let _ = collector.map(view: view, width: width, height: height, style: style)
    }
    ZStack(alignment: .topLeading) {
      mapLayer
      routeOverlay
      if (fallback || !connectivity.online) && detailed && !view.isNull
        && style != "sketch"
      {
        Text(connectivity.online ? "地图未载入" : "离线").font(.system(size: 9, weight: .medium))
          .foregroundStyle(palette.muted)
          .padding(.horizontal, 6).padding(.vertical, 3).background(
            palette.surface.opacity(0.85), in: Capsule()
          )
          .padding(8).frame(width: width, height: height, alignment: .bottomTrailing)
      }
    }
    .frame(width: width, height: height).clipped().allowsHitTesting(false)
    .task(id: requestID) {
      await imagery.load(
        view: view, width: width, height: height, style: style, baseURL: baseURL,
        enabled: zoom >= 0.4 && connectivity.online)
    }
  }

  @ViewBuilder private var mapLayer: some View {
    Group {
      switch layer {
      case .sketch:
        Canvas { context, _ in
          context.fill(
            Path(CGRect(x: 0, y: 0, width: width, height: height)), with: .color(mapColor("land")))
          let sketch = BoardWidgetGeometry.sketch(seed, width: width, height: height)
          context.translateBy(x: width / 2, y: height / 2)
          context.rotate(by: .degrees(Double(BoardWidgetGeometry.fixed(sketch.angle, digits: 1))!))
          context.translateBy(x: -width / 2, y: -height / 2)
          for element in sketch.elements {
            switch element {
            case .rectangle(let x, let y, let w, let h):
              context.fill(
                Path(roundedRect: CGRect(x: x, y: y, width: w, height: h), cornerRadius: 5),
                with: .color(mapColor("block")))
            case .park(let path):
              context.fill(BoardWidgetMapPath.path(path), with: .color(mapColor("park")))
            case .line(let path, let token, let width):
              let color =
                token == "map-road"
                ? mapColor("road") : token == "map-water" ? mapColor("water") : mapColor("major")
              context.stroke(
                BoardWidgetMapPath.path(path), with: .color(color),
                style: StrokeStyle(lineWidth: width, lineCap: token == "map-water" ? .round : .butt)
              )
            }
          }
        }
      case .image(let image): Image(uiImage: image).resizable().frame(width: width, height: height)
      case .tiles(let tiles):
        ZStack(alignment: .topLeading) {
          mapColor("land")
          ForEach(tiles) { tile in
            Image(uiImage: tile.image).resizable().frame(
              width: tile.frame.width, height: tile.frame.height
            )
            .position(x: tile.frame.midX, y: tile.frame.midY)
          }
        }
      }
    }
    .saturation(
      real && style == "light"
        ? 0.1 : real && style == "dark" ? 0.6 : real && colorScheme == .dark ? 0.85 : 1
    )
    .brightness(
      real && style == "light"
        ? 0.06 : real && style == "dark" ? -0.05 : real && colorScheme == .dark ? -0.2 : 0
    )
    .contrast(real && style == "light" ? 0.9 : real && style == "dark" ? 0.92 : 1)
    .overlay {
      if real && style == "dark" {
        Color.white.opacity(0.92).blendMode(.difference)
      }
    }
    .hueRotation(.degrees(real && style == "dark" ? 180 : 0))
  }

  private func mapColor(_ token: String) -> Color {
    let light = [
      "land": "#f3f3f0", "block": "#e8e8e4", "road": "#ffffff", "major": "#ecebe4",
      "water": "#d9e3e9", "park": "#e2e8df",
    ]
    let dark = [
      "land": "#232f45", "block": "#28364f", "road": "#3b4a66", "major": "#55647f",
      "water": "#1b3f7c", "park": "#1f4b3c",
    ]
    let colors = [
      "land": palette.mapLand, "block": palette.mapBlock, "road": palette.mapRoad,
      "major": palette.mapMajor, "water": palette.mapWater, "park": palette.mapPark,
    ]
    let fallback = colors[token] ?? palette.mapLand
    if style == "light" { return BoardWidgetMapCard.color(light[token] ?? "", fallback: fallback) }
    if style == "dark" { return BoardWidgetMapCard.color(dark[token] ?? "", fallback: fallback) }
    return fallback
  }

  private func projected(_ points: [[Double]]) -> [[Double]] {
    real
      ? BoardWidgetGeometry.geoProject(points, view: view, width: width, height: height)
      : BoardWidgetGeometry.project(
        points, box: box ?? CGRect(x: 0, y: 0, width: width, height: height))
  }

  private var routeOverlay: some View {
    let positions = projected(located.map { [$0["lng"].number, $0["lat"].number] })
    let byID = Dictionary(uniqueKeysWithValues: zip(located, positions).map { ($0.id, $1) })
    return ZStack(alignment: .topLeading) {
      Canvas { context, _ in
        for leg in legs {
          guard let from = byID[leg["fromId"].string], let to = byID[leg["toId"].string] else {
            continue
          }
          var path = Path()
          if leg["path"].array.count > 1 {
            let points = projected(leg["path"].array.map { $0.array.map(\.number) })
            if let first = points.first {
              path.move(to: CGPoint(x: first[0], y: first[1]))
              for point in points.dropFirst() {
                path.addLine(to: CGPoint(x: point[0], y: point[1]))
              }
            }
          } else {
            path.move(to: CGPoint(x: from[0], y: from[1]))
            path.addQuadCurve(
              to: CGPoint(x: to[0], y: to[1]),
              control: CGPoint(
                x: (from[0] + to[0]) / 2 + (to[1] - from[1]) * 0.18,
                y: (from[1] + to[1]) / 2 - (to[0] - from[0]) * 0.18))
          }
          let dash: [CGFloat] = leg["hasRoute"].bool ? [] : [1, 7]
          context.stroke(
            path, with: .color(.white.opacity(0.9)),
            style: StrokeStyle(lineWidth: 7, lineCap: .round, dash: dash))
          context.stroke(
            path, with: .color(palette.accent),
            style: StrokeStyle(lineWidth: 3.5, lineCap: .round, dash: dash))
        }
      }
      ForEach(Array(zip(located, positions).enumerated()), id: \.offset) { _, pair in
        let stop = pair.0
        let point = pair.1
        Text(BoardWidgetGeometry.fixed(stop["n"].number)).font(.system(size: 11, weight: .heavy))
          .foregroundStyle(Color(red: 0.06, green: 0.08, blue: 0.1))
          .frame(width: 22, height: 22).background(
            BoardWidgetMapCard.color(stop["sky"]["c"].string, fallback: palette.accent),
            in: Circle()
          )
          .overlay { Circle().strokeBorder(.white, lineWidth: 2.5) }.shadow(
            color: .black.opacity(0.25), radius: 2, y: 2
          )
          .position(x: point[0], y: point[1])
      }
    }
  }
}
