import SwiftUI

/// A real Ring of the player's, as the Hub tells it.
struct RealRing: Decodable, Equatable, Identifiable {
    var number: Int
    var blocked: Bool
    /// It touched a phone today.
    var awake: Bool
    var days: Int
    /// A code is out for the next owner.
    var giving: Bool
    var id: Int { number }
}

/// The player's real Rings, and what happens when one touches the phone. A Ring proves it is genuine, never who holds
/// it: the Hub decides, and only for a signed-in player.
@MainActor
final class Rings: ObservableObject {
    /// Nil until the Hub has answered.
    @Published private(set) var all: [RealRing]?
    /// The one on stage.
    @Published var shown: Int?
    @Published private(set) var busy = false
    @Published var notice: String?
    /// A free Ring is waiting for its code.
    @Published var asking = false
    /// The code of a Ring being given away, shown once.
    @Published var parting: Parting?
    /// Goes up each time a Ring of the player's connects, already awake today or not.
    @Published private(set) var connected = 0
    /// The last one of theirs to touch this phone, and when.
    @Published private(set) var greeted: (number: Int, at: Date)?
    /// When anything last touched it.
    private(set) var touched = Date.distantPast
    /// The system's own sheet is up, and when it last went.
    @Published private(set) var reading = false
    private(set) var read = Date.distantPast
    /// A Ring touched this phone since the app opened: its tab stays, signed in or not.
    @Published private(set) var met = false

    struct Parting: Identifiable { let number: Int, code: String; var id: String { code } }
    enum Decision: String { case block, unblock, give, keep }

    let account: HubAccount
    private var contact: RingContact?
    private let reader = RingReader()

    private struct Mine: Decodable { var rings: [RealRing]; var code: String? }
    private struct Met: Decodable {
        enum State: String, Decodable { case yours, free, taken, blocked }
        var state: State
        var number: Int?
        var mine: Bool?
        var rings: [RealRing]?
    }

    init(account: HubAccount) {
        self.account = account
        #if DEBUG
        // Development: `-rings demo` at launch shows a Ring that is awake, without the Hub; `-rings asleep` one that is not,
        // `-rings show` one that has just connected.
        if let demo = UserDefaults.standard.string(forKey: "rings") {
            (all, met) = ([RealRing(number: 9001, blocked: false, awake: demo != "asleep", days: 12, giving: false)], true)
            if demo == "show" { connected = 1 }
        }
        #endif
    }

    var ring: RealRing? { all?.first { $0.number == shown } ?? all?.first }
    /// Kept while the player signs in.
    var waiting: Bool { contact?.fresh == true }

    func refresh() async {
        guard account.signedIn, account.player?.ring == true, !busy else { return }
        do {
            let mine: Mine = try await account.authorized("GET", nil, at: "ring")
            all = mine.rings
        } catch {
            if all == nil { notice = account.words(error) }
        }
    }

    /// The account changed hands: another player's Rings are not shown.
    func turn() async {
        (all, shown, asking, parting, greeted) = (nil, nil, false, nil, nil)
        if account.signedIn, waiting { await ask() } else { notice = nil; await refresh() }
    }

    /// Lit: the Hub counted its day, or it touched this phone today.
    func lit(_ ring: RealRing) -> Bool {
        ring.awake || greeted.map { $0.number == ring.number && Calendar.current.isDateInToday($0.at) } == true
    }

    private func greet(_ number: Int?) {
        if let number { greeted = (number, Date()) }
        connected += 1
    }

    func hold() {
        guard !reading else { return }
        notice = nil
        #if DEBUG
        // Development: `-nfc "<link>"` at launch stands for the system's sheet, which reads this after a moment.
        if let link = RingReader.pretend {
            reading = true
            print("[ring] sheet")
            Task {
                try? await Task.sleep(for: .seconds(2))
                meet(link)
                (read, reading) = (Date(), false)
            }
            return
        }
        #endif
        reading = reader.read { [weak self] url in self?.meet(url) } ended: { [weak self] in
            self?.read = Date()
            self?.reading = false
        }
    }

    /// True when the link is a Ring's.
    @discardableResult func meet(_ url: URL) -> Bool {
        guard let contact = RingContact(url, hub: HubAccount.hub) else {
            notice = "This is not a Chrome Ring."
            return false
        }
        self.contact = contact
        (met, touched) = (true, Date())
        notice = nil
        Task { await ask() }
        return true
    }

    private func ask(code: String? = nil) async {
        guard let contact, !busy else { return }
        guard contact.fresh else {
            notice = "That took more than five minutes. Hold your Ring to the phone again."
            return
        }
        busy = true
        defer {
            busy = false
            // Another contact came in meanwhile: it is read now.
            if let next = self.contact, next != contact { Task { await ask() } }
        }
        var body = ["e": contact.e, "c": contact.c]
        body["code"] = code
        do {
            let met: Met = account.signedIn
                ? try await account.authorized("POST", body, at: "ring/contact") : try await account.call("POST", "ring/contact", body)
            guard contact == self.contact else { return }
            settle(met)
        } catch {
            guard contact == self.contact else { return }
            // Their Ring is greeted at every touch, whatever the Hub counts: a tag that always gives the same link is
            // only counted once. It shows, and grants nothing.
            if code == nil, account.signedIn {
                if all == nil, let mine: Mine = try? await account.authorized("GET", nil, at: "ring") { all = mine.rings }
                if let ring, !ring.blocked {
                    if case HubAccount.Trouble.refused(_, 400) = error {
                        self.contact = nil
                        notice = nil
                    } else {
                        notice = account.words(error)
                    }
                    greet(ring.number)
                    return
                }
            }
            notice = account.words(error)
        }
    }

    private func settle(_ met: Met) {
        notice = nil
        switch met.state {
        case .yours:
            contact = nil
            asking = false
            all = met.rings
            shown = met.number
            greet(met.number)
        case .free:
            if account.signedIn { asking = true } else { notice = "This Ring is genuine, and it is nobody's yet. Sign in to make it yours." }
        case .taken:
            notice = account.signedIn ? "This Ring is genuine. It belongs to another player." : "This Ring is genuine. If it is yours, sign in to wake it."
        case .blocked:
            notice = met.mine == true ? "You blocked this Ring. Unblock it to wake it." : "This Ring is genuine, but its owner has blocked it."
        }
        if account.signedIn, met.state == .taken || met.state == .blocked { contact = nil }
    }

    func link(_ code: String) { Task { await ask(code: code) } }

    func decide(_ decision: Decision) {
        guard let ring, !busy else { return }
        busy = true
        notice = nil
        Task {
            defer { busy = false }
            do {
                let mine: Mine = try await account.authorized("PUT", ["number": ring.number, "action": decision.rawValue], at: "ring")
                all = mine.rings
                if let code = mine.code { parting = .init(number: ring.number, code: code) }
            } catch {
                notice = account.words(error)
            }
        }
    }
}
