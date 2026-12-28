import AuthenticationServices
import CryptoKit
import SwiftUI

/// How a Chrome looks in 3D, worked out by the Hub (lib/companion-look.ts).
struct Look: Codable, Equatable {
    struct Piece: Codable, Equatable {
        var model: String
        var tint: String
        var mono: String?
        /// One trait: a model in one of its colours.
        var key: String { Self.key(model, tint) }
        static func key(_ model: String, _ tint: String) -> String { model + tint }
    }
    var skin: String
    var outfit: String
    var accent: String
    var mono: String?
    var pieces: [Piece]
    /// The background of its picture: top left, top right, half-way down left and right.
    var backdrop: [String]?
    /// The body keeps the Hub's graphite: a player without a Chrome who tries something on.
    var bare: Bool?

    static let graphite = Look(skin: "#3a3c42", outfit: "#3a3c42", accent: "#00ff41", pieces: [], bare: true)
}

/// The signed-in player, as the Hub tells it.
struct Player: Codable, Equatable {
    struct Shown: Codable, Equatable { var id: Int; var look: Look }
    struct Held: Codable, Equatable, Identifiable {
        var id: Int, name: String, art: URL
        /// The accessories of its own metadata. Absent from a Hub that does not say.
        var wears: [Look.Piece]?
    }
    /// Something the game taught them, and the day; no day for one learnt before the Hub kept them.
    struct Learnt: Codable, Equatable { var id: String; var at: String? }
    var name: String
    /// The Chrome they show; nil when they hold none.
    var chrome: Shown?
    var chromes: [Held]
    /// Whether the Hub can ring this phone. Absent from a player kept by an older version.
    var news: Bool?
    /// Whether the Hub knows real Rings.
    var ring: Bool?
    /// What the game taught them. Absent from a Hub that does not say.
    var skills: [Learnt]?
    /// The equipment they found there. Absent from a Hub that does not say.
    var gear: [String]?
    /// Their best score down the well. Absent from a Hub that does not say, and from a player who never fell.
    var best: Int?

    /// The equipment to try on: what they found. A skill learnt with it says so too, to an older Hub's player.
    var found: Set<Gear> {
        Set(((gear ?? []) + (skills ?? []).map(\.id)).compactMap(Gear.init))
    }

    /// What the fitting room opens: the accessories of every Chrome held, and nothing else.
    var owned: Set<String> {
        Set(chromes.flatMap { $0.wears ?? [] }.map(\.key)).union((chrome?.look.pieces ?? []).map(\.key))
    }
}

/// The player's Hub account in the app. Signing in happens on the Hub's own page, in the system's sign-in window;
/// it hands back a code only this app can use (PKCE). This account and the badge key never meet: neither is ever
/// sent with the other.
@MainActor
final class HubAccount: ObservableObject {
    /// The last player known, kept for a start without a connection.
    @Published private(set) var player: Player?
    @Published private(set) var signingIn = false
    /// The colours and the background of each Chrome held, to build one's own with.
    @Published private(set) var bodies: [Int: Look] = [:]
    /// Accessories a new Chrome has just brought.
    @Published private(set) var fresh: Set<String> = []
    /// The Chrome being put on.
    @Published private(set) var choosing: Int?
    @Published var notice: String?
    /// The last unlocking told.
    private var news: String?

    static let hub: URL = {
        #if DEBUG
        // Development: `-hub http://localhost:4249` at launch talks to a local Hub.
        if let local = UserDefaults.standard.string(forKey: "hub").flatMap(URL.init(string:)) { return local }
        #endif
        return URL(string: "https://play.chromes.io")!
    }()
    private static let scheme = "chromes-companion"

    private struct Session: Codable { var token: String; var expiresAt: Double; var device: String? }
    private struct Refusal: Codable { var error: String? }
    private struct Done: Decodable {}
    private struct Goodbye: Decodable { var appleByHand: Bool }
    struct BeforeDeleting: Decodable { var walletKey: Bool; var apple: Bool }
    private struct Bodies: Decodable { struct One: Decodable { var id: Int; var look: Look }; var bodies: [One] }
    enum Trouble: Error { case signedOut, refused(String, Int = 0) }

    /// Signs this phone in for thirty days, renewed at each use. In the keychain, on this phone only.
    private var device: String?
    private var session: Session?
    private var renewing: Task<Void, Error>?
    private var window: ASWebAuthenticationSession?
    private let anchor = WindowAnchor()
    /// Goes up when the account changes hands: a late answer for the previous one is dropped.
    private var era = 0

    init() {
        device = Vault.read()
        #if DEBUG
        // Development: `-device <token>` at launch is a phone already signed in to a local Hub.
        if Self.hub.host() == "localhost", let token = UserDefaults.standard.string(forKey: "device") { device = token }
        #endif
        guard device != nil else {
            forget()
            return
        }
        player = (try? Data(contentsOf: Self.cache)).flatMap { try? JSONDecoder().decode(Player.self, from: $0) }
        bodies = (try? Data(contentsOf: Self.colours)).flatMap { try? JSONDecoder().decode([Int: Look].self, from: $0) } ?? [:]
    }

    var signedIn: Bool { device != nil }

    func signIn() {
        guard !signingIn else { return }
        notice = nil
        let verifier = Self.random(), state = Self.random()
        let challenge = Self.base64url(Data(SHA256.hash(data: Data(verifier.utf8))))
        var page = URLComponents(url: Self.hub.appending(path: "companion"), resolvingAgainstBaseURL: false)!
        page.queryItems = [.init(name: "challenge", value: challenge), .init(name: "state", value: state)]
        signingIn = true
        let window = ASWebAuthenticationSession(url: page.url!, callback: .customScheme(Self.scheme)) { [weak self] back, _ in
            Task { @MainActor in await self?.finish(back, verifier: verifier, state: state) }
        }
        window.presentationContextProvider = anchor
        self.window = window
        if !window.start() { signingIn = false; notice = "The sign-in window could not open. Try again." }
    }

    private func finish(_ back: URL?, verifier: String, state: String) async {
        defer { signingIn = false; window = nil }
        // Closed by the player: nothing to say.
        guard let back, let items = URLComponents(url: back, resolvingAgainstBaseURL: false)?.queryItems else { return }
        func value(_ name: String) -> String? { items.first { $0.name == name }?.value }
        guard value("state") == state, let code = value("code") else { return }
        do {
            let fresh: Session = try await call("POST", "token", ["code": code, "verifier": verifier])
            guard let device = fresh.device else { throw Trouble.refused("Sign-in failed. Try again.") }
            era += 1
            session = fresh
            self.device = device
            Vault.write(device)
            await refresh()
        } catch {
            notice = words(error)
        }
    }

    /// Reads the player again. Without a connection the last one known stays on stage.
    func refresh() async {
        guard signedIn, choosing == nil else { return }
        await take { try await self.authorized("GET", nil) }
        await learnBodies()
    }

    /// Reads the colours of the Chromes not seen yet. A Hub that does not tell them, or no connection: what is known stays.
    private func learnBodies() async {
        guard let player else { return }
        let mine = era
        var known = bodies.filter { id, _ in player.chromes.contains { $0.id == id } }
        if let shown = player.chrome, shown.look.backdrop != nil { known[shown.id] = shown.look }
        if player.chromes.contains(where: { known[$0.id] == nil }) {
            do {
                let answer: Bodies = try await authorized("GET", nil, at: "bodies")
                for one in answer.bodies { known[one.id] = one.look }
            } catch { NSLog("[hub] no colours: %@", String(describing: error)) }
        }
        guard mine == era, known != bodies else { return }
        bodies = known
        try? JSONEncoder().encode(known).write(to: Self.colours, options: [.atomic, .completeFileProtectionUntilFirstUserAuthentication])
    }

    /// What the player's Chromes unlock.
    var owned: Set<String> { player?.owned ?? [] }
    /// The equipment found in the game.
    var found: Set<Gear> { player?.found ?? [] }

    /// The new accessories have been seen.
    func seen() { fresh = [] }

    func choose(_ id: Int) {
        guard choosing == nil, id != player?.chrome?.id else { return }
        choosing = id
        notice = nil
        Task {
            await take { try await self.authorized("PUT", ["chromeId": id]) }
            choosing = nil
        }
    }

    func signOut() {
        let old = (device, session?.token)
        forget()
        Task {
            // Best effort: without a connection, the phone's token dies by itself after thirty days.
            let _: Refusal? = try? await call("DELETE", "session", ["device": old.0 ?? ""], token: old.1)
        }
    }

    /// Tells the Hub what may ring this phone; no topic, and it forgets the phone.
    func tell(phone: String?, topics: [String]) async throws {
        var body: [String: Any] = ["device": device ?? "", "topics": topics]
        body["phone"] = phone
        body["locale"] = Locale.preferredLanguages.first.flatMap { Locale(identifier: $0).language.languageCode?.identifier }
        #if DEBUG
        body["sandbox"] = true
        #endif
        let _: Done = try await authorized("PUT", body, at: "push")
    }

    func beforeDeleting() async throws -> BeforeDeleting {
        try await authorized("GET", nil, at: "account")
    }

    /// Deletes the account for good. True when the player must still cut the link with Apple themselves.
    func delete(walletSaved: Bool) async throws -> Bool {
        do {
            let bye: Goodbye = try await authorized("DELETE", ["device": device ?? "", "walletSaved": walletSaved], at: "account")
            forget()
            Workshop.shared.wipe()
            return bye.appleByHand
        } catch Trouble.signedOut {
            forget()
            throw Trouble.signedOut
        }
    }

    private func take(_ ask: () async throws -> Player) async {
        let mine = era
        do {
            let next = try await ask()
            guard mine == era else { return }
            // A Chrome bought or won since the last time: say what it unlocks. Nothing to compare with from an older Hub.
            let new = player.map { old in old.chromes.contains { $0.wears == nil } ? [] : next.owned.subtracting(old.owned) } ?? []
            let brought = player.map { old in old.gear == nil ? [] : next.found.subtracting(old.found) } ?? []
            player = next
            // The app asks twice as it opens: the second answer leaves the good news up.
            if notice != news { notice = nil }
            announce(new, brought)
            // iOS does not make this folder by itself.
            try? FileManager.default.createDirectory(at: .applicationSupportDirectory, withIntermediateDirectories: true)
            try? JSONEncoder().encode(next).write(to: Self.cache, options: [.atomic, .completeFileProtectionUntilFirstUserAuthentication])
        } catch Trouble.signedOut {
            guard mine == era else { return }
            forget()
            notice = "You are signed out. Sign in again."
        } catch {
            guard mine == era else { return }
            notice = error is URLError && player != nil ? "No connection. This is your Chrome as we last saw it." : words(error)
        }
    }

    private func announce(_ new: Set<String>, _ gear: Set<Gear>) {
        let names = Gear.allCases.filter(gear.contains).map(\.name) + Accessory.all.flatMap { one in one.colors.filter { new.contains(Look.Piece.key(one.model, $0.tint)) }.map(\.name) }
        guard !names.isEmpty else { return }
        fresh.formUnion(new.union(gear.map(\.rawValue)))
        let words = "Unlocked: " + names.prefix(3).joined(separator: ", ") + (names.count > 3 ? " and \(names.count - 3) more" : "")
        (notice, news) = (words, words)
        Task {
            try? await Task.sleep(for: .seconds(8))
            if notice == words { notice = nil }
        }
    }

    private func forget() {
        era += 1
        (bodies, fresh) = ([:], [])
        try? FileManager.default.removeItem(at: Self.colours)
        (device, session, player, notice, renewing) = (nil, nil, nil, nil, nil)
        Vault.write(nil)
        News.shared.forget()
        try? FileManager.default.removeItem(at: Self.cache)
    }

    // MARK: Asking the Hub

    func authorized<Answer: Decodable>(_ method: String, _ body: [String: Any]?, at path: String = "me") async throws -> Answer {
        if (session?.expiresAt ?? 0) < Date().timeIntervalSince1970 * 1000 + 60_000 { try await renew() }
        do {
            return try await call(method, path, body, token: session?.token)
        } catch Trouble.signedOut {
            try await renew()
            return try await call(method, path, body, token: session?.token)
        }
    }

    private func renew() async throws {
        guard let device else { throw Trouble.signedOut }
        let task = renewing ?? Task { [era] in
            let fresh: Session = try await call("POST", "session", ["device": device])
            if era == self.era { session = fresh }
        }
        renewing = task
        defer { renewing = nil }
        try await task.value
    }

    func call<Answer: Decodable>(_ method: String, _ path: String, _ body: [String: Any]?, token: String? = nil) async throws -> Answer {
        var request = URLRequest(url: Self.hub.appending(path: "api/companion/\(path)"), timeoutInterval: method == "DELETE" ? 60 : 20)
        request.httpMethod = method
        if let body {
            request.httpBody = try JSONSerialization.data(withJSONObject: body)
            request.setValue("application/json", forHTTPHeaderField: "Content-Type")
        }
        if let token { request.setValue("Bearer \(token)", forHTTPHeaderField: "Authorization") }
        let (data, response) = try await Self.line.data(for: request)
        let status = (response as? HTTPURLResponse)?.statusCode ?? 0
        if status == 401, path != "token" { throw Trouble.signedOut }
        guard status == 200 else {
            throw Trouble.refused((try? JSONDecoder().decode(Refusal.self, from: data))?.error ?? "The Hub did not answer as expected. Try again in a moment.", status)
        }
        return try JSONDecoder().decode(Answer.self, from: data)
    }

    /// Nothing about the player is written to disk by the network layer, and no cookie is kept.
    private static let line = URLSession(configuration: .ephemeral)

    func words(_ error: Error) -> String {
        if case Trouble.refused(let text, _) = error { return text }
        if case Trouble.signedOut = error { return "You are signed out. Sign in again." }
        if error is URLError { return "The Hub did not answer. Check your connection, then try again." }
        return "Something went wrong. Try again."
    }

    private static var cache: URL { .applicationSupportDirectory.appending(path: "player.json") }

    private static var colours: URL { .applicationSupportDirectory.appending(path: "bodies.json") }

    private static func random() -> String {
        base64url(SymmetricKey(size: .bits256).withUnsafeBytes { Data($0) })
    }

    private static func base64url(_ data: Data) -> String {
        data.base64EncodedString().replacingOccurrences(of: "+", with: "-").replacingOccurrences(of: "/", with: "_").replacingOccurrences(of: "=", with: "")
    }
}

/// The phone's token in the keychain: readable once the phone has been unlocked, never copied to another device.
private enum Vault {
    private static let item: [String: Any] = [
        kSecClass as String: kSecClassGenericPassword,
        kSecAttrService as String: "xyz.chromedao.companion.hub",
        kSecAttrAccount as String: "device",
    ]

    static func read() -> String? {
        var found: CFTypeRef?
        let query = item.merging([kSecReturnData as String: true]) { a, _ in a }
        guard SecItemCopyMatching(query as CFDictionary, &found) == errSecSuccess, let data = found as? Data else { return nil }
        return String(data: data, encoding: .utf8)
    }

    static func write(_ token: String?) {
        SecItemDelete(item as CFDictionary)
        guard let token else { return }
        let added = item.merging([
            kSecValueData as String: Data(token.utf8),
            kSecAttrAccessible as String: kSecAttrAccessibleAfterFirstUnlockThisDeviceOnly,
        ]) { a, _ in a }
        let status = SecItemAdd(added as CFDictionary, nil)
        if status != errSecSuccess { NSLog("[hub] keychain refused the phone's token: %d", status) }
    }
}
