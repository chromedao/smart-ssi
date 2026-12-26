import CoreMotion
import SwiftUI

private let green = Color(red: 0, green: 1, blue: 0.255)
private let dim = Color.white.opacity(0.6)

/// The player: their card, what they earned, then every setting of the app.
struct MeTab: View {
    @ObservedObject var model: BadgeModel
    @ObservedObject var account: HubAccount
    @ObservedObject var rings: Rings
    @ObservedObject var stage: ChromeStage
    let front: Bool
    @ObservedObject private var workshop = Workshop.shared
    @Environment(\.accessibilityReduceMotion) private var reduceMotion
    /// The card alone, for someone else's eyes.
    @State private var showing = false
    @State private var page: MePage?
    @State private var leaving = false
    @StateObject private var reel = Reel()
    /// How wide the page is and how tall the card held up, in points.
    @State private var room = CGSize.zero
    @Environment(\.scenePhase) private var scene

    var body: some View {
        GeometryReader { box in
            ScrollViewReader { scroll in
                ScrollView {
                    VStack(alignment: .leading, spacing: 0) {
                        Color.clear.frame(height: 0).id("top")
                        if !showing {
                            VStack(alignment: .leading, spacing: 4) {
                                Text("CHROMES COMPANION").font(.caption.monospaced()).foregroundStyle(green)
                                Text("Me").font(.largeTitle.monospaced().bold()).foregroundStyle(.white).accessibilityAddTraits(.isHeader)
                            }
                            .transition(.opacity)
                        }
                        let held = max(360, box.size.height - 275)
                        PlayerCard(stage: stage, front: front, caption: caption, name: name, figures: figures, backdrop: account.player?.chrome?.look.backdrop ?? [],
                                   tall: showing ? held : min(410, max(284, box.size.height - 330)))
                            .allowsHitTesting(reel.progress == nil)
                            .onChange(of: CGSize(width: box.size.width, height: held), initial: true) { _, now in room = now }
                        earned.padding(.top, 18)
                        if let notice = account.notice, !showing {
                            Text(notice).font(.footnote).foregroundStyle(.white.opacity(0.85)).padding(.top, 14)
                        }
                        main.padding(.top, 18)
                        if reel.failed {
                            Text("The video could not be made. Try again.").font(.footnote).foregroundStyle(.white.opacity(0.85)).padding(.top, 14)
                        }
                        if !showing {
                            worn.padding(.top, 18).transition(.opacity)
                            settings.transition(.opacity)
                        }
                    }
                    .padding(.horizontal, 20).padding(.top, showing ? 56 : 20).padding(.bottom, 24)
                }
                .scrollIndicators(.hidden)
                .scrollDisabled(showing)
                .refreshable { await refresh() }
                .onChange(of: showing) { _, now in
                    if now { withAnimation(.snappy(duration: 0.45)) { scroll.scrollTo("top", anchor: .bottom) } }
                }
            }
        }
        .background(Color.black.ignoresSafeArea())
        .overlay(alignment: .top) {
            // What scrolls away goes dark before it meets the clock.
            LinearGradient(stops: [.init(color: .black, location: 0.72), .init(color: .clear, location: 1)], startPoint: .top, endPoint: .bottom)
                .frame(height: 70).ignoresSafeArea().allowsHitTesting(false).frame(height: 0, alignment: .bottom)
        }
        .toolbar(showing ? .hidden : .visible, for: .tabBar)
        .sheet(item: $page) { MeSheet(page: $0, account: account, did: model.did) }
        .fullScreenCover(item: $reel.shown) { ReelPage(film: $0) }
        .sensoryFeedback(.impact(flexibility: .soft), trigger: showing)
        .sensoryFeedback(.success, trigger: reel.shown?.id) { _, now in now != nil }
        .onChange(of: scene) { _, now in if now == .background { reel.stop() } }
        .onChange(of: front, initial: true) { _, now in
            if now { dress(swiftly: true) } else { showing = false; reel.stop() }
        }
        .onChange(of: account.player?.chrome?.look) { if front { dress(swiftly: false) } }
        .onChange(of: account.signedIn) { _, signed in if !signed { showing = false; reel.stop() } }
        .task(id: front) { if front { await refresh() } }
        #if DEBUG
        // Development: `-me show` at launch holds the card up, `-me key` opens a page.
        .task {
            guard let what = UserDefaults.standard.string(forKey: "me") else { return }
            try? await Task.sleep(for: .seconds(4))
            if what == "show" { hold(true) } else if what == "film" { film() } else { page = MePage(rawValue: what) }
        }
        #endif
    }

    /// The Chrome held, as it is in the game: neither what is being tried on nor a creation.
    private func dress(swiftly: Bool) {
        stage.wear(account.player?.chrome?.look, swiftly: swiftly)
        stage.take(nil)
    }

    private func refresh() async {
        async let player: Void = account.refresh()
        async let ring: Void = rings.refresh()
        _ = await (player, ring)
    }

    private func hold(_ up: Bool) {
        withAnimation(.snappy(duration: 0.45)) { showing = up }
        if up { stage.face() }
    }

    /// Held up, filmed, then ready to send.
    private func film() {
        let wait = !showing
        if wait { hold(true) }
        Task {
            if wait { try? await Task.sleep(for: .seconds(0.6)) }
            guard showing, front else { return }
            // Every phone films the same card: as tall as this one shows, up to a point.
            reel.make(Reel.Card(caption: caption, name: name, figures: figures, backdrop: account.player?.chrome?.look.backdrop ?? [], medals: medals.map(\.symbol),
                                wide: room.width - 40, tall: min(room.height, (room.width - 40) * 1.27)), of: stage, look: account.player?.chrome?.look)
        }
    }

    // MARK: What the card says

    private var caption: String {
        guard account.signedIn else { return "NOT SIGNED IN" }
        guard let player = account.player else { return "CHROMES" }
        return player.chrome.map { "CHROME #\($0.id)" } ?? "NO CHROME YET"
    }

    private var name: String { account.signedIn ? account.player?.name ?? "…" : "Your card" }

    private var figures: [Figure] {
        guard let player = account.player else { return [] }
        let made = workshop.made.filter { !$0.fitting.untouched }.count
        var all = [Figure(value: player.chromes.count, label: player.chromes.count == 1 ? "Chrome" : "Chromes"), Figure(value: medals.count, label: medals.count == 1 ? "skill" : "skills")]
        if made > 0 { all.append(Figure(value: made, label: made == 1 ? "creation" : "creations")) }
        if let best = player.best, best > 0 { all.append(Figure(value: best, label: "best score")) }
        return all
    }

    private var medals: [Skill] { (Skill.ready + Skill.hub).filter { $0.earned(model, account.player) } }

    // MARK: Under the card

    private var earned: some View {
        VStack(alignment: .leading, spacing: 14) {
            if !medals.isEmpty {
                Button { model.tab = .skills } label: {
                    HStack(spacing: 10) {
                        ForEach(medals) { Image("Medal-\($0.symbol)").resizable().scaledToFit().frame(maxWidth: 58) }
                    }
                    .contentShape(Rectangle())
                }
                .buttonStyle(.plain)
                .accessibilityElement(children: .ignore)
                .accessibilityLabel("My Skills: " + medals.map(\.title).joined(separator: ", "))
                .accessibilityAddTraits(.isButton)
            }
        }
        .allowsHitTesting(!showing)
    }

    /// The real Ring of the player, if they have one.
    @ViewBuilder private var worn: some View {
        if let ring = rings.ring {
            Button { rings.shown = ring.number; model.tab = .ring } label: {
                HStack(spacing: 12) {
                    Circle().strokeBorder(AngularGradient(colors: [.white, .gray, Color(white: 0.2), .white, .gray, .white], center: .center), lineWidth: 5).frame(width: 30, height: 30)
                        .shadow(color: ring.awake && !ring.blocked ? green.opacity(0.7) : .clear, radius: 7)
                    VStack(alignment: .leading, spacing: 1) {
                        Text("Ring #\(ring.number)").font(.subheadline.monospaced().bold()).foregroundStyle(.white)
                        Text(ring.blocked ? "Blocked" : ring.awake ? "Awake today" : "Asleep").font(.footnote).foregroundStyle(ring.awake && !ring.blocked ? green : dim)
                    }
                }
                .frame(minHeight: 44).contentShape(Rectangle())
            }
            .buttonStyle(.plain)
            .accessibilityElement(children: .combine)
        }
    }

    @ViewBuilder private var main: some View {
        if !account.signedIn {
            wide("SIGN IN", busy: account.signingIn) { account.signIn() }
        } else if account.player != nil {
            HStack(spacing: 10) {
                if let progress = reel.progress {
                    wide("FILMING \(Int(progress * 100))%", fill: progress) {}.allowsHitTesting(false)
                    round("xmark", "Stop filming") { reel.stop() }
                } else {
                    wide(showing ? "DONE" : "SHOW MY CARD") { hold(!showing) }
                    round("square.and.arrow.up", "Share my card as a video", act: film)
                }
            }
        }
    }

    private func round(_ icon: String, _ label: String, act: @escaping () -> Void) -> some View {
        Button(action: act) {
            Image(systemName: icon).font(.title3.bold()).foregroundStyle(.white).frame(width: 56, height: 56).contentShape(Circle())
                .floating(tint: nil, plain: Color(white: 0.16), in: Circle())
        }
        .buttonStyle(.plain)
        .accessibilityLabel(label)
    }

    private func wide(_ title: String, busy: Bool = false, fill: Double? = nil, act: @escaping () -> Void) -> some View {
        Button(action: act) {
            ZStack {
                Text(title).opacity(busy ? 0 : 1)
                if busy { ProgressView().tint(.white) }
            }
            .font(.headline.monospaced()).monospacedDigit().foregroundStyle(.white)
            .frame(maxWidth: .infinity, minHeight: 56).contentShape(Capsule())
            .background(alignment: .leading) {
                if let fill { GeometryReader { Rectangle().fill(green.opacity(0.45)).frame(width: $0.size.width * fill) }.clipShape(Capsule()) }
            }
            .floating(tint: green.opacity(0.4), plain: Color(red: 0, green: 0.42, blue: 0.13), in: Capsule())
        }
        .buttonStyle(.plain)
        .disabled(busy)
    }

    // MARK: Settings

    private var settings: some View {
        VStack(alignment: .leading, spacing: 0) {
            section("SETTINGS") {
                if account.signedIn, account.player?.news == true {
                    row("bell", "Notifications", "What may ring this phone") { page = .news }
                    line
                }
                row("hand.raised", "Privacy", "What we see, and what we never see") { page = .privacy }
            }
            section("YOUR SKILLS ARE SAFE") {
                row("key", "Your key", "Saved in your iCloud Keychain") { page = .key }
                line
                row("iphone", "A new iPhone?", "How to find everything again") { page = .phone }
            }
            section("CHROMES") {
                Link(destination: discordURL) { Line(icon: "bubble.left.and.bubble.right", label: "Discord", under: "Ask, or just say hello", end: "arrow.up.right") }
            }
            if account.signedIn {
                section("ACCOUNT") {
                    row("rectangle.portrait.and.arrow.right", "Sign out", "Your skills stay on this phone", end: nil) { leaving = true }
                        .confirmationDialog("Sign out of the Hub on this iPhone?", isPresented: $leaving, titleVisibility: .visible) {
                            Button("Sign out", role: .destructive) { account.signOut() }
                        }
                    line
                    row("trash", "Delete my account", tint: .red) { page = .delete }
                }
            }
            #if DEBUG
            DevelopmentPanel(model: model)
            #endif
            VStack(spacing: 0) {
                HStack(spacing: 24) {
                    Link("White paper", destination: whitePaperURL).frame(minHeight: 44)
                    Link("Source code", destination: sourceCodeURL).frame(minHeight: 44)
                }
                .font(.footnote).tint(dim)
                Text("Chromes \(info("CFBundleShortVersionString")) (\(info("CFBundleVersion")))").font(.caption2.monospaced()).foregroundStyle(dim)
            }
            .frame(maxWidth: .infinity).padding(.top, 18)
        }
    }

    private func info(_ key: String) -> String { Bundle.main.object(forInfoDictionaryKey: key) as? String ?? "" }

    private func section(_ title: String, @ViewBuilder rows: () -> some View) -> some View {
        VStack(alignment: .leading, spacing: 10) {
            Text(title).font(.caption.monospaced()).foregroundStyle(green).padding(.leading, 4).accessibilityAddTraits(.isHeader)
            VStack(spacing: 0) { rows() }.background(Color(white: 0.09), in: RoundedRectangle(cornerRadius: 22))
        }
        .padding(.top, 30)
    }

    private var line: some View { Rectangle().fill(.white.opacity(0.09)).frame(height: 1).padding(.leading, 54) }

    private func row(_ icon: String, _ label: String, _ under: String? = nil, tint: Color = .white, end: String? = "chevron.right", act: @escaping () -> Void) -> some View {
        Button(action: act) { Line(icon: icon, label: label, under: under, tint: tint, end: end) }.buttonStyle(.plain)
    }
}

private struct Line: View {
    let icon: String, label: String
    var under: String?
    var tint: Color = .white
    var end: String?

    var body: some View {
        HStack(spacing: 14) {
            Image(systemName: icon).font(.body).foregroundStyle(tint == .white ? green : tint).frame(width: 24)
            VStack(alignment: .leading, spacing: 2) {
                Text(label).font(.body).foregroundStyle(tint)
                if let under { Text(under).font(.footnote).foregroundStyle(dim) }
            }
            .multilineTextAlignment(.leading)
            Spacer(minLength: 8)
            if let end { Image(systemName: end).font(.footnote.bold()).foregroundStyle(.white.opacity(0.35)) }
        }
        .padding(.horizontal, 16).padding(.vertical, 11).frame(minHeight: 60)
        .contentShape(Rectangle())
    }
}

// MARK: The card

struct Figure: Identifiable, Equatable {
    let value: Int, label: String
    var id: String { label }
}

/// The Chrome leans out of its own picture. The card tilts with the phone, and light runs over it.
struct PlayerCard: View {
    @ObservedObject var stage: ChromeStage
    let front: Bool
    let caption: String, name: String
    let figures: [Figure]
    let backdrop: [String]
    let tall: CGFloat

    /// How far the head stands out above the card.
    static let out: CGFloat = 58
    /// Room above that for a tall hat, over the title of the page; and what the bottom of the card hides.
    static let hat: CGFloat = 80, hidden: CGFloat = 8
    private var picture: CGFloat { tall + Self.out + Self.hat - Self.hidden }
    @StateObject private var sway = Sway()
    @Environment(\.accessibilityReduceMotion) private var reduceMotion
    @Environment(\.scenePhase) private var scene

    var body: some View {
        let shape = RoundedRectangle(cornerRadius: 30, style: .continuous)
        ZStack(alignment: .bottom) {
            ZStack {
                CardBack(backdrop: backdrop)
                Glint(sway: sway)
            }
            .animation(.easeInOut(duration: 0.5), value: backdrop)
            .frame(height: tall).clipShape(shape).overlay(Rim(sway: sway))
            StageView(stage: stage, front: front)
                .frame(height: picture)
                // A wide hat may stand out of the sides too.
                .padding(.horizontal, -20).padding(.bottom, Self.hidden).padding(.top, -Self.hat)
                .opacity(stage.ready ? 1 : 0)
                .animation(.easeOut(duration: 0.5), value: stage.ready)
                .contentShape(Rectangle())
                .onTapGesture { stage.poke() }
                .gesture(Sideways { stage.turn(Float($0)) } letGo: { stage.turn(0, letGo: Float($0)) })
                .accessibilityHidden(true)
            CardFoot(caption: caption, name: name, figures: figures).padding(2.5).allowsHitTesting(false)
        }
        .modifier(Tilted(sway: sway))
        // Its light runs further than its edges.
        .contentShape(.accessibility, Rectangle())
        .accessibilityElement(children: .ignore)
        .accessibilityLabel("Your card. \(name), \(caption). " + figures.map { "\($0.value) \($0.label)" }.joined(separator: ", "))
        .onChange(of: front, initial: true) { _, now in
            if now { stage.card = true }
            sway.run(now && !reduceMotion)
        }
        .onChange(of: reduceMotion) { _, calm in sway.run(front && !calm) }
        .onChange(of: scene) { _, now in sway.run(now == .active && front && !reduceMotion) }
        .onReceive(sway.$lean) { if front, !stage.filming { stage.lean = SIMD2(Float($0.width), Float($0.height)) } }
        .sensoryFeedback(.impact(flexibility: .soft), trigger: stage.pokes)
    }
}

/// The Chrome's own background, or the app's night.
struct CardBack: View {
    let backdrop: [String]

    var body: some View {
        if backdrop.count == 4 { Scenery(backdrop: backdrop) } else {
            LinearGradient(colors: [Color(red: 0.09, green: 0.17, blue: 0.13), Color(white: 0.05)], startPoint: .top, endPoint: .bottom)
        }
    }
}

/// Who it is and what they did, at the bottom of the card.
struct CardFoot: View {
    let caption: String, name: String
    let figures: [Figure]

    var body: some View {
        VStack(alignment: .leading, spacing: 0) {
            Text(caption).font(.caption.monospaced()).foregroundStyle(.white.opacity(0.85))
            Text(name).font(.title.monospaced().bold()).foregroundStyle(.white).lineLimit(1).minimumScaleFactor(0.55)
            if !figures.isEmpty {
                // At their size, and smaller only when a great score takes the room.
                ViewThatFits(in: .horizontal) { row(rigid: true); row(rigid: false) }
                    .padding(.top, 12)
            }
        }
        .padding(.horizontal, 18).padding(.top, 70).padding(.bottom, 18)
        .frame(maxWidth: .infinity, alignment: .leading)
        .background {
            let night = Color(red: 0.055, green: 0.06, blue: 0.08)
            LinearGradient(stops: [.init(color: night.opacity(0), location: 0), .init(color: night.opacity(0.84), location: 0.38), .init(color: night, location: 0.64)], startPoint: .top, endPoint: .bottom)
        }
        .clipShape(UnevenRoundedRectangle(bottomLeadingRadius: 27.5, bottomTrailingRadius: 27.5, style: .continuous))
        // A card has the size it has: four figures side by side.
        .dynamicTypeSize(...DynamicTypeSize.xLarge)
    }

    private func row(rigid: Bool) -> some View {
        HStack(alignment: .top, spacing: 10) {
            ForEach(figures) { one in
                VStack(alignment: .leading, spacing: 1) {
                    Text(one.value.formatted()).font(.title3.monospaced().bold()).foregroundStyle(.white).contentTransition(.numericText())
                    Text(one.label).font(.caption).foregroundStyle(.white.opacity(0.72))
                }
                .lineLimit(1).minimumScaleFactor(rigid ? 1 : 0.6).fixedSize(horizontal: rigid, vertical: false)
                if one != figures.last { Spacer(minLength: 0) }
            }
        }
    }
}

/// A finger going sideways turns the Chrome; up and down, it is the page's.
private struct Sideways: UIGestureRecognizerRepresentable {
    let turn: (CGFloat) -> Void, letGo: (CGFloat) -> Void

    init(_ turn: @escaping (CGFloat) -> Void, letGo: @escaping (CGFloat) -> Void) { (self.turn, self.letGo) = (turn, letGo) }

    final class Judge: NSObject, UIGestureRecognizerDelegate {
        func gestureRecognizerShouldBegin(_ one: UIGestureRecognizer) -> Bool {
            guard let pan = one as? UIPanGestureRecognizer else { return true }
            let speed = pan.velocity(in: pan.view)
            return abs(speed.x) > abs(speed.y)
        }
    }

    func makeCoordinator(converter: CoordinateSpaceConverter) -> Judge { Judge() }

    func makeUIGestureRecognizer(context: Context) -> UIPanGestureRecognizer {
        let pan = UIPanGestureRecognizer()
        pan.maximumNumberOfTouches = 1
        pan.delegate = context.coordinator
        return pan
    }

    func handleUIGestureRecognizerAction(_ pan: UIPanGestureRecognizer, context: Context) {
        switch pan.state {
        case .began, .changed:
            turn(pan.translation(in: pan.view).x)
            pan.setTranslation(.zero, in: pan.view)
        case .ended, .cancelled, .failed: letGo(pan.velocity(in: pan.view).x)
        default: break
        }
    }
}

/// The colours of the medals' rims, which slide as the phone leans.
private struct Rim: View {
    @ObservedObject var sway: Sway
    var body: some View { RimLook(lean: sway.lean) }
}

struct RimLook: View {
    let lean: CGSize
    private static let colours: [Color] = [
        .white, Color(red: 0.55, green: 0.75, blue: 1), Color(red: 0.78, green: 0.45, blue: 1), .white, Color(red: 0.4, green: 1, blue: 0.85),
        Color(red: 1, green: 0.86, blue: 0.6), Color(red: 1, green: 0.6, blue: 0.8), .white,
    ]

    var body: some View {
        RoundedRectangle(cornerRadius: 30, style: .continuous)
            .strokeBorder(AngularGradient(colors: Self.colours, center: .center, angle: .degrees(210 + lean.width * 70)), lineWidth: 2.5)
    }
}

private struct Glint: View {
    @ObservedObject var sway: Sway
    var body: some View { GlintLook(lean: sway.lean) }
}

struct GlintLook: View {
    let lean: CGSize

    var body: some View {
        LinearGradient(stops: [.init(color: .clear, location: 0.36), .init(color: .white.opacity(0.4), location: 0.48), .init(color: .white.opacity(0.06), location: 0.53), .init(color: .clear, location: 0.6)],
                       // The light slides, not its picture: a picture has edges, seen once the card leans far.
                       startPoint: UnitPoint(x: -0.41 + lean.width * 0.52, y: -0.3 + lean.height * 0.15), endPoint: UnitPoint(x: 1.19 + lean.width * 0.52, y: 1.3 + lean.height * 0.15))
    }
}

private struct Tilted: ViewModifier {
    @ObservedObject var sway: Sway

    func body(content: Content) -> some View {
        content
            .rotation3DEffect(.degrees(sway.lean.width * 7), axis: (0, 1, 0), perspective: 0.5)
            .rotation3DEffect(.degrees(-sway.lean.height * 5), axis: (1, 0, 0), perspective: 0.5)
    }
}

/// How the phone leans, from -1 to 1 each way, against how it has been held for the last seconds.
@MainActor
private final class Sway: ObservableObject {
    @Published private(set) var lean = CGSize.zero
    private let motion = CMMotionManager()
    private var rest: CGSize?

    func run(_ on: Bool) {
        #if DEBUG
        // Development: `-lean 0.8` at launch holds the card at an angle.
        if on, let held = UserDefaults.standard.string(forKey: "lean").flatMap(Double.init) { lean = CGSize(width: held, height: 0) }
        #endif
        guard on, motion.isDeviceMotionAvailable else {
            if motion.isDeviceMotionActive { motion.stopDeviceMotionUpdates() }
            rest = nil
            if !on, lean != .zero { lean = .zero }
            return
        }
        guard !motion.isDeviceMotionActive else { return }
        motion.deviceMotionUpdateInterval = 1 / 60
        motion.startDeviceMotionUpdates(to: .main) { [weak self] now, _ in
            guard let gravity = now?.gravity else { return }
            MainActor.assumeIsolated { self?.feel(CGSize(width: gravity.x, height: gravity.z)) }
        }
    }

    private func feel(_ now: CGSize) {
        var rest = rest ?? now
        rest.width += (now.width - rest.width) * 0.012
        rest.height += (now.height - rest.height) * 0.012
        self.rest = rest
        func toward(_ from: CGFloat, _ want: CGFloat) -> CGFloat { from + (min(1, max(-1, want * 2.6)) - from) * 0.14 }
        let next = CGSize(width: toward(lean.width, now.width - rest.width), height: toward(lean.height, now.height - rest.height))
        // A phone on a table draws nothing again.
        if abs(next.width - lean.width) + abs(next.height - lean.height) > 0.0008 { lean = next }
    }
}
