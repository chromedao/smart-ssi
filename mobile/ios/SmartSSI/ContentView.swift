import SwiftUI

private let green = Color(red: 0, green: 1, blue: 0.255)

struct ContentView: View {
    @StateObject private var model = BadgeModel()
    @StateObject private var account: HubAccount
    @StateObject private var rings: Rings
    /// The player's Chrome in 3D, on its own tab and on their card.
    @StateObject private var stage = ChromeStage()
    /// My Chrome stands in front of its picture's own background, often a light one.
    @State private var bright = false

    init() {
        let account = HubAccount()
        _account = StateObject(wrappedValue: account)
        _rings = StateObject(wrappedValue: Rings(account: account))
    }

    var body: some View {
        let light = bright && model.tab == .chrome
        TabView(selection: $model.tab) {
            MyChromeTab(bright: $bright, front: model.tab == .chrome, stage: stage, account: account)
                .tabItem { Label("Chromes", systemImage: "figure.stand") }
                .tag(Tab.chrome)
            // Shown once the Hub knows real Rings, or when one has just touched the phone.
            if account.player?.ring == true || rings.met {
                MyRingTab(rings: rings, account: account, front: model.tab == .ring)
                    .tabItem { Label("Ring", systemImage: "circle.circle") }
                    .tag(Tab.ring)
            }
            SkillsTab(model: model, account: account, front: model.tab == .skills)
                .tabItem { Label("Skills", systemImage: "checkmark.seal") }
                .tag(Tab.skills)
            MeTab(model: model, account: account, rings: rings, stage: stage, front: model.tab == .me)
                .tabItem { Label("Me", systemImage: "person.crop.circle") }
                .tag(Tab.me)
        }
        .tint(light ? Color(red: 0.05, green: 0.06, blue: 0.09) : green)
        .preferredColorScheme(light ? .light : .dark)
        #if PROOFS
        .fullScreenCover(isPresented: Binding(get: { model.flow != nil }, set: { if !$0 { model.cancel() } })) {
            VerifyFlow(model: model)
        }
        #endif
        // A real Ring held to the phone: iOS opens its link here.
        .onOpenURL(perform: open)
        .onChange(of: account.signedIn) { Task { await rings.turn() } }
        // Another tab is in front: it holds still.
        .onChange(of: model.tab, initial: true) { _, tab in stage.asleep = tab != .chrome && tab != .me }
        #if DEBUG
        // Development: `-ring "<link>"` at launch plays a contact (scripts/make-ring.mjs in the Hub writes one).
        .task { if UserDefaults.standard.string(forKey: "rings") != nil || RingReader.pretend != nil { model.tab = .ring } }
        .task { if let link = UserDefaults.standard.string(forKey: "ring").flatMap(URL.init(string:)) { open(link) } }
        #endif
    }

    private func open(_ link: URL) {
        if rings.meet(link) { model.tab = .ring }
    }
}
