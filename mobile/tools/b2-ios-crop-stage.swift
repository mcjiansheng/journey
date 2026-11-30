import AppKit

let args = CommandLine.arguments
guard args.count == 8, let source = NSImage(contentsOfFile: args[1]),
  let representation = source.representations.first,
  let x = Double(args[3]), let y = Double(args[4]),
  let width = Double(args[5]), let height = Double(args[6]),
  let screenWidth = Double(args[7])
else { fatalError("crop-stage.swift input.png output.png x y width height logical-screen-width") }
let scale = Double(representation.pixelsWide) / screenWidth
let image = source.cgImage(forProposedRect: nil, context: nil, hints: nil)!
let rect = CGRect(x: x * scale, y: y * scale, width: width * scale, height: height * scale).integral
guard let cropped = image.cropping(to: rect) else { fatalError("Stage crop is outside screenshot") }
let output = NSBitmapImageRep(cgImage: cropped)
try output.representation(using: .png, properties: [:])!.write(to: URL(fileURLWithPath: args[2]))
