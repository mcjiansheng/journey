import SwiftUI

struct PlaceInformationView<Actions: View>: View {
  let place: JSON
  @ViewBuilder var actions: Actions
  @EnvironmentObject private var store: JourneyStore
  @Environment(\.journeyPalette) private var palette
  @State private var information: JSON = .null
  @State private var loading = false
  @State private var failed = false
  @State private var attempt = 0

  var body: some View {
    JourneyForm {
      Section {
        Text(place["name"].string).font(.title2)
        Text(place["address"].string).foregroundStyle(palette.muted)
      }
      detailSections
      actions
    }.task(id: "\(place["providerPlaceId"].string):\(attempt)") {
      information = .null
      failed = false
      let id = place["providerPlaceId"].string
      guard !id.isEmpty else { return }
      loading = true
      defer { loading = false }
      do {
        let result = try await PlaceInformationModel.fetch(id: id, store: store)
        try Task.checkCancellation()
        information = result ?? .null
      } catch {
        if !Task.isCancelled { failed = true }
      }
    }
  }

  @ViewBuilder private var detailSections: some View {
    if !information.isNull {
      let photo = information["photo"]
      if !photo.isNull || !information["type"].string.isEmpty || !information["openingHours"].string.isEmpty {
        Section {
          HStack(alignment: .top, spacing: 12) {
            if let url = URL(string: photo["url"].string), !photo.isNull {
              AsyncImage(url: url) { phase in
                if case .success(let image) = phase {
                  image.resizable().scaledToFill().frame(width: 88, height: 72).clipped()
                    .clipShape(RoundedRectangle(cornerRadius: 10))
                    .accessibilityLabel(photo["title"].string.isEmpty ? place["name"].string + "照片" : photo["title"].string)
                    .accessibilityIdentifier("place.photo")
                }
              }
            }
            VStack(alignment: .leading, spacing: 8) {
              if !information["type"].string.isEmpty {
                Text(information["type"].string).font(.subheadline).foregroundStyle(palette.muted)
                  .accessibilityIdentifier("place.type")
              }
              if !information["openingHours"].string.isEmpty {
                Label(information["openingHours"].string, systemImage: "clock")
                  .font(.subheadline).accessibilityIdentifier("place.hours")
              }
            }
          }.accessibilityIdentifier("place.information")
        }
      }
      if !information["introduction"].string.isEmpty {
        Section { Text(information["introduction"].string).font(.subheadline) }
      }
      if !information["telephone"].string.isEmpty {
        Section {
          if !information["telephoneUrl"].string.isEmpty,
            let url = URL(string: information["telephoneUrl"].string) {
            Link(destination: url) { Label(information["telephone"].string, systemImage: "phone") }
              .accessibilityIdentifier("place.telephone")
          } else {
            Label(information["telephone"].string, systemImage: "phone")
              .accessibilityIdentifier("place.telephone")
          }
        }
      }
      if !information["website"].string.isEmpty || !information["detailUrl"].string.isEmpty {
        Section {
          if let url = URL(string: information["website"].string), !information["website"].string.isEmpty {
            Link("地点网站", destination: url).accessibilityIdentifier("place.website")
          }
          if let url = URL(string: information["detailUrl"].string), !information["detailUrl"].string.isEmpty {
            Link("在高德地图查看", destination: url).accessibilityIdentifier("place.source")
          }
        }
      }
    }
    if loading { ProgressView("正在载入地点…") }
    if failed {
      Section {
        Text("地点资料暂时无法载入").foregroundStyle(palette.muted)
        Button("重试") { attempt += 1 }.accessibilityIdentifier("place.retry")
      }
    }
  }
}
