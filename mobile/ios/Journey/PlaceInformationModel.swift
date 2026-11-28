import Darwin
import Foundation

enum PlaceInformationModel {
  private static let whitespace = CharacterSet.whitespacesAndNewlines.union(CharacterSet(charactersIn: "\u{FEFF}"))

  static func text(_ value: JSON) -> String {
    value.string.trimmingCharacters(in: whitespace)
  }

  static func safeURL(_ value: JSON) -> String {
    let candidate = text(value)
    let pathEnd = candidate.firstIndex { $0 == "?" || $0 == "#" } ?? candidate.endIndex
    let specialURL = candidate[..<pathEnd].replacingOccurrences(of: "\\", with: "/") + candidate[pathEnd...]
    guard candidate.range(of: "^https?://", options: [.regularExpression, .caseInsensitive]) != nil,
      var components = URLComponents(string: specialURL),
      let host = components.host, !host.isEmpty,
      (components.user ?? "").isEmpty, (components.password ?? "").isEmpty
    else { return "" }
    if let port = components.port, !(0...65535).contains(port) { return "" }
    components.scheme = components.scheme?.lowercased()
    components.host = host.lowercased()
    let numericHost = host.hasSuffix(".") ? String(host.dropLast()) : host
    var address = in_addr()
    if inet_aton(numericHost, &address) == 1 {
      var buffer = [CChar](repeating: 0, count: Int(INET_ADDRSTRLEN))
      if inet_ntop(AF_INET, &address, &buffer, socklen_t(buffer.count)) != nil {
        components.host = String(cString: buffer)
      }
    }
    components.user = nil
    components.password = nil
    if (components.scheme == "https" && components.port == 443)
      || (components.scheme == "http" && components.port == 80) { components.port = nil }
    let path = components.percentEncodedPath.split(separator: "/", omittingEmptySubsequences: false).dropFirst()
    var segments: [String] = []
    for (index, segment) in path.enumerated() {
      let dots = segment.lowercased().replacingOccurrences(of: "%2e", with: ".")
      if dots == ".." {
        if !segments.isEmpty { segments.removeLast() }
      } else if dots != "." {
        segments.append(String(segment))
      }
      if (dots == "." || dots == "..") && index == path.count - 1 { segments.append("") }
    }
    components.percentEncodedPath = "/" + segments.joined(separator: "/")
    components.query = nil
    components.fragment = nil
    guard let base = components.url?.absoluteString else { return "" }
    let suffix = candidate[pathEnd...].split(separator: "#", maxSplits: 1, omittingEmptySubsequences: false)
    let query = suffix[0].hasPrefix("?")
      ? "?" + encodeURLSuffix(String(suffix[0].dropFirst()), excluding: "\"#<>'") : ""
    let fragment = suffix.count == 2 ? "#" + encodeURLSuffix(String(suffix[1]), excluding: "\"<>`") : ""
    return base + query + fragment
  }

  private static func encodeURLSuffix(_ value: String, excluding: String) -> String {
    let visibleASCII = String((0x21...0x7e).map { Character(UnicodeScalar($0)!) })
    let allowed = CharacterSet(charactersIn: visibleASCII).subtracting(CharacterSet(charactersIn: excluding))
    return value.addingPercentEncoding(withAllowedCharacters: allowed) ?? ""
  }

  private static func photoURL(_ value: JSON) -> String {
    let safe = safeURL(value)
    guard !safe.isEmpty, let url = URLComponents(string: safe) else { return "" }
    let host = url.host ?? ""
    if url.scheme == "http" && (host.hasSuffix(".amap.com") || host.hasSuffix(".autonavi.com")) {
      return safeURL(.string("https:" + safe.dropFirst(5)))
    }
    return safe
  }

  static func normalize(_ place: JSON = .object([:])) -> JSON {
    let detail = ["scenic", "dining", "cinema", "hotel"].map { place[$0] }.first { value in
      switch value { case .object, .array: return true; default: return false }
    } ?? .object([:])
    let photo = (place["photos"].array + detail["photos"].array).compactMap { value -> JSON? in
      let url = photoURL(value["url"])
      return url.isEmpty ? nil : .object(["url": .string(url), "title": .string(text(value["title"]))])
    }.first ?? .null
    let telephone = text(place["tel"])
    let firstTelephone = telephone.components(separatedBy: CharacterSet(charactersIn: ";,；，")).first?
      .trimmingCharacters(in: whitespace) ?? ""
    let callable = firstTelephone.range(of: "^\\+?[0-9\\s()-]{3,30}$", options: .regularExpression) != nil
    let telephoneURL = callable
      ? "tel:" + firstTelephone.replacingOccurrences(of: "[\\s()-]", with: "", options: .regularExpression) : ""
    let type = text(place["type"]).components(separatedBy: ";")
      .map { $0.trimmingCharacters(in: whitespace) }.filter { !$0.isEmpty }.last ?? ""
    let hours = [place["opentime2"], place["open_time"], detail["opentime"], detail["openingtime"]]
      .map(text).first { !$0.isEmpty } ?? ""
    let id = text(place["id"])
    let encodedID = id.addingPercentEncoding(
      withAllowedCharacters: CharacterSet(charactersIn: "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789-_.!~*'()")) ?? ""
    return .object([
      "type": .string(type), "photo": photo, "openingHours": .string(hours),
      "telephone": .string(telephone), "telephoneUrl": .string(telephoneURL),
      "website": .string(safeURL(place["website"])), "introduction": .string(text(detail["intro"])),
      "detailUrl": .string(id.isEmpty ? "" : "https://www.amap.com/place/" + encodedID),
    ])
  }

  // Match the JSAPI's conversion of the existing REST detail response.
  static func jsapiPlace(_ response: JSON) -> JSON? {
    guard let poi = response["pois"].array.first else { return nil }
    var result = poi
    result["opentime2"] = poi["biz_ext"]["opentime2"]
    result["open_time"] = poi["biz_ext"]["open_time"]
    let detail = poi["deep_info"]
    if ["scenic", "dining", "cinema", "hotel"].contains(detail["type"].string) {
      result[detail["type"].string] = detail
    }
    return result
  }

  @MainActor static func fetch(id: String, store: JourneyStore) async throws -> JSON? {
    let encoded = id.addingPercentEncoding(withAllowedCharacters: .urlQueryAllowed.subtracting(
      CharacterSet(charactersIn: "&+?#"))) ?? ""
    let response = try await store.api("/_AMapService/v3/place/detail?id=\(encoded)&extensions=all")
    guard response["status"].string == "1" else {
      throw APIError(message: "地点资料暂时无法载入")
    }
    return jsapiPlace(response).map(normalize)
  }
}
