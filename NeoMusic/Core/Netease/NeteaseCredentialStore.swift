import Foundation
@preconcurrency import NeoMusicCore
import Security

actor NeteaseCredentialStore {
    struct Operations: Sendable {
        let copy: @Sendable (CFDictionary) -> (OSStatus, Data?)
        let add: @Sendable (CFDictionary) -> OSStatus
        let update: @Sendable (CFDictionary, CFDictionary) -> OSStatus
        let delete: @Sendable (CFDictionary) -> OSStatus

        static let live = Operations(
            copy: { query in
                var result: CFTypeRef?
                let status = SecItemCopyMatching(query, &result)
                return (status, result as? Data)
            },
            add: { SecItemAdd($0, nil) },
            update: { SecItemUpdate($0, $1) },
            delete: { SecItemDelete($0) }
        )

        static let ephemeralEmpty = Operations(
            copy: { _ in (errSecItemNotFound, nil) },
            add: { _ in errSecSuccess },
            update: { _, _ in errSecSuccess },
            delete: { _ in errSecItemNotFound }
        )
    }

    private let operations: Operations

    init(operations: Operations = .live) {
        self.operations = operations
    }

    func read() throws -> NeteaseSavedSession? {
        var query = identity
        query[kSecMatchLimit as String] = kSecMatchLimitOne
        query[kSecReturnData as String] = true
        let (status, data) = operations.copy(query as CFDictionary)
        if status == errSecItemNotFound { return nil }
        guard status == errSecSuccess else { throw NeteaseAccountError.keychain(status) }
        guard let data else { throw NeteaseAccountError.invalidSavedSession }
        do {
            let saved = try JSONDecoder().decode(NeteaseSavedSession.self, from: data)
            guard saved.profile.userID > 0 else { throw NeteaseAccountError.invalidSavedSession }
            return saved
        } catch { throw NeteaseAccountError.invalidSavedSession }
    }

    func save(_ session: NeteaseSavedSession) throws {
        let data = try JSONEncoder().encode(session)
        let attributes: [String: Any] = [kSecValueData as String: data]
        let status = operations.update(identity as CFDictionary, attributes as CFDictionary)
        if status == errSecItemNotFound {
            var item = identity
            item[kSecValueData as String] = data
            item[kSecAttrAccessible as String] = kSecAttrAccessibleAfterFirstUnlockThisDeviceOnly
            let added = operations.add(item as CFDictionary)
            guard added == errSecSuccess else { throw NeteaseAccountError.keychain(added) }
        } else if status != errSecSuccess {
            throw NeteaseAccountError.keychain(status)
        }
    }

    func delete() throws {
        let status = operations.delete(identity as CFDictionary)
        guard status == errSecSuccess || status == errSecItemNotFound else {
            throw NeteaseAccountError.keychain(status)
        }
    }

    nonisolated func makeKmpCredentialStore() -> any CredentialStore {
        ClosureCredentialStoreAdapter(
            read: { [self] in try await self.read() },
            save: { [self] session in try await self.save(session) },
            delete: { [self] in try await self.delete() }
        )
    }

    private var identity: [String: Any] {
        [kSecClass as String: kSecClassGenericPassword,
         kSecAttrService as String: "com.elsterlee.NeoMusic.kmp.netease.account",
         kSecAttrAccount as String: "session.v1",
         kSecAttrSynchronizable as String: false]
    }
}

final class ClosureCredentialStoreAdapter: NSObject, CredentialStore, @unchecked Sendable {
    private let readHandler: @Sendable () async throws -> NeteaseSavedSession?
    private let saveHandler: @Sendable (NeteaseSavedSession) async throws -> Void
    private let deleteHandler: @Sendable () async throws -> Void

    init(
        read: @escaping @Sendable () async throws -> NeteaseSavedSession?,
        save: @escaping @Sendable (NeteaseSavedSession) async throws -> Void,
        delete: @escaping @Sendable () async throws -> Void
    ) {
        self.readHandler = read
        self.saveHandler = save
        self.deleteHandler = delete
    }

    func __read() async throws -> SavedSession? {
        do {
            return try await readHandler()?.toKmp()
        } catch {
            throw Self.toDomainError(error)
        }
    }

    func __save(session: SavedSession) async throws {
        do {
            try await saveHandler(NeteaseSavedSession(kmp: session))
        } catch {
            throw Self.toDomainError(error)
        }
    }

    func __delete() async throws {
        do {
            try await deleteHandler()
        } catch {
            throw Self.toDomainError(error)
        }
    }

    private static func toDomainError(_ error: Error) -> Error {
        if let accountError = error as? NeteaseAccountError {
            let throwable: KotlinThrowable
            switch accountError {
            case .keychain(let status):
                throwable = DomainError.CredentialStoreFailure(platformStatus: status, message: accountError.errorDescription)
            case .invalidSavedSession:
                throwable = DomainError.InvalidSavedSession.shared
            case .authenticationRequired:
                throwable = DomainError.AuthenticationRequired.shared
            case .requestEncoding:
                throwable = DomainError.RequestEncoding(message: accountError.errorDescription, cause: nil)
            case .invalidResponse:
                throwable = DomainError.InvalidResponse(message: accountError.errorDescription, cause: nil)
            case .emptyResponse(let status):
                throwable = DomainError.EmptyResponse(statusCode: Int32(status))
            case .http(let status):
                throwable = DomainError.Http(statusCode: Int32(status), message: accountError.errorDescription)
            case .server(let code):
                throwable = DomainError.Server(code: Int32(code), message: accountError.errorDescription)
            case .network(let code):
                throwable = DomainError.Network(code: Int32(code.rawValue), message: accountError.errorDescription, isTransient: true, cause: nil)
            }
            return throwable.asError()
        }
        return error
    }
}
