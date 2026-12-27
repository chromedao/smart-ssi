import AuthenticationServices
import SwiftUI

@main
struct SmartSSIApp: App {
    @UIApplicationDelegateAdaptor(AppDelegate.self) private var delegate

    var body: some Scene {
        WindowGroup {
            ContentView()
        }
    }
}

enum Tab: Hashable { case chrome, ring, skills, me }

let privacyURL = URL(string: "https://play.chromes.io/privacy")!
let discordURL = URL(string: "https://discord.gg/3yWKxcwp7Z")!

/// The window a sign-in sheet is presented from.
final class WindowAnchor: NSObject, ASWebAuthenticationPresentationContextProviding {
    func presentationAnchor(for session: ASWebAuthenticationSession) -> ASPresentationAnchor {
        UIApplication.shared.connectedScenes.compactMap { ($0 as? UIWindowScene)?.keyWindow }.first ?? ASPresentationAnchor()
    }
}
