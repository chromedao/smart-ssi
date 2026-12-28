import CoreNFC
import Foundation

/// What a real Ring wrote at one contact. Good once, for five minutes.
struct RingContact: Equatable {
    let e: String, c: String
    let at = Date()

    /// Only a Ring's own link, on the Hub this app talks to.
    init?(_ url: URL, hub: URL) {
        guard url.host() == hub.host(), url.path() == "/ring",
              let items = URLComponents(url: url, resolvingAgainstBaseURL: false)?.queryItems,
              let e = items.first(where: { $0.name == "e" })?.value, let c = items.first(where: { $0.name == "c" })?.value,
              e.count == 32, c.count == 16, (e + c).allSatisfy(\.isHexDigit) else { return nil }
        (self.e, self.c) = (e, c)
    }

    var fresh: Bool { Date().timeIntervalSince(at) < 5 * 60 }
}

/// Reads a Ring from inside the app, in the system's own sheet. Outside the app, iOS reads it by itself and opens its link.
@MainActor
final class RingReader: NSObject, NFCNDEFReaderSessionDelegate {
    private var session: NFCNDEFReaderSession?
    private var found: ((URL) -> Void)?, ended: (() -> Void)?

    #if DEBUG
    static let pretend = UserDefaults.standard.string(forKey: "nfc").flatMap(URL.init(string:))
    static var available: Bool { NFCNDEFReaderSession.readingAvailable || pretend != nil }
    #else
    static var available: Bool { NFCNDEFReaderSession.readingAvailable }
    #endif

    /// True once the sheet is asked for; `ended` when the system closes it.
    func read(_ found: @escaping (URL) -> Void, ended: @escaping () -> Void) -> Bool {
        guard session == nil else { return true }
        (self.found, self.ended) = (found, ended)
        let session = NFCNDEFReaderSession(delegate: self, queue: .main, invalidateAfterFirstRead: true)
        session.alertMessage = "Hold your Ring to the top of your iPhone."
        self.session = session
        session.begin()
        return true
    }

    nonisolated func readerSessionDidBecomeActive(_ session: NFCNDEFReaderSession) {}

    nonisolated func readerSession(_ session: NFCNDEFReaderSession, didDetectNDEFs messages: [NFCNDEFMessage]) {
        guard let url = messages.flatMap(\.records).lazy.compactMap({ $0.wellKnownTypeURIPayload() }).first else { return }
        MainActor.assumeIsolated { found?(url) }
    }

    nonisolated func readerSession(_ session: NFCNDEFReaderSession, didInvalidateWithError error: Error) {
        MainActor.assumeIsolated {
            ended?()
            (self.session, found, ended) = (nil, nil, nil)
        }
    }
}
