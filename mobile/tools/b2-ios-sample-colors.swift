import AppKit

let args = CommandLine.arguments
guard args.count == 3, let logicalWidth = Double(args[2]), let source = NSImage(contentsOfFile: args[1]),
  let image = source.cgImage(forProposedRect: nil, context: nil, hints: nil),
  let points = try JSONSerialization.jsonObject(with: FileHandle.standardInput.readDataToEndOfFile()) as? [[String: Any]]
else { fatalError("b2-ios-sample-colors.swift input.png logical-width < points.json") }
let bitmap = NSBitmapImageRep(cgImage: image)
let scale = Double(bitmap.pixelsWide) / logicalWidth
let results = try points.map { point -> [String: Any] in
  guard let name = point["name"] as? String,
    let x = point["x"] as? Double, let y = point["y"] as? Double,
    let expected = point["expected"] as? String
  else { throw CocoaError(.fileReadCorruptFile) }
  var channels = [Int](repeating: 0, count: bitmap.samplesPerPixel)
  bitmap.getPixel(&channels, atX: Int((x * scale).rounded()), y: Int((y * scale).rounded()))
  let actual = String(format: "#%02x%02x%02x", channels[0], channels[1], channels[2])
  return ["name": name, "x": x, "y": y, "expected": expected, "actual": actual, "matches": actual == expected]
}
let output = try JSONSerialization.data(withJSONObject: results, options: [.prettyPrinted, .sortedKeys])
FileHandle.standardOutput.write(output)
