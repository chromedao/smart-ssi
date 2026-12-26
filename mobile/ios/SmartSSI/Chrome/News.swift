import SwiftUI
import UserNotifications

/// What the app may ring the phone for, the same four topics as in the Hub (lib/push/topics.ts).
enum Topic: String, CaseIterable, Identifiable {
    case skin, ending, outbid, news
    var id: String { rawValue }

    var label: String {
        switch self {
        case .skin: "New skin on sale"
        case .ending: "Auction ending soon"
        case .outbid: "Someone outbids you"
        case .news: "News of the Hub"
        }
    }

    var line: String {
        switch self {
        case .skin: "A Chrome arrives at the Skin Shop"
        case .ending: "15 minutes before the hammer falls"
        case .outbid: "On a skin you bid for"
        case .news: "New places, new chapters"
        }
    }
}

/// This phone's notifications. Off until the player turns a topic on: only then does iOS ask them.
@MainActor
final class News: ObservableObject {
    static let shared = News()

    @Published private(set) var topics: Set<Topic>
    /// Refused for this app in the phone's settings.
    @Published private(set) var blocked = false
    @Published private(set) var busy = false
    @Published private(set) var trouble: String?

    private static let key = "news-topics"
    private var waiting: [CheckedContinuation<String?, Never>] = []
    /// Which wait is on: a late alarm never cuts the next one short.
    private var round = 0

    private init() {
        topics = Set((UserDefaults.standard.stringArray(forKey: Self.key) ?? []).compactMap(Topic.init))
    }

    func set(_ topic: Topic, on: Bool, for account: HubAccount) async {
        guard !busy else { return }
        busy = true
        trouble = nil
        defer { busy = false }
        if on {
            let allowed = (try? await UNUserNotificationCenter.current().requestAuthorization(options: [.alert, .sound])) ?? false
            blocked = !allowed
            guard allowed else { return }
        }
        let before = topics
        let wanted = on ? topics.union([topic]) : topics.subtracting([topic])
        // Shown at once, taken back if the Hub did not hear it.
        topics = wanted
        do {
            try await tell(wanted, account)
            keep()
        } catch {
            topics = before
            trouble = account.words(error)
        }
    }

    /// At each opening: the Hub learns this phone's current address, and iOS says whether it is still allowed.
    func renew(for account: HubAccount) async {
        let status = await UNUserNotificationCenter.current().notificationSettings().authorizationStatus
        blocked = status == .denied
        guard account.signedIn, !topics.isEmpty, !busy else { return }
        // Refused here, the player's browser must ring again: the Hub forgets the phone, the choices stay.
        try? await tell(blocked ? [] : topics, account)
    }

    /// Signed out: nothing rings any more, even if the Hub could not be told.
    func forget() {
        topics = []
        trouble = nil
        keep()
        UIApplication.shared.unregisterForRemoteNotifications()
        UNUserNotificationCenter.current().removeAllDeliveredNotifications()
    }

    private func keep() {
        UserDefaults.standard.set(topics.map(\.rawValue).sorted(), forKey: Self.key)
    }

    private func tell(_ wanted: Set<Topic>, _ account: HubAccount) async throws {
        var phone: String?
        if !wanted.isEmpty {
            phone = await address()
            guard phone != nil else { throw HubAccount.Trouble.refused("Apple did not answer. Check your connection, then try again.") }
        }
        try await account.tell(phone: phone, topics: Topic.allCases.filter(wanted.contains).map(\.rawValue))
    }

    /// Where Apple reaches this phone. It can change: asked each time, as Apple recommends.
    private func address() async -> String? {
        await withCheckedContinuation { answer in
            waiting.append(answer)
            guard waiting.count == 1 else { return }
            round += 1
            UIApplication.shared.registerForRemoteNotifications()
            Task { [round] in
                try? await Task.sleep(for: .seconds(12))
                if round == self.round { answered(nil) }
            }
        }
    }

    func answered(_ phone: String?) {
        let all = waiting
        waiting = []
        all.forEach { $0.resume(returning: phone) }
    }
}

/// iOS hands the phone's address, and what rings while the app is open, to the app's delegate only.
final class AppDelegate: NSObject, UIApplicationDelegate, UNUserNotificationCenterDelegate {
    func application(_ application: UIApplication, didFinishLaunchingWithOptions options: [UIApplication.LaunchOptionsKey: Any]? = nil) -> Bool {
        UNUserNotificationCenter.current().delegate = self
        return true
    }

    func application(_ application: UIApplication, didRegisterForRemoteNotificationsWithDeviceToken token: Data) {
        News.shared.answered(token.map { String(format: "%02x", $0) }.joined())
    }

    func application(_ application: UIApplication, didFailToRegisterForRemoteNotificationsWithError error: Error) {
        NSLog("[news] no address from Apple: %@", error.localizedDescription)
        News.shared.answered(nil)
    }

    func userNotificationCenter(_ center: UNUserNotificationCenter, willPresent notification: UNNotification) async -> UNNotificationPresentationOptions {
        [.banner, .list, .sound]
    }
}
