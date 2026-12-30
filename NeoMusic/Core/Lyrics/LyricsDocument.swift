import Foundation
@preconcurrency import NeoMusicCore

struct LyricsWord: Equatable, Sendable {
    let text: String
    let start: TimeInterval
    let end: TimeInterval

    init(text: String, start: TimeInterval, end: TimeInterval) {
        self.text = text
        self.start = start
        self.end = end
    }

    init(kmp: LyricWord) {
        self.text = kmp.text
        self.start = kmp.startSeconds
        self.end = kmp.endSeconds
    }

    func toKmp() -> LyricWord {
        LyricWord(text: text, startSeconds: start, endSeconds: end)
    }
}

struct LyricsLine: Identifiable, Equatable, Sendable {
    let id: Int
    let time: TimeInterval
    let text: String
    var translation: String = ""
    var words: [LyricsWord] = []

    init(id: Int, time: TimeInterval, text: String, translation: String = "", words: [LyricsWord] = []) {
        self.id = id
        self.time = time
        self.text = text
        self.translation = translation
        self.words = words
    }

    init(kmp: LyricLine) {
        self.id = Int(kmp.id)
        self.time = kmp.timeSeconds
        self.text = kmp.text
        self.translation = kmp.translation
        self.words = kmp.words.map(LyricsWord.init(kmp:))
    }

    func toKmp() -> LyricLine {
        LyricLine(
            id: Int32(id),
            timeSeconds: time,
            text: text,
            translation: translation,
            words: words.map { $0.toKmp() }
        )
    }
}

struct LyricsDocument: Equatable, Sendable {
    var lines: [LyricsLine] = []
    var plainText = ""
    var source = ""

    var isEmpty: Bool {
        if lines.isEmpty { return plainText.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty }
        return lines.allSatisfy {
            $0.text.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty
                && $0.translation.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty
        }
    }

    var hasWordTimings: Bool {
        lines.contains { !$0.words.isEmpty }
    }

    var hasTranslation: Bool {
        lines.contains { !$0.translation.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty }
    }

    enum AugmentedClock: Equatable, Sendable {
        case originalLRC
        case standaloneYRC

        init(kmp: LyricAugmentedClock) {
            switch kmp {
            case .originalLrc: self = .originalLRC
            case .standaloneYrc: self = .standaloneYRC
            }
        }
    }

    struct AugmentedLyrics: Equatable, Sendable {
        let text: String
        let clock: AugmentedClock

        init(text: String, clock: AugmentedClock) {
            self.text = text
            self.clock = clock
        }

        init(kmp: NeoMusicCore.AugmentedLyrics) {
            self.text = kmp.text
            self.clock = AugmentedClock(kmp: kmp.clock)
        }
    }

    init(lines: [LyricsLine] = [], plainText: String = "", source: String = "") {
        self.lines = lines
        self.plainText = plainText
        self.source = source
    }

    init(kmp: LyricDocument) {
        self.lines = kmp.lines.map(LyricsLine.init(kmp:))
        self.plainText = kmp.plainText
        self.source = kmp.source
    }

    func toKmp() -> LyricDocument {
        LyricDocument(lines: lines.map { $0.toKmp() }, plainText: plainText, source: source)
    }

    static let storedTranslationMarker = "[neomusic:translation]"

    static func parse(_ text: String) -> Self {
        LyricsDocument(kmp: AppleBridgeHelpers.shared.parseLyrics(text: text, source: ""))
    }

    static func storedText(original: String, translation: String) -> String {
        AppleBridgeHelpers.shared.storedLyricsText(original: original, translation: translation)
    }

    static func decodeStored(_ text: String) -> Self {
        LyricsDocument(kmp: AppleBridgeHelpers.shared.decodeStoredLyrics(text: text, source: ""))
    }

    static func merge(original: String, translation: String, source: String = "") -> Self {
        LyricsDocument(kmp: AppleBridgeHelpers.shared.mergeLyrics(original: original, translation: translation, source: source))
    }

    static func attachTranslations(
        _ baseLines: [LyricsLine],
        from translatedLines: [LyricsLine],
        toleranceMS: Int = 50,
        fallbackToleranceMS: Int? = nil
    ) -> [LyricsLine] {
        AppleBridgeHelpers.shared.attachLyricsTranslations(
            baseLines: baseLines.map { $0.toKmp() },
            translatedLines: translatedLines.map { $0.toKmp() },
            toleranceMs: Int32(toleranceMS),
            fallbackToleranceMs: fallbackToleranceMS.map { KotlinInt(int: Int32($0)) }
        ).map(LyricsLine.init(kmp:))
    }

    static func augment(_ original: String, yrc: String) -> String {
        AppleBridgeHelpers.shared.augmentLyrics(original: original, yrc: yrc)
    }

    static func augmentWithClock(_ original: String, yrc: String) -> AugmentedLyrics {
        AugmentedLyrics(kmp: AppleBridgeHelpers.shared.augmentLyricsWithClock(original: original, yrc: yrc))
    }
}
