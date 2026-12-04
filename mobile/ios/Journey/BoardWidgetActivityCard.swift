import SwiftUI

struct BoardWidgetActivityCard: View {
  @Environment(\.journeyPalette) private var palette
  let item: JSON
  let model: JSON

  private var medium: Bool { model["size"].string == "M" }
  private var sky: JSON { model["sky"] }
  private var gone: Bool { model["gone"].bool }
  private var backgroundA: Color { BoardWidgetAppearance.color(sky["a"].string, palette: palette) }
  private var backgroundB: Color { BoardWidgetAppearance.color(sky["b"].string, palette: palette) }

  var body: some View {
    GeometryReader { geometry in
      ZStack(alignment: .topLeading) {
        LinearGradient(colors: [backgroundA, backgroundB], startPoint: .topLeading, endPoint: .bottomTrailing)
        scene(size: geometry.size)
        if medium {
          HStack(spacing: 16) {
            VStack(alignment: .leading, spacing: 0) {
              top
              Spacer(minLength: 0)
              time
              if model["time"]["precise"].bool {
                row("lock", "按具体时间").opacity(0.8).padding(.top, 5)
              }
            }.frame(width: 132)
            VStack(alignment: .leading, spacing: 6) {
              title(size: 17)
              if !model["placeName"].string.isEmpty { row("mappin.and.ellipse", model["placeName"].string) }
              if !model["bufferBefore"].isNull { row("clock", "提前 \(BoardWidgetAppearance.text(model["bufferBefore"])) 分钟到场") }
              if !model["legText"].string.isEmpty { row("point.bottomleft.forward.to.point.topright.scurvepath", model["legText"].string) }
              if !model["notes"].string.isEmpty && model["legText"].string.isEmpty {
                Text(model["notes"].string).font(.system(size: 12)).italic().opacity(0.8).lineLimit(1)
              }
              if gone { Text("已从行程移除，恢复后这里会复原").font(.system(size: 12)).lineLimit(2) }
            }
            .frame(maxWidth: .infinity, maxHeight: .infinity, alignment: .leading)
            .padding(.horizontal, 14).padding(.vertical, 12)
            .background(.white.opacity(0.15), in: RoundedRectangle(cornerRadius: 20))
            .overlay { RoundedRectangle(cornerRadius: 20).strokeBorder(.white.opacity(0.25), lineWidth: 0.5) }
          }.padding(.horizontal, 16).padding(.vertical, 14)
        } else {
          VStack(alignment: .leading, spacing: 0) {
            top
            Spacer(minLength: 0)
            time
            title(size: 16).padding(.top, 6)
            if !model["placeName"].string.isEmpty {
              row("mappin.and.ellipse", model["placeName"].string).opacity(0.92).padding(.top, 3)
            }
          }.padding(EdgeInsets(top: 14, leading: 16, bottom: 15, trailing: 16))
        }
      }
    }
  }

  private var top: some View {
    HStack(spacing: 6) {
      BoardWidgetPill(text: model["dayLabel"].string + (model["dateLabel"].string.isEmpty ? "" : " · " + model["dateLabel"].string))
        .layoutPriority(1)
      Spacer(minLength: 0)
      if !model["index"].isNull {
        Text(BoardWidgetAppearance.text(model["index"]))
          .font(.system(size: 12.5, weight: .heavy)).foregroundStyle(backgroundB)
          .frame(width: 24, height: 24).background(.white, in: Circle())
      }
    }
  }

  private var time: some View {
    VStack(alignment: .leading, spacing: 5) {
      Text(model["time"]["start"].string.isEmpty ? model["time"]["text"].string : model["time"]["start"].string)
        .font(.system(size: model["time"]["precise"].bool ? 34 : 26, weight: .bold, design: .rounded))
        .tracking(-1).monospacedDigit().lineLimit(1).minimumScaleFactor(0.7)
      if !model["time"]["end"].string.isEmpty {
        Text(model["time"]["end"].string).font(.system(size: 13, weight: .semibold)).opacity(0.88)
      }
    }.shadow(color: .black.opacity(0.2), radius: 4, y: 1)
  }

  private func title(size: CGFloat) -> some View {
    Text(model["title"].string).font(.system(size: size, weight: .bold)).lineLimit(2)
      .strikethrough(gone, color: .white).opacity(gone ? 0.75 : 1)
      .shadow(color: .black.opacity(0.2), radius: 3, y: 1)
      .frame(maxWidth: .infinity, alignment: .leading)
  }

  private func row(_ symbol: String, _ text: String) -> some View {
    HStack(spacing: 6) {
      Image(systemName: symbol).font(.system(size: 12))
      Text(text).lineLimit(1)
    }.font(.system(size: 12)).frame(maxWidth: .infinity, alignment: .leading)
  }

  private func scene(size: CGSize) -> some View {
    ZStack {
      let orbColor = BoardWidgetAppearance.color(sky["orb"].string, palette: palette)
      Circle().fill(RadialGradient(stops: [.init(color: orbColor, location: 0.18), .init(color: orbColor.opacity(0.45), location: 0.19), .init(color: .clear, location: 0.62)], center: .center, startRadius: 0, endRadius: 75))
        .frame(width: 150, height: 150)
        .position(x: size.width * sky["x"].number / 100, y: size.height * sky["y"].number / 100)
      if sky["night"].bool {
        Canvas { context, canvas in
          for (x, y, r, alpha) in [(0.2, 0.3, 1.2, 0.6), (0.7, 0.18, 1.0, 0.53), (0.85, 0.55, 1.4, 0.47), (0.4, 0.62, 1.0, 0.4), (0.55, 0.35, 1.0, 0.53), (0.1, 0.75, 1.2, 0.33)] {
            context.fill(Path(ellipseIn: CGRect(x: canvas.width * x, y: canvas.height * y, width: r * 2, height: r * 2)), with: .color(.white.opacity(alpha)))
          }
        }
      }
      Ellipse().fill(.black.opacity(0.18)).frame(width: size.width * 1.2, height: 110)
        .position(x: size.width / 2, y: size.height - 9)
      Ellipse().fill(.black.opacity(0.14)).frame(width: size.width * 1.1, height: 110)
        .position(x: size.width * 0.85, y: size.height + 7)
    }
  }
}
