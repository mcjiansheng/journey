import Testing

@testable import Journey

struct BoardRichTextTests {
  @Test func sanitizationMatchesAllSharedCases() throws {
    let cases = Fixtures.cases(try Fixtures.load("rich-text"), "sanitizeRichText")
    try #require(cases.count == 30)
    for example in cases {
      let html = example.args.first?.string ?? ""
      #expect(BoardRichText.sanitize(html) == example.result.string, "Input: \(html)")
      #expect(BoardRichText.sanitize(BoardRichText.sanitize(html)) == example.result.string)
    }
  }

  @Test func plainTextMatchesAllSharedCases() throws {
    let cases = Fixtures.cases(try Fixtures.load("rich-text"), "richTextToPlain")
    try #require(cases.count == 30)
    for example in cases {
      let html = example.args.first?.string ?? ""
      #expect(BoardRichText.plainText(html) == example.result.string, "Input: \(html)")
    }
  }

  @Test func legacyPlainTextMatchesAllSharedCases() throws {
    let cases = Fixtures.cases(try Fixtures.load("rich-text"), "plainToRichText")
    try #require(cases.count == 5)
    for example in cases {
      #expect(BoardRichText.fromPlain(example.args.first?.string ?? "") == example.result.string)
    }
  }

  @Test func nativeTypedEntitiesStayLiteralAfterSaving() {
    let text = "&lt;文字&gt; & < > 🎉"
    #expect(BoardRichText.escapeLiteral(text) == "&amp;lt;文字&amp;gt; &amp; &lt; &gt; 🎉")
    #expect(BoardRichText.decodedEntities(BoardRichText.escapeLiteral(text)) == text)
  }

  @Test func displayDecodesTextNodesOnceIncludingNumericEntities() {
    #expect(BoardRichText.decodedEntities("&lt;b&gt; &amp;lt; &#39; &#x27; &#x1F389; &copy;") == "<b> &lt; ' ' 🎉 ©")
    #expect(BoardRichText.decodedEntities("&unknown; &#0; &#xD800; &#1114112;") == "&unknown; � � �")
  }

  @Test func tagsFollowASCIIWebBoundariesAndJavaScriptTrim() {
    #expect(BoardRichText.sanitize("<b中文>粗</b>") == "<b>粗</b>")
    #expect(BoardRichText.sanitize("<b_foo>字</b_foo>") == "&lt;b_foo&gt;字&lt;/b_foo&gt;")
    #expect(BoardRichText.plainText("\u{FEFF}文字\u{FEFF}") == "文字")
    #expect(BoardRichText.plainText("\u{0085}文字\u{0085}") == "\u{0085}文字\u{0085}")
  }
}
