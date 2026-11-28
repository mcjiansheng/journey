import XCTest

@testable import Journey

final class PlaceInformationTests: XCTestCase {
  func testPlaceURLsMatchWebFixtures() throws {
    let cases = Fixtures.cases(try Fixtures.load("place-information"), "safePlaceUrl")
    XCTAssertFalse(cases.isEmpty)
    for c in cases {
      XCTAssertEqual(PlaceInformationModel.safeURL(c.args[0]), c.result.string, "\(c.args[0])")
    }
  }

  func testPlaceInformationMatchesWebFixtures() throws {
    let cases = Fixtures.cases(try Fixtures.load("place-information"), "normalizePlaceInformation")
    XCTAssertFalse(cases.isEmpty)
    for c in cases {
      XCTAssertTrue(Fixtures.same(c.result, PlaceInformationModel.normalize(c.args[0])), "\(c.args[0])")
    }
  }

  func testRESTDetailsUseTheSameFieldsAsJSAPI() throws {
    let source = """
      {"status":"1","pois":[{"id":"B00190BBCZ","type":"风景名胜;国家级景点", "tel":"025-12345678",
       "biz_ext":{"opentime2":"每天 09:00–17:00","open_time":"全天"},
       "photos":[{"url":"http://store.is.autonavi.com/showpic/example"}],
       "deep_info":{"type":"scenic","intro":"沿湖步道。","opentime":"09:00–17:00"}}]}
      """
    let response = try JSONDecoder().decode(JSON.self, from: Data(source.utf8))
    let poi = try XCTUnwrap(PlaceInformationModel.jsapiPlace(response))
    let info = PlaceInformationModel.normalize(poi)
    XCTAssertEqual(info["openingHours"].string, "每天 09:00–17:00")
    XCTAssertEqual(info["introduction"].string, "沿湖步道。")
    XCTAssertEqual(info["photo"]["url"].string, "https://store.is.autonavi.com/showpic/example")
    XCTAssertEqual(info["telephoneUrl"].string, "tel:02512345678")
    XCTAssertEqual(info["type"].string, "国家级景点")
    XCTAssertNil(PlaceInformationModel.jsapiPlace(.object(["pois": .array([])])))
  }

  func testSupplementalDetailsStayOutsideSavedPlacePayload() {
    let place: JSON = .object([
      "name": .string("景区"), "providerPlaceId": .string("B00190BBCZ"),
      "information": PlaceInformationModel.normalize(.object(["tel": .string("12345678")])),
      "photos": .array([.object(["url": .string("https://example.com/p.jpg")])]),
    ])
    let saved = FavoriteMark.placePayload(place)
    XCTAssertEqual(saved["name"].string, "景区")
    XCTAssertEqual(saved["providerPlaceId"].string, "B00190BBCZ")
    XCTAssertEqual(saved["information"], .null)
    XCTAssertEqual(saved["photos"], .null)
  }
}
