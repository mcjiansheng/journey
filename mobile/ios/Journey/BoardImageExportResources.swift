import SwiftUI
import UIKit

/// Content the export render draws in place of pictures and maps that normally load
/// asynchronously. `ImageRenderer` evaluates views once and never runs their tasks, so the
/// export renders twice: a listing pass with a collector records every picture and map window
/// the board shows, and the final pass draws them from here.
struct BoardImageExportResources {
  /// Output pixels per board point; pictures are decoded for this size.
  var scale: CGFloat
  var photos: [String: CGImage] = [:]
  var maps: [String: Map] = [:]
  var collector: BoardImageExportCollector?

  struct Map {
    let layer: BoardWidgetMapImagery.ImageLayer
    let fallback: Bool
  }

  static func photoKey(_ request: BoardMediaRequest) -> String {
    (request.url?.absoluteString ?? "") + "|" + String(request.maxPixelSize)
  }

  static func mapKey(view: JSON, width: Double, height: Double, style: String) -> String {
    "\(view["lng"].number)|\(view["lat"].number)|\(view["zoom"].number)|\(width)|\(height)|\(style)"
  }
}

/// What the listing pass of an export saw.
@MainActor final class BoardImageExportCollector {
  struct Photo {
    let key: String
    let request: BoardMediaRequest
    let content: JSON
  }
  struct MapWindow {
    let key: String
    let view: JSON
    let width: Double
    let height: Double
    let style: String
  }

  private(set) var photos: [String: Photo] = [:]
  private(set) var maps: [String: MapWindow] = [:]

  func photo(_ request: BoardMediaRequest, content: JSON) {
    let key = BoardImageExportResources.photoKey(request)
    if photos[key] == nil { photos[key] = Photo(key: key, request: request, content: content) }
  }

  func map(view: JSON, width: Double, height: Double, style: String) {
    let key = BoardImageExportResources.mapKey(view: view, width: width, height: height, style: style)
    if maps[key] == nil {
      maps[key] = MapWindow(key: key, view: view, width: width, height: height, style: style)
    }
  }
}

/// Keeps the frame each GIF shows now, so the export carries the frame on screen
/// (board-export.js `imageData`) without restarting its decoder.
@MainActor final class BoardImageExportCapture {
  private var photos: [String: CGImage] = [:]

  func record(_ image: CGImage?, content: JSON) {
    guard BoardMediaRequest.isGIF(content), let image else { return }
    photos[BoardMediaRequest.assetKey(content)] = image
  }

  func image(for content: JSON) -> CGImage? {
    photos[BoardMediaRequest.assetKey(content)]
  }
}

private struct BoardImageExportResourcesKey: EnvironmentKey {
  static let defaultValue: BoardImageExportResources? = nil
}
private struct BoardImageExportCaptureKey: EnvironmentKey {
  static let defaultValue: BoardImageExportCapture? = nil
}

extension EnvironmentValues {
  /// Set only while a board is rendered for export.
  var boardImageExportResources: BoardImageExportResources? {
    get { self[BoardImageExportResourcesKey.self] }
    set { self[BoardImageExportResourcesKey.self] = newValue }
  }
  var boardImageExportCapture: BoardImageExportCapture? {
    get { self[BoardImageExportCaptureKey.self] }
    set { self[BoardImageExportCaptureKey.self] = newValue }
  }
}
