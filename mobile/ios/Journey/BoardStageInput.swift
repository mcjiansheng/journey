import SwiftUI
import UIKit
import UIKit.UIGestureRecognizerSubclass

/// SwiftUI's single-finger drag does not expose touch count. Track it here so a
/// second finger immediately cancels an object preview and takes over the viewport.
struct BoardStageInput: UIViewRepresentable {
  enum Event {
    case began(CGPoint)
    case moved(CGPoint, coalesced: [CGPoint])
    case ended(CGPoint)
    case hold(CGPoint)
    case pinchBegan
    case pinch(origin: CGPoint, midpoint: CGPoint, factor: CGFloat)
    case pinchEnded
    case cancelled
  }

  var shouldStart: (CGPoint) -> Bool
  var onEvent: (Event) -> Void
  var allowsHold = true
  var collectsCoalescedMoves = false

  func makeUIView(context: Context) -> AnchorView {
    let view = AnchorView()
    view.isUserInteractionEnabled = false
    view.recognizer.cancelsTouchesInView = false
    view.recognizer.delaysTouchesEnded = false
    view.recognizer.delegate = view
    view.recognizer.anchor = view
    return view
  }

  func updateUIView(_ view: AnchorView, context: Context) {
    view.recognizer.shouldStart = shouldStart
    view.recognizer.onEvent = onEvent
    view.recognizer.allowsHold = allowsHold
    view.recognizer.collectsCoalescedMoves = collectsCoalescedMoves
  }

  static func dismantleUIView(_ view: AnchorView, coordinator: ()) {
    view.disconnect()
  }

  final class AnchorView: UIView, UIGestureRecognizerDelegate {
    let recognizer = InputRecognizer()

    override func didMoveToWindow() {
      super.didMoveToWindow()
      disconnect()
      window?.addGestureRecognizer(recognizer)
    }

    func disconnect() {
      recognizer.view?.removeGestureRecognizer(recognizer)
    }

    func gestureRecognizer(
      _ gestureRecognizer: UIGestureRecognizer,
      shouldRecognizeSimultaneouslyWith otherGestureRecognizer: UIGestureRecognizer
    ) -> Bool { true }
  }

  final class InputRecognizer: UIGestureRecognizer {
    weak var anchor: UIView?
    var shouldStart: (CGPoint) -> Bool = { _ in false }
    var onEvent: (Event) -> Void = { _ in }
    var allowsHold = true
    var collectsCoalescedMoves = false
    private var points: [UITouch] = []
    private var start = CGPoint.zero
    private var pair: (midpoint: CGPoint, distance: CGFloat)?
    private var hold: DispatchWorkItem?
    private var held = false

    override func touchesBegan(_ touches: Set<UITouch>, with event: UIEvent) {
      guard let anchor, let touch = touches.first else { return }
      if points.isEmpty {
        start = touch.location(in: anchor)
        guard anchor.bounds.contains(start), shouldStart(start) else {
          state = .failed
          return
        }
        state = .began
        onEvent(.began(start))
        if allowsHold {
          let task = DispatchWorkItem { [weak self] in
            guard let self, points.count == 1 else { return }
            held = true
            onEvent(.hold(start))
          }
          hold = task
          DispatchQueue.main.asyncAfter(deadline: .now() + 0.48, execute: task)
        }
      }
      points.append(contentsOf: touches)
      if points.count >= 2, pair == nil {
        hold?.cancel()
        guard !held else { return }
        pair = measure(in: anchor)
        onEvent(.pinchBegan)
      }
    }

    override func touchesMoved(_ touches: Set<UITouch>, with event: UIEvent) {
      guard let anchor, let touch = points.first, !held else { return }
      state = .changed
      if let pair {
        let next = measure(in: anchor)
        onEvent(.pinch(origin: pair.midpoint, midpoint: next.midpoint, factor: next.distance / pair.distance))
      } else {
        let point = touch.location(in: anchor)
        if hypot(point.x - start.x, point.y - start.y) >= 3 { hold?.cancel() }
        let coalesced = collectsCoalescedMoves
          ? event.coalescedTouches(for: touch)?.map { $0.location(in: anchor) } ?? [] : []
        onEvent(.moved(point, coalesced: coalesced))
      }
    }

    override func touchesEnded(_ touches: Set<UITouch>, with event: UIEvent) {
      guard let anchor, let first = points.first else { return }
      if pair != nil {
        if points.prefix(2).contains(where: { touches.contains($0) }) {
          onEvent(.pinchEnded)
          state = .ended
        } else {
          points.removeAll { touches.contains($0) }
        }
      } else if touches.contains(first) {
        if !held { onEvent(.ended(first.location(in: anchor))) }
        state = .ended
      }
    }

    override func touchesCancelled(_ touches: Set<UITouch>, with event: UIEvent) {
      onEvent(.cancelled)
      state = .cancelled
    }

    override func reset() {
      hold?.cancel()
      hold = nil
      held = false
      pair = nil
      points.removeAll()
      super.reset()
    }

    private func measure(in view: UIView) -> (midpoint: CGPoint, distance: CGFloat) {
      let a = points[0].location(in: view)
      let b = points[1].location(in: view)
      return (CGPoint(x: (a.x + b.x) / 2, y: (a.y + b.y) / 2), max(1, hypot(a.x - b.x, a.y - b.y)))
    }
  }
}

struct BoardInputExclusions: PreferenceKey {
  static let defaultValue: [CGRect] = []
  static func reduce(value: inout [CGRect], nextValue: () -> [CGRect]) {
    value.append(contentsOf: nextValue())
  }
}

extension View {
  func boardInputExcluded() -> some View {
    background {
      GeometryReader { proxy in
        Color.clear.preference(key: BoardInputExclusions.self, value: [proxy.frame(in: .named("board-stage"))])
      }
    }
  }
}
