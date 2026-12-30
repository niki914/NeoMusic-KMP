import Foundation
@preconcurrency import NeoMusicCore

extension LyricsDocument {
    /// Parses TTML lyrics (such as AMLL `amll-ttml-db` files) via KMP `LyricsTtmlParser`.
    static func parseTTML(_ data: Data, source: String = "AMLL 逐词库") -> Self {
        parseTTMLResult(data, source: source).document
    }

    static func parseTTMLResult(_ data: Data, source: String = "AMLL 逐词库") -> (document: Self, isValidTTML: Bool) {
        guard !data.isEmpty, let text = String(data: data, encoding: .utf8) else {
            return (Self(source: source), false)
        }
        let result = AppleBridgeHelpers.shared.parseTtmlLyricsResult(text: text, source: source)
        return (Self(kmp: result.document), result.isValidTtml)
    }

    static func parseTTML(_ text: String, source: String = "AMLL 逐词库") -> Self {
        Self(kmp: AppleBridgeHelpers.shared.parseTtmlLyrics(text: text, source: source))
    }
}
