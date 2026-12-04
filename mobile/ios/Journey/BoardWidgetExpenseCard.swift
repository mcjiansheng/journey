import SwiftUI

struct BoardWidgetExpenseCard: View {
  @Environment(\.journeyPalette) private var palette
  let item: JSON
  let model: JSON
  private var medium: Bool { model["size"].string == "M" }
  private var variant: String { item["style"]["variant"].string }
  private var sub: String {
    guard model["count"].number > 0 else { return "还没有记账" }
    return [model["formattedPer"].string.isEmpty ? "" : "人均 " + model["formattedPer"].string,
            "\(Int(model["count"].number)) 笔"].filter { !$0.isEmpty }.joined(separator: " · ")
  }
  private var currency: String { model["cur"].string.isEmpty ? "CNY" : model["cur"].string }
  private var amountParts: (symbol: String, number: String) {
    let formatter = NumberFormatter()
    formatter.locale = Locale(identifier: "zh_CN")
    formatter.numberStyle = .currency
    formatter.currencyCode = currency
    formatter.maximumFractionDigits = 0
    formatter.minimumFractionDigits = 0
    let symbol = formatter.currencySymbol ?? currency
    let amount = (model["total"].number / Money.factor(currency)).rounded(.toNearestOrAwayFromZero)
    let formatted = formatter.string(from: NSNumber(value: amount)) ?? String(Int(amount))
    return (symbol, formatted.replacingOccurrences(of: symbol, with: "").trimmingCharacters(in: .whitespacesAndNewlines))
  }

  var body: some View {
    Group {
      if variant == "receipt" { receipt }
      else if variant == "ring" || variant == "minimal" { alternative }
      else { standard }
    }
  }

  private var standard: some View {
    HStack(spacing: 0) {
      VStack(alignment: .leading, spacing: 0) {
        HStack {
          eyebrow("已支付")
          Spacer(minLength: 0)
          Image(systemName: "wallet.bifold").font(.system(size: 14))
            .foregroundStyle(palette.accent).frame(width: 26, height: 26).background(palette.selected, in: Circle())
        }
        amount(size: 31).padding(.top, 7)
        Text(sub).font(.system(size: 11.5)).foregroundStyle(palette.muted).lineLimit(1).padding(.top, 4)
        Spacer(minLength: 0)
        bars
      }.frame(width: medium ? 134 : nil, alignment: .leading).padding(.trailing, medium ? 16 : 0)
      if medium {
        Rectangle().fill(palette.border).frame(width: 1)
        VStack(alignment: .leading, spacing: 0) {
          eyebrow("花得最多").padding(.bottom, 3)
          if model["top"].array.isEmpty {
            Text("还没有已支付的记录").font(.system(size: 12.5)).foregroundStyle(palette.muted)
              .frame(maxHeight: .infinity, alignment: .center)
          } else {
            ForEach(Array(model["top"].array.enumerated()), id: \.offset) { index, expense in
              HStack(alignment: .firstTextBaseline, spacing: 6) {
                Text(expense["title"].string).fontWeight(.semibold).lineLimit(1).frame(maxWidth: .infinity, alignment: .leading)
                Text(expense["dayText"].string).font(.system(size: 10.5)).foregroundStyle(palette.muted)
                Text(expense["formatted"].string).fontWeight(.bold).monospacedDigit()
              }.font(.system(size: 12.5)).frame(height: 23)
                .overlay(alignment: .bottom) {
                  if index + 1 < model["top"].array.count { Rectangle().fill(palette.border.opacity(0.65)).frame(height: 0.5) }
                }
            }
          }
          Spacer(minLength: 0)
          HStack(spacing: 6) {
            if !model["formattedEst"].string.isEmpty {
              Text("预计还有 " + model["formattedEst"].string).lineLimit(1).padding(.horizontal, 7).padding(.vertical, 1)
                .overlay { Capsule().strokeBorder(palette.muted.opacity(0.6), style: StrokeStyle(lineWidth: 1, dash: [3, 2])) }
            }
            if !model["others"].dictionary.isEmpty { Text("另有 " + model["others"].dictionary.keys.sorted().joined(separator: "、")).lineLimit(1) }
          }.font(.system(size: 11)).foregroundStyle(palette.muted)
        }.frame(maxWidth: .infinity, alignment: .leading).padding(.leading, 15)
      }
    }
    .padding(EdgeInsets(top: 14, leading: 16, bottom: 13, trailing: 16))
    .background(palette.surface).foregroundStyle(palette.text)
  }

  private var bars: some View {
    HStack(alignment: .bottom, spacing: 6) {
      ForEach(Array(model["perDay"].array.enumerated()), id: \.offset) { index, value in
        VStack(spacing: 3) {
          Spacer(minLength: 0)
          UnevenRoundedRectangle(topLeadingRadius: 4, bottomLeadingRadius: 2, bottomTrailingRadius: 2, topTrailingRadius: 4)
            .fill(palette.accent.opacity(Int(model["hi"].number) == index && value.number > 0 ? 1 : 0.28))
            .frame(height: model["max"].number > 0 ? 3 + 27 * value.number / model["max"].number : 3)
          Text(String(index + 1)).font(.system(size: 9.5)).foregroundStyle(palette.muted).lineLimit(1)
        }.frame(maxWidth: .infinity)
      }
    }.frame(height: 44)
  }

  private func amount(size: CGFloat) -> some View {
    HStack(alignment: .firstTextBaseline, spacing: 1) {
      Text(amountParts.symbol).font(.system(size: size * 0.55, weight: .bold))
      Text(amountParts.number).font(.system(size: size, weight: .heavy)).tracking(-size * 0.035)
    }.monospacedDigit().lineLimit(1).minimumScaleFactor(0.5)
  }

  private func eyebrow(_ text: String) -> some View {
    Text(text).font(.system(size: 12, weight: .semibold)).tracking(0.2).foregroundStyle(palette.muted)
  }

  private var receipt: some View {
    VStack(alignment: .leading, spacing: 6) {
      Text("旅途小票 · \(Int(model["count"].number)) 笔").font(.system(size: 11)).tracking(0.88)
        .foregroundStyle(color("#7a7468")).frame(maxWidth: .infinity).padding(.bottom, 6)
        .overlay(alignment: .bottom) { receiptRule }
      VStack(spacing: 3) {
        if model["top"].array.isEmpty {
          Text("还没有记账").foregroundStyle(color("#7a7468")).frame(maxWidth: .infinity, alignment: .leading)
        } else {
          ForEach(Array(model["top"].array.prefix(medium ? 4 : 2).enumerated()), id: \.offset) { _, expense in
            HStack(spacing: 8) {
              Text(expense["title"].string).lineLimit(1).frame(maxWidth: .infinity, alignment: .leading)
              Text(expense["formatted"].string).monospacedDigit()
            }
          }
        }
      }.font(.system(size: 11.5, design: .monospaced))
      Spacer(minLength: 0)
      HStack(alignment: .firstTextBaseline) {
        Text("合计").font(.system(size: 12))
        Spacer(minLength: 0)
        Text(amountParts.symbol + amountParts.number).font(.system(size: 20, weight: .bold)).monospacedDigit()
      }.padding(.top, 6).overlay(alignment: .top) { receiptRule }
      if medium && !model["formattedPer"].string.isEmpty {
        Text("人均 " + model["formattedPer"].string).font(.system(size: 10.5)).foregroundStyle(color("#7a7468"))
          .frame(maxWidth: .infinity, alignment: .trailing)
      }
    }
    .fontDesign(.monospaced).foregroundStyle(color("#2a2722"))
    .padding(EdgeInsets(top: 14, leading: 14, bottom: 22, trailing: 14))
    .frame(maxWidth: .infinity, maxHeight: .infinity)
    .background(color("#fffdf7"))
    .clipShape(ReceiptShape()).padding(.horizontal, 6)
  }

  private var receiptRule: some View {
    Rectangle().fill(.clear).frame(height: 1)
      .overlay { DashedReceiptRule().stroke(color("#2a2722").opacity(0.25), style: StrokeStyle(lineWidth: 1, dash: [3, 2])) }
  }

  private var alternative: some View {
    let ring = variant == "ring"
    let planned = model["total"].number + model["est"].number
    let fraction = planned == 0 ? 0 : model["total"].number / planned
    return HStack(spacing: 14) {
      ZStack {
        if ring {
          Circle().strokeBorder(color("#3a2a17").opacity(0.13), lineWidth: 9.8).padding(8.4)
          Circle().trim(from: 0, to: min(1, max(0, fraction)))
            .stroke(color("#e08a2e"), style: StrokeStyle(lineWidth: 9.8, lineCap: .round))
            .rotationEffect(.degrees(-90)).padding(13.3)
        }
        VStack(alignment: ring ? .center : .leading, spacing: 2) {
          Text("已支付").font(.system(size: 10.5)).opacity(0.7)
          amount(size: ring ? 24 : 34)
          Text(sub).font(.system(size: 10.5)).opacity(0.7).lineLimit(1).frame(maxWidth: 120)
        }.frame(maxWidth: .infinity, alignment: ring ? .center : .leading)
      }.frame(width: 140, height: 140)
      if medium {
        VStack(alignment: .leading, spacing: 6) {
          alternativeRow("已付", model["formattedTotal"].string)
          alternativeRow("预计", model["formattedEst"].string.isEmpty ? "—" : model["formattedEst"].string)
          if !model["formattedPer"].string.isEmpty { alternativeRow("人均", model["formattedPer"].string) }
        }.frame(maxWidth: .infinity, alignment: .leading)
      }
    }
    .padding(.horizontal, 16).padding(.vertical, 14)
    .background {
      if ring { LinearGradient(colors: [color("#fff7ec"), color("#fde9d2")], startPoint: .topLeading, endPoint: .bottomTrailing) }
      else { LinearGradient(colors: [palette.accent, palette.accent.opacity(0.6)], startPoint: .topLeading, endPoint: .bottomTrailing).background(.black) }
    }
    .foregroundStyle(ring ? color("#3a2a17") : .white)
  }

  private func alternativeRow(_ label: String, _ value: String) -> some View {
    VStack(alignment: .leading, spacing: 1) {
      Text(label).font(.system(size: 10.5, weight: .semibold)).opacity(0.65)
      Text(value).font(.system(size: 13, weight: .bold)).monospacedDigit().lineLimit(1)
    }
  }

  private func color(_ value: String) -> Color { BoardWidgetAppearance.color(value, palette: palette) }

  private struct ReceiptShape: Shape {
    func path(in rect: CGRect) -> Path {
      Path { path in
        path.move(to: .zero)
        path.addLine(to: CGPoint(x: rect.maxX, y: 0))
        path.addLine(to: CGPoint(x: rect.maxX, y: rect.maxY))
        for x in stride(from: rect.maxX, through: 0, by: -12) {
          path.addLine(to: CGPoint(x: max(0, x - 6), y: rect.maxY - 6))
          path.addLine(to: CGPoint(x: max(0, x - 12), y: rect.maxY))
        }
        path.closeSubpath()
      }
    }
  }

  private struct DashedReceiptRule: Shape {
    func path(in rect: CGRect) -> Path { Path { $0.move(to: CGPoint(x: 0, y: rect.midY)); $0.addLine(to: CGPoint(x: rect.maxX, y: rect.midY)) } }
  }
}
