import CoreImage.CIFilterBuiltins
import Foundation
import SwiftUI
import UIKit

/// Entry.jsx inviteCode, using URLSearchParams decoding for the invite parameter.
enum InviteCode {
  static func parse(_ input: String) -> String? {
    let text = input.trimmingCharacters(in: .whitespacesAndNewlines)
    guard let url = URLComponents(string: text), let scheme = url.scheme else { return text }
    if ["http", "https", "ftp"].contains(scheme.lowercased()), url.host?.isEmpty != false {
      return text
    }
    let query = url.percentEncodedQuery?.split(separator: "&", omittingEmptySubsequences: false) ?? []
    for field in query {
      let parts = field.split(separator: "=", maxSplits: 1, omittingEmptySubsequences: false)
      if let key = parts.first, queryValue(String(key)) == "invite" {
        let value = parts.count > 1 ? queryValue(String(parts[1])) : ""
        if !value.isEmpty { return value }
        break
      }
    }
    return url.percentEncodedPath.split(separator: "/").last.map(String.init)
  }

  static func pathComponent(_ code: String) -> String {
    code.addingPercentEncoding(
      withAllowedCharacters: CharacterSet(
        charactersIn: "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789-_.!~*'()"))!
  }

  private static func queryValue(_ value: String) -> String {
    let hexDigits = Set("0123456789ABCDEFabcdef".utf8)
    let bytes = Array(value.replacingOccurrences(of: "+", with: " ").utf8)
    var decoded: [UInt8] = []
    var index = 0
    while index < bytes.count {
      if bytes[index] == 37, index + 2 < bytes.count,
        hexDigits.contains(bytes[index + 1]), hexDigits.contains(bytes[index + 2]),
        let byte = UInt8(String(decoding: bytes[(index + 1)...(index + 2)], as: UTF8.self), radix: 16)
      {
        decoded.append(byte)
        index += 3
      } else {
        decoded.append(bytes[index])
        index += 1
      }
    }
    return String(decoding: decoded, as: UTF8.self)
  }
}

enum InviteQRCode {
  static func image(url: String) throws -> UIImage {
    let filter = CIFilter.qrCodeGenerator()
    filter.message = Data(url.utf8)
    filter.correctionLevel = "M"
    guard let code = filter.outputImage else { throw APIError(message: "邀请二维码生成失败") }
    let extent = code.extent.insetBy(dx: -4, dy: -4)
    let background = CIImage(color: .white).cropped(to: extent)
    let image = code.composited(over: background).transformed(by: CGAffineTransform(scaleX: 8, y: 8))
    guard let rendered = CIContext().createCGImage(image, from: image.extent) else {
      throw APIError(message: "邀请二维码生成失败")
    }
    return UIImage(cgImage: rendered)
  }
}

struct InviteQRCodeView: View {
  let url: String
  let tripName: String
  @State private var image: UIImage?
  @State private var error: String?

  var body: some View {
    Group {
      if let image {
        Image(uiImage: image).interpolation(.none).resizable().scaledToFit()
          .frame(width: 216, height: 216)
          .accessibilityLabel("加入 \(tripName) 的邀请二维码")
          .accessibilityIdentifier("invite.qr")
      } else if let error {
        Text(error).foregroundStyle(.red)
      } else {
        ProgressView().frame(width: 216, height: 216)
      }
    }.frame(maxWidth: .infinity).task(id: url) {
      do { image = try InviteQRCode.image(url: url); error = nil }
      catch { image = nil; self.error = error.localizedDescription }
    }
  }
}
