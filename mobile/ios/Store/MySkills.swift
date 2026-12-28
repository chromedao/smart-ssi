import SwiftUI

private let green = Color(red: 0, green: 1, blue: 0.255)
private let dim = Color.white.opacity(0.6)

/// The App Store version has the skills of the game only: no proofs, no key, nothing on Solana.
@MainActor
final class BadgeModel: ObservableObject {
    @Published var tab = Tab.chrome

    init() {
        #if DEBUG
        // Development: `-tab skills` opens a tab at launch.
        if let name = UserDefaults.standard.string(forKey: "tab") { tab = ["skills": Tab.skills, "me": .me][name] ?? .chrome }
        #endif
    }
}

/// A medal on the wall: something the player learns in the Hub (its own list is in lib/skills.ts, and it says which are learnt).
struct Skill: Identifiable {
    /// Its name in the Hub.
    let id: String
    let title: String
    /// How to learn it, and what the player did.
    let how: String, done: String
    /// Not named before it is found.
    var secret = false
    /// Its shape in Medals.usdz.
    var symbol: String { id }

    func name(_ learnt: Bool) -> String { secret && !learnt ? "Not found yet" : title }

    static let hub = [
        Skill(id: "wingsuit", title: "Wingsuit", how: "Find the wingsuit, jump off the Hub and fly back.", done: "You jumped off the Hub and flew back."),
        Skill(id: "freefall", title: "Free fall", how: "Fall 1500 m down THE FALL in one go.", done: "You fell 1500 m in one go."),
        Skill(id: "lighteater", title: "The Light-eater", how: "Beat what waits 1800 m down THE FALL.", done: "You beat it, and your Ring fires its light."),
        Skill(id: "bicycle", title: "Bicycle", how: "Something waits under the Hub, for whoever goes deep enough.", done: "You built it with your own hands, under THE FALL.", secret: true),
        Skill(id: "rockstar", title: "Rockstar", how: "Something waits under the Hub, for whoever goes deep enough.", done: "Someone in the Bubbles taught you, step by step.", secret: true),
    ]

    /// The same names as in the TestFlight version (Proofs/MySkills.swift), which has proofs too.
    static let ready: [Skill] = [], all = hub

    @MainActor func earned(_ model: BadgeModel, _ player: Player?) -> Bool { learnt(player) != nil }

    func learnt(_ player: Player?) -> Player.Learnt? { player?.skills?.first { $0.id == id } }
}

/// The wall of medals. Touching one opens it: what they did, or how to learn it.
struct SkillsTab: View {
    @ObservedObject var model: BadgeModel
    @ObservedObject var account: HubAccount
    let front: Bool
    @StateObject private var stage = MedalStage(Skill.all.map { ($0.id, $0.symbol) }, secret: Set(Skill.all.filter(\.secret).map(\.symbol)))
    @Environment(\.accessibilityReduceMotion) private var reduceMotion
    @State private var open: Skill?
    @State private var touched = 0
    /// The height of the page, which the medals' own picture follows.
    @State private var tall: CGFloat = 852

    var body: some View {
        ZStack {
            Color.black.ignoresSafeArea()
            wall
            if let open {
                SkillPage(skill: open, learnt: open.learnt(account.player), signedIn: account.signedIn, stage: stage, close: close)
                    .transition(.asymmetric(insertion: .opacity.animation(.easeOut(duration: 0.28).delay(0.16)), removal: .opacity.animation(.easeOut(duration: 0.14))))
            }
        }
        .toolbar(open == nil ? .visible : .hidden, for: .tabBar)
        .onGeometryChange(for: CGFloat.self) { $0.frame(in: .global).maxY } action: { stage.screen = $0 + 100 }
        .onAppear { stage.asleep = false; stage.calm = reduceMotion }
        .onDisappear { stage.asleep = true }
        .onChange(of: reduceMotion) { _, calm in stage.calm = calm }
        .onChange(of: account.player?.skills, initial: true) { light() }
        // The game may have taught something since: the medal lights up under the player's eyes.
        .task(id: front) { if front { await account.refresh() } }
        .sensoryFeedback(.selection, trigger: touched)
        #if DEBUG
        // Development: `-skill wingsuit` at launch opens a medal.
        .task {
            guard let id = UserDefaults.standard.string(forKey: "skill"), let skill = Skill.all.first(where: { $0.id == id }) else { return }
            try? await Task.sleep(for: .seconds(2))
            show(skill)
        }
        #endif
    }

    // MARK: The wall

    private var wall: some View {
        ScrollView {
            // The medals scroll with the page: they lie on the same sheet, under the words, and stay when these go.
            ZStack(alignment: .top) {
                medals
                VStack(alignment: .leading, spacing: 0) {
                    VStack(alignment: .leading, spacing: 4) {
                        Text("CHROMES COMPANION").font(.caption.monospaced()).foregroundStyle(green)
                        // Side by side, or one under the other in large text.
                        ViewThatFits(in: .horizontal) {
                            HStack(alignment: .lastTextBaseline) { heading; Spacer(minLength: 8); count }
                            VStack(alignment: .leading, spacing: 4) { heading; count }
                        }
                    }
                    if stage.failed {
                        Text("The medals could not be drawn. Your skills still work.").font(.subheadline).foregroundStyle(dim).padding(.top, 10)
                    }
                    Text(hubLine).font(.subheadline).foregroundStyle(dim).padding(.top, 14)
                    VStack(spacing: 34) { ForEach(Skill.all) { slot($0) } }.padding(.top, 34)
                }
                .padding(20)
                .opacity(open == nil ? 1 : 0)
                .animation(.easeOut(duration: open == nil ? 0.3 : 0.14), value: open == nil)
                .coordinateSpace(.named("wall"))
                .onGeometryChange(for: CGRect.self) { $0.frame(in: .global) } action: { stage.origin = $0.origin; stage.page = $0.size; tall = $0.height }
            }
        }
        .scrollIndicators(.hidden)
        .scrollDisabled(open != nil)
        .refreshable {
            await account.refresh()
        }
        .accessibilityHidden(open != nil)
        .overlay(alignment: .top) {
            // What scrolls away goes dark before it meets the clock.
            LinearGradient(stops: [.init(color: .black, location: 0.72), .init(color: .clear, location: 1)], startPoint: .top, endPoint: .bottom)
                .frame(height: 70).ignoresSafeArea().allowsHitTesting(false).frame(height: 0, alignment: .bottom)
        }
    }

    private var heading: some View {
        Text("My Skills").font(.largeTitle.monospaced().bold()).lineLimit(1).foregroundStyle(.white)
    }

    /// Without an account, or from an older Hub, nothing is known.
    @ViewBuilder private var count: some View {
        if account.player?.skills != nil {
            Text("\(Skill.all.filter(has).count) of \(Skill.all.count) learned").font(.footnote.monospaced()).lineLimit(1).foregroundStyle(dim).contentTransition(.numericText())
        }
    }

    private var medals: some View {
        StageView(stage: stage, front: front)
            .frame(maxWidth: .infinity).frame(height: tall)
            .opacity(stage.ready ? 1 : 0)
            .animation(.easeOut(duration: 0.5), value: stage.ready)
            .allowsHitTesting(false)
            .accessibilityHidden(true)
    }

    /// The medal, and beside it what it is for.
    private func slot(_ skill: Skill) -> some View {
        let has = has(skill)
        return Button { touched += 1; show(skill) } label: {
            HStack(spacing: 22) {
                Color.clear.frame(width: 140, height: 140)
                    .onGeometryChange(for: CGRect.self) { $0.frame(in: .named("wall")) } action: { stage.place(skill.id, $0) }
                VStack(alignment: .leading, spacing: 6) {
                    Text(has ? "LEARNED" : "TO LEARN").font(.caption2.monospaced()).foregroundStyle(has ? green : dim)
                    Text(skill.name(has)).font(.title3.monospaced().bold()).foregroundStyle(.white)
                    Text(has ? skill.done : skill.how).font(.subheadline).foregroundStyle(dim)
                }
                .multilineTextAlignment(.leading)
                .fixedSize(horizontal: false, vertical: true)
                .frame(maxWidth: .infinity, alignment: .leading)
            }
            .contentShape(Rectangle())
        }
        .buttonStyle(.plain)
        .accessibilityElement(children: .combine)
        .accessibilityAddTraits(.isButton)
    }

    // MARK: What happens

    private var hubLine: String {
        account.signedIn ? "The game teaches you skills. Play to learn them." : "The game teaches you skills. Sign in on the Chromes tab to see yours."
    }
    private func has(_ skill: Skill) -> Bool { skill.learnt(account.player) != nil }
    private func light() { for skill in Skill.all { stage.light(skill.id, has(skill)) } }

    private func show(_ skill: Skill) {
        stage.show(skill.id)
        withAnimation { open = skill }
    }

    private func close() {
        stage.hide()
        withAnimation { open = nil }
    }
}

/// One medal, opened: it turns under the finger.
private struct SkillPage: View {
    let skill: Skill
    let learnt: Player.Learnt?
    let signedIn: Bool
    let stage: MedalStage
    let close: () -> Void
    @Environment(\.openURL) private var openURL

    var body: some View {
        GeometryReader { box in
            VStack(spacing: 0) {
                HStack { round("chevron.left", "Back", act: close); Spacer() }
                Color.clear
                    .frame(width: min(300, box.size.height * 0.35), height: min(300, box.size.height * 0.35))
                    .onGeometryChange(for: CGRect.self) { $0.frame(in: .global) } action: { stage.hero = $0 }
                    .frame(maxWidth: .infinity)
                    .contentShape(Rectangle())
                    .gesture(stage.drag())
                    .accessibilityElement()
                    .accessibilityLabel("\(skill.name(learnt != nil)) medal, in 3D")
                    .padding(.top, -8)
                words
                if learnt == nil { button("PLAY THE HUB") { openURL(HubAccount.hub) } }
            }
            .padding(.horizontal, 20).padding(.top, 12).padding(.bottom, 14)
        }
        .accessibilityAddTraits(.isModal)
        .accessibilityAction(.escape, close)
    }

    /// What they did and when, or how to learn it.
    private var words: some View {
        ScrollView {
            VStack(spacing: 8) {
                Text(skill.name(learnt != nil)).font(.title.monospaced().bold()).foregroundStyle(.white).padding(.bottom, 18)
                Text(learnt == nil ? "HOW TO LEARN IT" : "LEARNED IN THE GAME").font(.caption.monospaced()).foregroundStyle(green).padding(.bottom, 4)
                Text(learnt == nil ? skill.how : skill.done).foregroundStyle(.white)
                if let day = learnt?.day {
                    Text(day.formatted(date: .long, time: .omitted)).font(.footnote).foregroundStyle(dim).padding(.top, 10)
                } else if learnt == nil {
                    Text(signedIn ? "Play with the account you use here, and the medal lights up by itself." : "Sign in on the Chromes tab, and play with the same account: the medal lights up by itself.")
                        .font(.footnote).foregroundStyle(dim).padding(.top, 10)
                }
            }
            .multilineTextAlignment(.center)
            .fixedSize(horizontal: false, vertical: true)
            .frame(maxWidth: .infinity)
            .padding(.top, 20).padding(.bottom, 12)
        }
        .scrollBounceBehavior(.basedOnSize)
        .scrollIndicators(.hidden)
    }

    private func round(_ icon: String, _ label: String, act: @escaping () -> Void) -> some View {
        Button(action: act) { sign(icon) }.buttonStyle(.plain).accessibilityLabel(label)
    }

    private func sign(_ icon: String) -> some View {
        Image(systemName: icon).font(.headline).foregroundStyle(.white)
            .frame(width: 44, height: 44).contentShape(Circle())
            .floating(tint: nil, plain: .white.opacity(0.1), in: Circle())
    }

    private func button(_ title: String, act: @escaping () -> Void) -> some View {
        Button(action: act) {
            Text(title).font(.headline.monospaced()).foregroundStyle(.white)
                .minimumScaleFactor(0.7).lineLimit(1).padding(.horizontal, 16)
                .frame(maxWidth: .infinity, minHeight: 56).contentShape(Capsule())
                .floating(tint: green.opacity(0.4), plain: Color(red: 0, green: 0.42, blue: 0.13), in: Capsule())
        }
        .buttonStyle(.plain)
    }
}

extension Player.Learnt {
    var day: Date? { at.flatMap { try? Date($0, strategy: Date.ISO8601FormatStyle(includingFractionalSeconds: true)) } }
}
