import SwiftUI
import UIKit

struct BoardEmojiPicker: View {
  @Environment(\.dismiss) private var dismiss
  @State private var query = ""
  @State private var group = "smileys"
  @AppStorage("journey.recentEmoji") private var recentJSON = "[]"
  let onChoose: (String) -> Void
  let onSticker: (JSON) -> Void

  private static let data: JSON = {
    guard let asset = NSDataAsset(name: "BoardEmoji"), let data = try? JSONDecoder().decode(JSON.self, from: asset.data) else { return .null }
    return data
  }()
  private var recent: [String] {
    (try? JSONDecoder().decode([String].self, from: Data(recentJSON.utf8))) ?? []
  }
  private var groups: [JSON] { Self.data["groups"].array }
  private var shown: [String] {
    let query = query.trimmingCharacters(in: .whitespacesAndNewlines).lowercased()
    if !query.isEmpty { return Self.search(query, data: Self.data) }
    if group == "recent" { return recent }
    return (groups.first { $0["id"].string == group } ?? groups.first)?["items"].array.map { $0.array[0].string } ?? []
  }

  var body: some View {
    VStack(spacing: 12) {
      TextField("搜索表情", text: $query)
        .textFieldStyle(.roundedBorder).padding(.horizontal)
        .accessibilityIdentifier("board.emoji.search")
      if query.isEmpty {
        ScrollView(.horizontal) {
          HStack {
            if !recent.isEmpty { groupButton(id: "recent", title: "最近", icon: "🕘") }
            ForEach(groups) { group in
              groupButton(id: group.id, title: group["label"].string, icon: group["icon"].string)
            }
          }.padding(.horizontal)
        }
      }
      ScrollView {
        if query.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty {
          BoardAccountStickerSection { sticker in onSticker(sticker); dismiss() }
            .padding(.bottom, 16)
        }
        LazyVGrid(columns: [GridItem(.adaptive(minimum: 46))], spacing: 8) {
          ForEach(shown, id: \.self) { char in
            Button {
              recentJSON = String(data: (try? JSONEncoder().encode(Array(([char] + recent.filter { $0 != char }).prefix(24)))) ?? Data("[]".utf8), encoding: .utf8) ?? "[]"
              onChoose(char)
              dismiss()
            } label: { Text(char).font(.system(size: 30)).frame(minWidth: 44, minHeight: 44) }
              .buttonStyle(.plain)
              .accessibilityLabel(Self.name(char, data: Self.data))
              .accessibilityIdentifier("board.emoji." + char)
          }
        }.padding(.horizontal)
        if shown.isEmpty { Text("没有找到表情").foregroundStyle(.secondary).padding() }
      }
    }
    .padding(.top, 12)
    .navigationTitle("表情")
    .navigationBarTitleDisplayMode(.inline)
  }

  private func groupButton(id: String, title: String, icon: String) -> some View {
    Button { group = id } label: {
      VStack(spacing: 4) { Text(icon).font(.title3); Text(title).font(.caption) }
        .padding(8).background(group == id ? Color.accentColor.opacity(0.15) : .clear, in: RoundedRectangle(cornerRadius: 10))
    }.buttonStyle(.plain).accessibilityLabel(title).accessibilityAddTraits(group == id ? .isSelected : [])
  }

  static func search(_ query: String, data: JSON) -> [String] {
    let groups = data["groups"].array
    let keywords = data["keywords"].dictionary
    var result: [String] = []
    var seen: Set<String> = []
    func push(_ char: String) { if seen.insert(char).inserted { result.append(char) } }
    if let exact = keywords[query] { exact.string.map(String.init).forEach(push) }
    for group in groups where group["label"].string.contains(query) || query.contains(group["label"].string) {
      group["items"].array.forEach { push($0.array[0].string) }
    }
    let keys = data["keywordOrder"].array.map(\.string).enumerated().sorted { left, right in
      left.element.utf16.count == right.element.utf16.count ? left.offset < right.offset : left.element.utf16.count > right.element.utf16.count
    }.map(\.element)
    for key in keys where key != query && (key.contains(query) || query.contains(key)) {
      keywords[key]!.string.map(String.init).forEach(push)
    }
    for group in groups {
      for entry in group["items"].array where entry.array[1].string.contains(query) { push(entry.array[0].string) }
    }
    return Array(result.prefix(160))
  }

  private static func name(_ char: String, data: JSON) -> String {
    for group in data["groups"].array {
      if let entry = group["items"].array.first(where: { $0.array[0].string == char }) { return "\(char)，\(entry.array[1].string)" }
    }
    return char
  }
}
