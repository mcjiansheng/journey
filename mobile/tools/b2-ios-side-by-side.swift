// Puts two screenshots next to each other at the same height, labelled.
// Usage: swift side-by-side.swift <left.png> <left label> <right.png> <right label> <out.png>
import AppKit

let a = CommandLine.arguments
guard a.count == 6, let left = NSImage(contentsOfFile: a[1]), let right = NSImage(contentsOfFile: a[3])
else { fatalError("usage: side-by-side.swift left.png label right.png label out.png") }
func pixels(_ image: NSImage) -> NSSize {
  let rep = image.representations.first!
  return NSSize(width: rep.pixelsWide, height: rep.pixelsHigh)
}
let height: CGFloat = 2400, gap: CGFloat = 60, top: CGFloat = 110
let sizes = [left, right].map { image -> NSSize in
  let p = pixels(image)
  return NSSize(width: p.width * height / p.height, height: height)
}
let width = sizes[0].width + sizes[1].width + gap * 3
let canvas = NSBitmapImageRep(
  bitmapDataPlanes: nil, pixelsWide: Int(width), pixelsHigh: Int(height + top + gap),
  bitsPerSample: 8, samplesPerPixel: 4, hasAlpha: true, isPlanar: false, colorSpaceName: .deviceRGB,
  bytesPerRow: 0, bitsPerPixel: 0)!
NSGraphicsContext.saveGraphicsState()
NSGraphicsContext.current = NSGraphicsContext(bitmapImageRep: canvas)
NSColor(white: 0.5, alpha: 1).setFill()
NSRect(x: 0, y: 0, width: width, height: height + top + gap).fill()
var x = gap
for (index, image) in [left, right].enumerated() {
  image.draw(in: NSRect(x: x, y: gap / 2, width: sizes[index].width, height: height))
  let label = a[index == 0 ? 2 : 4] as NSString
  label.draw(
    at: NSPoint(x: x, y: height + gap / 2 + 20),
    withAttributes: [.font: NSFont.boldSystemFont(ofSize: 64), .foregroundColor: NSColor.white])
  x += sizes[index].width + gap
}
NSGraphicsContext.restoreGraphicsState()
try! canvas.representation(using: .png, properties: [:])!.write(to: URL(fileURLWithPath: a[5]))
print("wrote \(a[5])")
