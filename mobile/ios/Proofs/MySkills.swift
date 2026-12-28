import SwiftUI

private let green = Color(red: 0, green: 1, blue: 0.255)
private let dim = Color.white.opacity(0.6)

/// A medal on the wall: a source the phone can check, or something learnt in the Hub.
struct Skill: Identifiable {
    let id: String
    let title: String
    /// Its shape in Medals.usdz.
    let symbol: String
    var source: Source?
    /// For a skill of the Hub: its name there, how to learn it, and what the player did.
    var game: (id: String, how: String, done: String)?

    /// Not named before it is found.
    private(set) var secret = false

    var available: Bool { source?.status == .available }

    /// What the phone can check today, then what holders vote on.
    static let ready = sources.filter { $0.status == .available }.map(Skill.init)
    static let next = sources.filter { $0.status == .proposed }.map(Skill.init)
    /// Playing the Hub builds skills: these are the Hub's own (lib/skills.ts), and it says which are learnt.
    func name(_ learnt: Bool) -> String { secret && !learnt ? "Not found yet" : title }

    static let hub = [
        Skill("wingsuit", "Wingsuit", "Find the wingsuit, jump off the Hub and fly back.", "You jumped off the Hub and flew back."),
        Skill("freefall", "Free fall", "Fall 1500 m down THE FALL in one go.", "You fell 1500 m in one go."),
        Skill("lighteater", "The Light-eater", "Beat what waits 1800 m down THE FALL.", "You beat it, and your Ring fires its light."),
        Skill("bicycle", "Bicycle", "Something waits under the Hub, for whoever goes deep enough.", "You built it with your own hands, under THE FALL.", secret: true),
        Skill("rockstar", "Rockstar", "Something waits under the Hub, for whoever goes deep enough.", "Someone in the Bubbles taught you, step by step.", secret: true),
    ]
    static let all = ready + hub + next

    /// The player has it: on Solana, or learnt in the game.
    @MainActor func earned(_ model: BadgeModel, _ player: Player?) -> Bool {
        source?.family.flatMap(model.badge) != nil || (game != nil && player?.skills?.contains { $0.id == game?.id } == true)
    }

    private init(_ name: String, _ title: String, _ how: String, _ done: String, secret: Bool = false) {
        self.secret = secret
        (id, self.title, symbol, game) = ("hub.\(name)", title, name, (name, how, done))
    }

    private init(_ source: Source) {
        (id, title, self.source) = (source.id, source.skill, source)
        symbol = ["github": "developer", "apple_music": "listener", "discord": "dao", "strava": "athlete", "steam": "gamer"][source.id] ?? source.id
    }
}

/// The wall of medals. Touching one opens it: what it says and who to show it to, or how to earn it.
struct SkillsTab: View {
    @ObservedObject var model: BadgeModel
    @ObservedObject var account: HubAccount
    let front: Bool
    @StateObject private var stage = MedalStage(Skill.all.map { ($0.id, $0.symbol) }, secret: Set(Skill.all.filter(\.secret).map(\.symbol)))
    @Environment(\.accessibilityReduceMotion) private var reduceMotion
    @State private var open: Skill?
    @State private var showing = false
    @State private var says: String?
    @State private var touched = 0
    /// The height of the page, which the medals' own picture follows.
    @State private var tall: CGFloat = 852

    var body: some View {
        ZStack {
            Color.black.ignoresSafeArea()
            wall
            if let open {
                SkillPage(skill: open, badge: badge(open), learnt: learnt(open), signedIn: account.signedIn, model: model, stage: stage, showing: $showing, close: close)
                    .transition(.asymmetric(insertion: .opacity.animation(.easeOut(duration: 0.28).delay(0.16)), removal: .opacity.animation(.easeOut(duration: 0.14))))
            }
        }
        .overlay(alignment: .bottom) { if let says, open == nil { note(says) } }
        .toolbar(open == nil ? .visible : .hidden, for: .tabBar)
        .onGeometryChange(for: CGFloat.self) { $0.frame(in: .global).maxY } action: { stage.screen = $0 + 100 }
        .onAppear { stage.asleep = false; stage.calm = reduceMotion }
        .onDisappear { stage.asleep = true }
        .onChange(of: reduceMotion) { _, calm in stage.calm = calm }
        .onChange(of: model.badges.map(\.family), initial: true) { light() }
        .onChange(of: account.player?.skills) { light() }
        // The game may have taught something since: the medal lights up under the player's eyes.
        .task(id: front) { if front { await account.refresh() } }
        .onChange(of: model.issued) { celebrate() }
        .sensoryFeedback(.selection, trigger: touched)
        .sensoryFeedback(.success, trigger: model.issued)
        #if DEBUG
        // Development: `-skill github` at launch opens a medal, `-showSkill YES` its code.
        .task {
            guard let id = UserDefaults.standard.string(forKey: "skill"), let skill = Skill.all.first(where: { $0.id == id }) else { return }
            try? await Task.sleep(for: .seconds(2))
            show(skill)
            if UserDefaults.standard.bool(forKey: "showSkill") { withAnimation { showing = true } }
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
                    if model.unreachable {
                        Text("Your skills could not be read. Pull down to try again.").font(.subheadline).foregroundStyle(dim).padding(.top, 10)
                    }
                    if stage.failed {
                        Text("The medals could not be drawn. Your skills still work.").font(.subheadline).foregroundStyle(dim).padding(.top, 10)
                    }
                    shelf(Skill.ready, across: 2).padding(.top, 34)
                    heading("FROM THE HUB", hubLine)
                    shelf(Skill.hub, across: 3).padding(.top, 20)
                    heading("NEXT", "Chrome holders vote on which come first.")
                    shelf(Skill.next, across: 3).padding(.top, 20)
                    VStack(alignment: .leading, spacing: 14) {
                        Text("A skill proves one thing about you, without giving away the account behind it. It is public on Solana: apps and DAO votes check it directly.")
                            .font(.footnote).foregroundStyle(dim)
                        Link(destination: suggestSourceURL) { Label("Suggest a skill", systemImage: "plus.bubble").frame(minHeight: 44) }
                            .font(.callout).tint(green)
                    }
                    .padding(.top, 40)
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
            async let player: Void = account.refresh()
            await model.refresh()
            await player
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

    @ViewBuilder private var count: some View {
        if model.loaded {
            Text("\(earned) of \(Skill.ready.count + (hubTells ? Skill.hub.count : 0)) earned").font(.footnote.monospaced()).lineLimit(1).foregroundStyle(dim).contentTransition(.numericText())
        } else {
            ProgressView().tint(green).accessibilityLabel("Looking for your skills on Solana")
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

    private func heading(_ title: String, _ line: String) -> some View {
        VStack(alignment: .leading, spacing: 6) {
            Text(title).font(.caption.monospaced()).foregroundStyle(green)
            Text(line).font(.subheadline).foregroundStyle(dim)
        }
        .padding(.top, 46)
        .accessibilityElement(children: .combine)
        .accessibilityAddTraits(.isHeader)
    }

    private func shelf(_ skills: [Skill], across: Int) -> some View {
        LazyVGrid(columns: Array(repeating: GridItem(.flexible(), spacing: across == 2 ? 14 : 10, alignment: .top), count: across), spacing: 26) {
            ForEach(skills) { skill in slot(skill, big: across == 2) }
        }
    }

    private func slot(_ skill: Skill, big: Bool) -> some View {
        let badge = badge(skill)
        return Button { touch(skill) } label: {
            VStack(spacing: 0) {
                Color.clear.aspectRatio(1, contentMode: .fit).frame(maxWidth: big ? 158 : 92)
                    .onGeometryChange(for: CGRect.self) { $0.frame(in: .named("wall")) } action: { stage.place(skill.id, $0) }
                Text(badge?.title ?? skill.name(has(skill)))
                    .font(big ? .subheadline.monospaced().bold() : .caption.monospaced()).foregroundStyle(big || has(skill) ? .white : dim)
                    .padding(.top, big ? 16 : 10)
                if big, let source = skill.source {
                    Text(badge == nil ? "Get it" : source.name).font(.footnote).foregroundStyle(badge == nil ? green : dim)
                }
            }
            .multilineTextAlignment(.center)
            .frame(maxWidth: .infinity)
            .contentShape(Rectangle())
        }
        .buttonStyle(.plain)
        .accessibilityElement(children: .ignore)
        .accessibilityLabel(badge?.title ?? skill.name(has(skill)))
        .accessibilityValue(has(skill) ? "Earned" : skill.available || (skill.game != nil && hubTells) ? "Not earned yet" : "Coming later")
        .accessibilityAddTraits(.isButton)
    }

    private func note(_ text: String) -> some View {
        Text(text).font(.subheadline).foregroundStyle(.white).multilineTextAlignment(.center)
            .padding(.horizontal, 18).padding(.vertical, 12)
            .floating(tint: nil, plain: Color(white: 0.12), in: RoundedRectangle(cornerRadius: 20))
            .padding(.horizontal, 40).padding(.bottom, 14)
            .transition(.opacity.combined(with: .offset(y: 8)))
            .task(id: touched) {
                try? await Task.sleep(for: .seconds(2.8))
                if !Task.isCancelled { withAnimation(.easeOut(duration: 0.25)) { says = nil } }
            }
    }

    // MARK: What happens

    private var earned: Int { (Skill.ready + Skill.hub).filter(has).count }
    /// Whether the Hub said what this player learnt; without an account, or from an older Hub, nothing is known.
    private var hubTells: Bool { account.player?.skills != nil }
    private var hubLine: String {
        if hubTells { return "The game teaches you skills. Play to learn them." }
        return account.signedIn ? "The game teaches you skills." : "The game teaches you skills. Sign in on the Chromes tab to see yours."
    }
    private func learnt(_ skill: Skill) -> Player.Learnt? { account.player?.skills?.first { $0.id == skill.game?.id } }
    private func has(_ skill: Skill) -> Bool { badge(skill) != nil || learnt(skill) != nil }
    private func light() { for skill in Skill.all { stage.light(skill.id, has(skill)) } }
    private func badge(_ skill: Skill) -> Badge? { skill.source?.family.flatMap(model.badge) }

    private func touch(_ skill: Skill) {
        touched += 1
        if skill.available || skill.game != nil { return show(skill) }
        stage.turn(skill.id)
        let line = "Coming later. Chrome holders vote on what comes next."
        withAnimation(.easeOut(duration: 0.25)) { says = line }
        AccessibilityNotification.Announcement(line).post()
    }

    private func show(_ skill: Skill) {
        stage.show(skill.id)
        withAnimation { (open, showing, says) = (skill, false, nil) }
    }

    private func close() {
        stage.hide()
        withAnimation { (open, showing) = (nil, false) }
    }

    /// A skill was just recorded: its medal comes forward, and lights up once the page is seen again.
    private func celebrate() {
        guard let skill = Skill.ready.first(where: { $0.source?.family == model.justIssued }) else { return }
        show(skill)
        stage.dim(skill.id)
        Task {
            try? await Task.sleep(for: .milliseconds(750))
            stage.wake(skill.id)
        }
    }
}

/// One medal, opened: it turns under the finger.
private struct SkillPage: View {
    let skill: Skill
    let badge: Badge?
    let learnt: Player.Learnt?
    let signedIn: Bool
    @ObservedObject var model: BadgeModel
    let stage: MedalStage
    @Binding var showing: Bool
    let close: () -> Void
    @State private var removing = false
    @Environment(\.openURL) private var openURL

    var body: some View {
        GeometryReader { box in
            VStack(spacing: 0) {
                HStack {
                    round("chevron.left", "Back") { if showing { withAnimation(.easeInOut(duration: 0.3)) { showing = false } } else { close() } }
                    Spacer()
                    if let badge, !showing { menu(badge) }
                }
                Color.clear
                    .frame(width: showing ? 140 : min(300, box.size.height * 0.35), height: showing ? 140 : min(300, box.size.height * 0.35))
                    .onGeometryChange(for: CGRect.self) { $0.frame(in: .global) } action: { stage.hero = $0 }
                    .frame(maxWidth: .infinity)
                    .contentShape(Rectangle())
                    .gesture(stage.drag())
                    .accessibilityElement()
                    .accessibilityLabel("\(title) medal, in 3D")
                    .padding(.top, showing ? -30 : -8)
                if showing, let badge {
                    ShowSkill(title: title, link: { model.showLink(badge.family) }).padding(.top, 14).transition(.opacity)
                } else {
                    foot.transition(.opacity)
                }
            }
            .padding(.horizontal, 20).padding(.top, 12).padding(.bottom, 14)
        }
        .accessibilityAddTraits(.isModal)
        .accessibilityAction(.escape, close)
        .confirmationDialog("Remove this skill?", isPresented: $removing, titleVisibility: .visible) {
            Button("Remove", role: .destructive) { if let badge { model.removeBadge(badge.family) } }
        } message: {
            Text("Apps will no longer see it. You can get it again at any time.")
        }
    }

    private var title: String { badge?.title ?? skill.name(learnt != nil) }

    private var foot: some View {
        VStack(spacing: 0) {
            ScrollView {
                VStack(spacing: 0) {
                    Text(title).font(.title.monospaced().bold()).foregroundStyle(.white)
                    Text(badge?.origin ?? skill.source?.name ?? "The Hub").font(.subheadline).foregroundStyle(dim).padding(.top, 4)
                    Group {
                        if let badge { SkillFacts(badge: badge) } else if let source = skill.source { offer(source) } else if let game = skill.game { play(game) }
                    }
                    .padding(.top, 26)
                }
                .multilineTextAlignment(.center)
                .frame(maxWidth: .infinity)
                .padding(.top, 20).padding(.bottom, 12)
            }
            .scrollBounceBehavior(.basedOnSize)
            .scrollIndicators(.hidden)
            if badge != nil {
                button("SHOW TO SOMEONE") { stage.turn(skill.id, 9); withAnimation(.easeInOut(duration: 0.35)) { showing = true } }
            } else if let source = skill.source {
                button("VERIFY WITH \(source.name.uppercased())") { model.start(source.id) }
            } else if learnt == nil {
                button("PLAY THE HUB") { openURL(HubAccount.hub) }
            }
        }
        .animation(.easeOut(duration: 0.3), value: badge == nil)
    }

    private func offer(_ source: Source) -> some View {
        VStack(spacing: 8) {
            Text("WHAT IT SHOWS").font(.caption.monospaced()).foregroundStyle(green).padding(.bottom, 4)
            ForEach(source.shares, id: \.self) { Text($0).foregroundStyle(.white) }
            Text("Your phone checks it. Only this is shared, after you agree.").font(.footnote).foregroundStyle(dim).padding(.top, 10)
        }
        .fixedSize(horizontal: false, vertical: true)
    }

    /// A skill of the game: what they did and when, or how to learn it.
    private func play(_ game: (id: String, how: String, done: String)) -> some View {
        VStack(spacing: 8) {
            Text(learnt == nil ? "HOW TO LEARN IT" : "LEARNED IN THE GAME").font(.caption.monospaced()).foregroundStyle(green).padding(.bottom, 4)
            Text(learnt == nil ? game.how : game.done).foregroundStyle(.white)
            if let day = learnt?.day {
                Text(day.formatted(date: .long, time: .omitted)).font(.footnote).foregroundStyle(dim).padding(.top, 10)
            } else if learnt == nil {
                Text(signedIn ? "Play with the account you use here, and the medal lights up by itself." : "Sign in on the Chromes tab, and play with the same account: the medal lights up by itself.")
                    .font(.footnote).foregroundStyle(dim).padding(.top, 10)
            }
        }
        .fixedSize(horizontal: false, vertical: true)
    }

    private func menu(_ badge: Badge) -> some View {
        Menu {
            Button("Update", systemImage: "arrow.clockwise") { model.start(skill.id) }
            if let url = badge.explorer { Link(destination: url) { Label("See it on Solana (test network)", systemImage: "arrow.up.right.square") } }
            Button("Remove", systemImage: "trash", role: .destructive) { removing = true }
        } label: {
            if model.removing { ProgressView().tint(.white).frame(width: 44, height: 44) } else { sign("ellipsis") }
        }
        .disabled(model.removing)
        .accessibilityLabel("Skill options")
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

/// Three numbers, one bar and the day it was checked.
private struct SkillFacts: View {
    let badge: Badge

    var body: some View {
        VStack(spacing: 0) {
            HStack(alignment: .top, spacing: 0) {
                ForEach(Array(badge.figures.enumerated()), id: \.offset) { i, figure in
                    if i > 0 { Rectangle().fill(.white.opacity(0.2)).frame(width: 0.5, height: 48) }
                    VStack(spacing: 2) {
                        Text(figure.value).font(.title2.monospaced().bold()).foregroundStyle(.white).lineLimit(1).minimumScaleFactor(0.6)
                        Text(figure.label).font(.footnote).foregroundStyle(dim)
                    }
                    .padding(.horizontal, 4)
                    .frame(maxWidth: .infinity)
                    .accessibilityElement(children: .combine)
                }
            }
            if !shares.isEmpty {
                GeometryReader { box in
                    let room = box.size.width - 2 * CGFloat(shares.count - 1), all = CGFloat(max(1, shares.reduce(0) { $0 + $1.percent }))
                    HStack(spacing: 2) {
                        ForEach(Array(shares.enumerated()), id: \.offset) { i, share in
                            Capsule().fill(tone(i)).frame(width: max(3, room * CGFloat(share.percent) / all))
                        }
                    }
                }
                .frame(height: 5).padding(.top, 26).accessibilityHidden(true)
                keys.font(.footnote).foregroundStyle(.white.opacity(0.78)).lineSpacing(5).padding(.top, 12)
                    .accessibilityLabel(shares.map { "\($0.name) \($0.percent)%" }.joined(separator: ", "))
            }
            if let hint = badge.hint { Text(hint).font(.footnote).foregroundStyle(dim).padding(.top, 14) }
            if let day = badge.verifiedAt {
                Text("Verified \(day.formatted(date: .abbreviated, time: .omitted))").font(.footnote).foregroundStyle(dim).padding(.top, 14)
            }
        }
        .fixedSize(horizontal: false, vertical: true)
    }

    private var shares: [(name: String, percent: Int)] { badge.shares }

    /// Metal, from bright to dark, as many tones as there are names.
    private func tone(_ i: Int) -> Color { Color(white: 0.86 - 0.62 * Double(i) / Double(max(1, shares.count - 1))) }

    /// One text, so it wraps like one; a name never leaves its number.
    private var keys: Text {
        shares.enumerated().reduce(Text(verbatim: "")) { line, one in
            let dot = Text(Image(systemName: "circle.fill")).font(.system(size: 7)).foregroundStyle(tone(one.offset)).baselineOffset(2)
            let words = "\u{a0}\u{a0}\(one.element.name) \(one.element.percent)%".replacingOccurrences(of: " ", with: "\u{a0}")
            return line + dot + Text(verbatim: words + (one.offset < shares.count - 1 ? "    " : ""))
        }
    }
}

extension Player.Learnt {
    var day: Date? { at.flatMap { try? Date($0, strategy: Date.ISO8601FormatStyle(includingFractionalSeconds: true)) } }
}

extension Badge {
    var title: String {
        switch kind {
        case .developer(let facts): facts.title
        case .listener: "Listener"
        }
    }

    var origin: String {
        switch kind {
        case .developer(let facts): "@\(facts.login) · GitHub"
        case .listener: "Apple Music"
        }
    }

    var figures: [(value: String, label: String)] {
        switch kind {
        case .developer(let facts) where facts.version == 2:
            [("\(facts.sinceYear)", "coding since"), (facts.contributions12m.formatted(), "contributions"), ("\(facts.reposContributed)", "projects")]
        case .developer(let facts):
            [("\(facts.publicRepos)", "public repositories"), ("\(facts.accountAgeYears)", facts.accountAgeYears == 1 ? "year on GitHub" : "years on GitHub")]
        case .listener(let music):
            music.genres.filter { $0.name != "Other" }.prefix(1).map { ("\($0.percent)%", $0.name.lowercased()) }
                + (music.librarySize > 0 ? [("\(music.tracks)", "songs sampled"), (music.librarySize.formatted(), "songs owned")] : [("\(music.tracks)", "recent plays")])
        }
    }

    var shares: [(name: String, percent: Int)] {
        switch kind {
        case .developer(let facts): facts.languages
        case .listener(let music): music.genres
        }
    }

    /// What a skill made with an older app is missing.
    var hint: String? {
        guard case .developer(let facts) = kind, facts.version != 2, !facts.active else { return nil }
        return "Update it: the skill now counts your contributions to every project, your languages and since when you code."
    }
}
