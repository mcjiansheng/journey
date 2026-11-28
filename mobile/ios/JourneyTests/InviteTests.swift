import CoreImage
import XCTest

@testable import Journey

final class InviteTests: XCTestCase {
  func testInviteCodesFollowWebURLAndPlainTextRules() {
    let cases: [(String, String?)] = [
      ("  ABC123\n", "ABC123"),
      ("https://journey.example/?invite=abc123", "abc123"),
      ("https://journey.example/trip/path-code/", "path-code"),
      ("https://journey.example/path-code?invite=", "path-code"),
      ("https://journey.example/path-code?invite=first&invite=second", "first"),
      ("https://journey.example/path-code?invite=&invite=second", "path-code"),
      ("https://journey.example/?invite=A%2FB%3F%23%2B+%E4%BD%A0", "A/B?#+ 你"),
      ("https://journey.example/a%20b/", "a%20b"),
      ("https://journey.example/?%69nvite=encoded-name", "encoded-name"),
      ("https://journey.example/?invite=%FF", "�"),
      ("https://journey.example/?invite=%ZZ", "%ZZ"),
      ("https://journey.example/?&invite=%-0", "%-0"),
      ("https://journey.example/", nil),
      ("https://", "https://"),
      ("/relative/invite-code", "/relative/invite-code"),
      ("同行邀请码", "同行邀请码"),
      ("journey:invite-code", "invite-code"),
      ("", ""),
    ]
    for (input, expected) in cases { XCTAssertEqual(InviteCode.parse(input), expected, input) }
  }

  func testPreviewPathEncodesTheParsedCodeAsOneComponent() {
    XCTAssertEqual(InviteCode.pathComponent("A/B?#+ 你"), "A%2FB%3F%23%2B%20%E4%BD%A0")
    XCTAssertEqual(InviteCode.pathComponent("abc-_123.!~*'()"), "abc-_123.!~*'()")
  }

  func testGeneratedQRCodeContainsTheExactServerURL() throws {
    let url = "http://127.0.0.1:4212/?invite=Case%2BSensitive#同行"
    let image = try XCTUnwrap(InviteQRCode.image(url: url).cgImage)
    let detector = try XCTUnwrap(CIDetector(
      ofType: CIDetectorTypeQRCode, context: CIContext(options: [.useSoftwareRenderer: true]),
      options: [CIDetectorAccuracy: CIDetectorAccuracyHigh]))
    let codes = detector.features(in: CIImage(cgImage: image)).compactMap {
      ($0 as? CIQRCodeFeature)?.messageString
    }
    XCTAssertEqual(codes, [url])
  }
}
