import Foundation
@preconcurrency import NeoMusicCore

extension NeteaseDownloadStore {
    nonisolated static let selectionSourceKey = "selection"
    nonisolated static let downloadPathPrefix = "网易云/"

    nonisolated static func prepare(
        _ source: URL,
        _ type: String,
        _ tags: DownloadedAudioTags.Metadata,
        _ staging: URL
    ) async throws -> URL {
        let file = try await NeteaseDownloadedAudio.prepare(source, declaredType: type, staging: staging)
        do {
            try await DownloadedAudioTags.write(tags, to: file)
            try Task.checkCancellation()
            return file
        } catch {
            try? FileManager.default.removeItem(at: file)
            throw error
        }
    }

    static func makeKmpAudioPostProcessor(
        processor: Processor? = nil,
        downloadsDirectory: URL = URL(
            fileURLWithPath: NeoMusicApplePaths.companion.defaultSandbox().downloadsDir,
            isDirectory: true
        )
    ) -> any AudioPostProcessor {
        KMPDownloadAudioPostProcessor(
            processor: processor ?? Self.prepare,
            downloadsDirectory: downloadsDirectory
        )
    }

    static func makeKmpArtworkFetcher(
        session: URLSession = .shared
    ) -> any BoundedArtworkFetcher {
        KMPBoundedArtworkFetcher(session: session)
    }

    nonisolated static func optionalArtwork(
        _ url: URL,
        session: URLSession = .shared,
        limit: Int = 5 * 1024 * 1024
    ) async -> Data? {
        await KMPBoundedArtworkFetcher.fetch(url: url, session: session, limit: limit)
    }

    @concurrent static func writeIndexFile(_ data: Data, _ url: URL) async throws {
        try AtomicJSONStore.writeData(data, to: url)
    }

    nonisolated static func transferFilename(_ id: UUID) -> String {
        id.uuidString.lowercased() + ".transfer"
    }

    nonisolated static func indexedLyricsPath(_ record: NeteaseDownloadRecord) -> String? {
        guard let path = record.lyricsRelativePath,
              path != record.relativePath,
              path == (record.relativePath as NSString).deletingPathExtension + ".lrc" else { return nil }
        return path
    }

    func ownedFile(_ path: String) throws -> URL {
        try Self.ownedFile(path, root: musicDirectory.standardizedFileURL)
    }

    nonisolated static func ownedFile(_ path: String, root: URL) throws -> URL {
        let components = path.split(separator: "/", omittingEmptySubsequences: false)
        guard path.hasPrefix(downloadPathPrefix), components.count >= 2,
              components.allSatisfy({ !$0.isEmpty && $0 != "." && $0 != ".." && !$0.contains("\0") }) else {
            throw CocoaError(.fileReadInvalidFileName)
        }
        var parent = root
        for name in components.dropLast() {
            if let value = fileStat(parent), value.st_mode & mode_t(S_IFMT) != mode_t(S_IFDIR) {
                throw CocoaError(.fileReadInvalidFileName)
            }
            parent.appendPathComponent(String(name), isDirectory: true)
        }
        if let value = fileStat(parent), value.st_mode & mode_t(S_IFMT) != mode_t(S_IFDIR) {
            throw CocoaError(.fileReadInvalidFileName)
        }
        return parent.appendingPathComponent(String(components[components.count - 1]))
    }

    nonisolated static func isRegularFile(_ url: URL) -> Bool {
        fileStat(url).map { $0.st_mode & mode_t(S_IFMT) == mode_t(S_IFREG) } ?? false
    }

    nonisolated static func isDirectory(_ url: URL) -> Bool {
        fileStat(url).map { $0.st_mode & mode_t(S_IFMT) == mode_t(S_IFDIR) } ?? false
    }

    nonisolated static func unlinkFile(_ url: URL) throws {
        if unlink(url.path) != 0, errno != ENOENT {
            throw NSError(domain: NSPOSIXErrorDomain, code: Int(errno))
        }
    }

    nonisolated private static func fileStat(_ url: URL) -> stat? {
        var value = stat()
        return lstat(url.path, &value) == 0 ? value : nil
    }
}

private final class KMPDownloadAudioPostProcessor: NSObject, AudioPostProcessor, @unchecked Sendable {
    private let processor: NeteaseDownloadStore.Processor
    private let downloadsDirectory: URL

    init(processor: @escaping NeteaseDownloadStore.Processor, downloadsDirectory: URL) {
        self.processor = processor
        self.downloadsDirectory = OnlineAudioCacheStore.canonicalFileURL(downloadsDirectory)
    }

    func __process(
        jobId: String,
        stagedRelativePath: String,
        declaredType: String,
        metadata: DownloadTrack,
        coverBytes: KotlinByteArray?,
        processingDirRelativePath: String
    ) async throws -> ProcessedAudioResult {
        let sourceURL = downloadsDirectory.appendingPathComponent(stagedRelativePath)
        let stagingURL = downloadsDirectory.appendingPathComponent(processingDirRelativePath, isDirectory: true)
        try FileManager.default.createDirectory(at: stagingURL, withIntermediateDirectories: true)

        let song = NeteaseDownloadSong(kmp: metadata)
        let realTitle = AppleBridgeHelpers.shared.realSongText(text: song.song.title) ?? ""
        let realArtist = AppleBridgeHelpers.shared.realSongText(text: song.song.artist) ?? ""
        let realAlbum = AppleBridgeHelpers.shared.realSongText(text: song.song.album) ?? ""
        let realAlbumArtist = AppleBridgeHelpers.shared.realSongText(text: song.albumArtist) ?? realArtist
        let tags = DownloadedAudioTags.Metadata(
            title: realTitle,
            artist: realArtist,
            album: realAlbum,
            albumArtist: realAlbumArtist,
            trackNumber: song.trackNumber,
            discNumber: song.discNumber,
            artwork: coverBytes.map(KMPBridge.data(from:)),
            lyrics: nil
        )
        let outputURL = try await processor(sourceURL, declaredType, tags, stagingURL)
        let canonicalOutput = OnlineAudioCacheStore.canonicalFileURL(outputURL).path
        let rootPrefix = downloadsDirectory.path.hasSuffix("/")
            ? downloadsDirectory.path
            : downloadsDirectory.path + "/"
        guard canonicalOutput.hasPrefix(rootPrefix) else {
            throw NeteaseDownloadError.invalidFile
        }
        let relativePath = String(canonicalOutput.dropFirst(rootPrefix.count))
        return ProcessedAudioResult(
            relativePath: relativePath,
            fileExtension: outputURL.pathExtension
        )
    }
}

private final class KMPBoundedArtworkFetcher: NSObject, BoundedArtworkFetcher, @unchecked Sendable {
    private let session: URLSession

    init(session: URLSession) {
        self.session = session
    }

    func __fetch(url: String, maxBytes: Int32) async throws -> KotlinByteArray? {
        guard let targetURL = URL(string: url), !Task.isCancelled else { return nil }
        let data = await Self.fetch(url: targetURL, session: session, limit: max(0, Int(maxBytes)))
        return data.map(KMPBridge.byteArray(from:))
    }

    nonisolated static func fetch(url targetURL: URL, session: URLSession, limit: Int) async -> Data? {
        guard !Task.isCancelled else { return nil }
        let resolvedLimit = max(0, limit)
        let cancellation = ArtworkRequestCancellation(task: session.dataTask(with: targetURL))
        return await withTaskCancellationHandler {
            await withCheckedContinuation { (continuation: CheckedContinuation<Data?, Never>) in
                if Task.isCancelled {
                    continuation.resume(returning: nil)
                    return
                }
                let delegate = BoundedDataDelegate(limit: resolvedLimit, continuation: continuation)
                cancellation.attach(delegate)
            }
        } onCancel: {
            cancellation.cancel()
        }
    }

    private final class BoundedDataDelegate: NSObject, URLSessionDataDelegate, @unchecked Sendable {
        private let lock = NSLock()
        private let limit: Int
        private var data = Data()
        private var continuation: CheckedContinuation<Data?, Never>?
        private var finished = false

        init(limit: Int, continuation: CheckedContinuation<Data?, Never>) {
            self.limit = limit
            self.continuation = continuation
        }

        func cancel() { finish(nil) }

        private func finish(_ result: Data?) {
            let pending: CheckedContinuation<Data?, Never>?
            lock.lock()
            if finished {
                pending = nil
            } else {
                finished = true
                pending = continuation
                continuation = nil
                data.removeAll(keepingCapacity: false)
            }
            lock.unlock()
            pending?.resume(returning: result)
        }

        func urlSession(
            _ session: URLSession,
            dataTask: URLSessionDataTask,
            didReceive response: URLResponse,
            completionHandler: @escaping (URLSession.ResponseDisposition) -> Void
        ) {
            guard let http = response as? HTTPURLResponse,
                  (200..<300).contains(http.statusCode),
                  response.expectedContentLength <= Int64(limit) else {
                finish(nil)
                completionHandler(.cancel)
                return
            }
            lock.lock()
            let cancelled = finished
            if !cancelled, response.expectedContentLength > 0 {
                data.reserveCapacity(Int(response.expectedContentLength))
            }
            lock.unlock()
            completionHandler(cancelled ? .cancel : .allow)
        }

        func urlSession(_ session: URLSession, dataTask: URLSessionDataTask, didReceive chunk: Data) {
            lock.lock()
            if finished {
                lock.unlock()
                return
            }
            let exceeded = data.count + chunk.count > limit
            if exceeded {
                data.removeAll(keepingCapacity: false)
            } else {
                data.append(chunk)
            }
            lock.unlock()
            if exceeded {
                finish(nil)
                dataTask.cancel()
            }
        }

        func urlSession(_ session: URLSession, task: URLSessionTask, didCompleteWithError error: (any Error)?) {
            lock.lock()
            let result = (!finished && error == nil && !data.isEmpty) ? data : nil
            lock.unlock()
            finish(result)
        }
    }

    private final class ArtworkRequestCancellation: @unchecked Sendable {
        private let lock = NSLock()
        let task: URLSessionDataTask
        private var delegate: BoundedDataDelegate?
        private var cancelled = false

        init(task: URLSessionDataTask) {
            self.task = task
        }

        func attach(_ delegate: BoundedDataDelegate) {
            lock.lock()
            self.delegate = delegate
            let alreadyCancelled = cancelled
            lock.unlock()
            if alreadyCancelled {
                delegate.cancel()
                task.cancel()
                return
            }
            task.delegate = delegate
            task.resume()
        }

        func cancel() {
            lock.lock()
            cancelled = true
            let current = delegate
            lock.unlock()
            task.cancel()
            current?.cancel()
        }
    }
}
