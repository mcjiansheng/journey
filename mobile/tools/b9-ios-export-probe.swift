// Reads exported board PNGs for the B9 acceptance.
// Usage: swift b9-ios-export-probe.swift <image.png> < probes.json
//   probes: { samples: [{ name, x, y }], regions: [{ name, x, y, w, h, reference, threshold }] } in pixels;
//   prints each sample's sRGB colour and distance from the other samples, and for each region the
//   number of pixels farther than `threshold` from the `reference` sample (for example note text on paper).
// Usage: swift b9-ios-export-probe.swift --compare <a.png> <b.png>
//   prints the mean and largest per-channel difference over every 4th pixel of two same-size images.
import CoreGraphics
import Foundation
import ImageIO

struct Pixels {
  let width: Int
  let height: Int
  let bytes: [UInt8]

  init(_ path: String) {
    guard let source = CGImageSourceCreateWithURL(URL(fileURLWithPath: path) as CFURL, nil),
      let image = CGImageSourceCreateImageAtIndex(source, 0, nil)
    else { fatalError("Cannot read \(path)") }
    width = image.width
    height = image.height
    var data = [UInt8](repeating: 0, count: width * height * 4)
    let (w, h) = (width, height)
    data.withUnsafeMutableBytes { buffer in
      let context = CGContext(
        data: buffer.baseAddress, width: w, height: h, bitsPerComponent: 8, bytesPerRow: w * 4,
        space: CGColorSpace(name: CGColorSpace.sRGB)!,
        bitmapInfo: CGImageAlphaInfo.premultipliedLast.rawValue)!
      context.draw(image, in: CGRect(x: 0, y: 0, width: w, height: h))
    }
    bytes = data
  }

  func rgb(_ x: Int, _ y: Int) -> [Double] {
    let px = min(max(0, x), width - 1)
    let py = min(max(0, y), height - 1)
    let index = (py * width + px) * 4
    return [Double(bytes[index]), Double(bytes[index + 1]), Double(bytes[index + 2])]
  }
}

func distance(_ a: [Double], _ b: [Double]) -> Double {
  zip(a, b).map { ($0 - $1) * ($0 - $1) }.reduce(0, +).squareRoot()
}
func number(_ value: Any?) -> Double { (value as? NSNumber)?.doubleValue ?? 0 }
func emit(_ value: Any) {
  let data = try! JSONSerialization.data(withJSONObject: value, options: [.prettyPrinted, .sortedKeys])
  FileHandle.standardOutput.write(data)
}

let arguments = CommandLine.arguments
if arguments.count == 4, arguments[1] == "--compare" {
  let a = Pixels(arguments[2])
  let b = Pixels(arguments[3])
  guard a.width == b.width, a.height == b.height else { fatalError("Different sizes") }
  var total = 0.0
  var largest = 0.0
  var count = 0
  for y in stride(from: 0, to: a.height, by: 4) {
    for x in stride(from: 0, to: a.width, by: 4) {
      for (p, q) in zip(a.rgb(x, y), b.rgb(x, y)) {
        total += abs(p - q)
        largest = max(largest, abs(p - q))
        count += 1
      }
    }
  }
  emit(["width": a.width, "height": a.height, "step": 4, "mean": total / Double(count), "max": largest])
  exit(0)
}

guard arguments.count == 2,
  let probes = try JSONSerialization.jsonObject(with: FileHandle.standardInput.readDataToEndOfFile())
    as? [String: Any]
else { fatalError("usage: b9-ios-export-probe.swift image.png < probes.json") }
let pixels = Pixels(arguments[1])
var colors: [String: [Double]] = [:]
for sample in probes["samples"] as? [[String: Any]] ?? [] {
  colors[sample["name"] as! String] = pixels.rgb(Int(number(sample["x"]).rounded()), Int(number(sample["y"]).rounded()))
}
var samples: [String: Any] = [:]
for (name, rgb) in colors {
  samples[name] = [
    "rgb": rgb.map(Int.init),
    "hex": String(format: "#%02x%02x%02x", Int(rgb[0]), Int(rgb[1]), Int(rgb[2])),
    "distanceFrom": colors.filter { $0.key != name }.mapValues { distance(rgb, $0) },
  ]
}
var regions: [String: Any] = [:]
for region in probes["regions"] as? [[String: Any]] ?? [] {
  let reference = colors[region["reference"] as! String]!
  let threshold = number(region["threshold"])
  let x0 = Int(number(region["x"])), y0 = Int(number(region["y"]))
  let x1 = x0 + Int(number(region["w"])), y1 = y0 + Int(number(region["h"]))
  var count = 0
  for y in max(0, y0)..<min(pixels.height, y1) {
    for x in max(0, x0)..<min(pixels.width, x1) where distance(pixels.rgb(x, y), reference) > threshold {
      count += 1
    }
  }
  regions[region["name"] as! String] = ["count": count, "pixels": (x1 - x0) * (y1 - y0)]
}
emit(["width": pixels.width, "height": pixels.height, "samples": samples, "regions": regions])
