import SwiftUI

/// Something to try on, and its colours: Traits/fitting.json, built with its picture by mobile/scripts/build-fitting.mjs.
struct Accessory: Decodable, Identifiable, Equatable {
    enum Slot: String, Codable { case head, face }
    struct Hue: Decodable, Equatable { let name: String, tint: String }
    let model: String, slot: Slot
    /// The hair that goes under this hat, or round these horns.
    let under: String?
    let colors: [Hue]
    var id: String { model }

    static let all: [Accessory] = {
        guard let url = Bundle.main.url(forResource: "fitting", withExtension: "json"), let data = try? Data(contentsOf: url),
              let all = try? JSONDecoder().decode([Accessory].self, from: data) else {
            NSLog("[chrome] nothing to try on")
            return []
        }
        return all
    }()

    static func named(_ model: String) -> Accessory? { all.first { $0.model == model } }

    /// Read once, then kept.
    @MainActor func picture(_ tint: String?) -> UIImage? {
        guard let tint = tint ?? colors.first?.tint else { return nil }
        let file = "\(model)-\(tint.dropFirst())"
        if let known = Self.pictures[file] { return known }
        let made = Bundle.main.url(forResource: file, withExtension: "webp").flatMap { UIImage(contentsOfFile: $0.path) }
        Self.pictures[file] = made
        return made
    }
    @MainActor private static var pictures: [String: UIImage] = [:]
}

/// What the player tries on, over what their Chrome wears. It lives on the phone: the Chrome keeps its own.
struct Fitting: Codable, Equatable {
    enum Pick: Codable, Equatable { case bare, wears(model: String, tint: String) }
    /// Nothing for a slot: the Chrome's own.
    var picks: [Accessory.Slot: Pick] = [:]
    /// The game's own equipment, with whatever it wears.
    var gear: Gear?
    /// Building a Chrome from a blank one: whose colours, and whose background. Nothing: raw graphite, in the dark.
    var body: Int?, scene: Int?

    var untouched: Bool { self == Fitting() }

    /// The blank Chrome, in the colours chosen.
    func base(_ bodies: [Int: Look]) -> Look {
        var look = body.flatMap { bodies[$0] } ?? .graphite
        // Each accessory keeps its own colour, even over the body of a single-colour Chrome.
        (look.pieces, look.mono) = ([], nil)
        look.backdrop = scene.flatMap { bodies[$0]?.backdrop }
        return look
    }

    /// Without what the player no longer holds.
    func only(_ owned: Set<String>, _ found: Set<Gear>) -> Fitting {
        var left = self
        left.gear = gear.flatMap { found.contains($0) ? $0 : nil }
        left.picks = picks.filter { _, pick in
            if case let .wears(model, tint) = pick { owned.contains(Look.Piece.key(model, tint)) } else { true }
        }
        return left
    }

    /// The colour of the hair under a hat, when the Chrome has none of its own.
    private static let hair = "#dfe8ea"

    static func own(_ slot: Accessory.Slot, of look: Look?) -> Look.Piece? {
        look?.pieces.first { Accessory.named($0.model)?.slot == slot }
    }

    /// What is worn in a slot now: tried on, or its own.
    func worn(_ slot: Accessory.Slot, on look: Look?) -> (model: String, tint: String)? {
        switch picks[slot] {
        case .bare: nil
        case let .wears(model, tint): (model, tint)
        case nil: Self.own(slot, of: look).map { ($0.model, $0.tint) }
        }
    }

    func dress(_ look: Look?) -> Look? {
        guard !picks.isEmpty else { return look }
        var dressed = look ?? .graphite
        let hair = dressed.pieces.first { $0.model.hasPrefix("under-") }?.tint ?? Self.hair
        for (slot, pick) in picks {
            dressed.pieces.removeAll { piece in
                Accessory.named(piece.model).map { $0.slot == slot } ?? (slot == .head)
            }
            guard case let .wears(model, tint) = pick else { continue }
            dressed.pieces.append(.init(model: model, tint: tint, mono: dressed.mono))
            if let under = Accessory.named(model)?.under { dressed.pieces.append(.init(model: under, tint: hair, mono: dressed.mono)) }
        }
        // Always in the same order: the same look is not put on twice.
        dressed.pieces.sort { $0.model < $1.model }
        return dressed
    }
}

/// The fitting room, under the Chrome: the hats and hair, glasses and masks of the player's own Chromes, to try on
/// another of theirs or to build one from a blank.
struct FittingRoom: View {
    @ObservedObject var account: HubAccount
    @Binding var fitting: Fitting
    /// The Chrome's own look; nil for the graphite one.
    let own: Look?
    let ink: Color, ring: Color
    /// From a blank Chrome, rather than on one of theirs.
    let building: Bool
    /// The Chrome is to be seen from head to toe.
    let seeWhole: (Bool) -> Void
    let close: () -> Void

    enum Shelf: String, CaseIterable { case body = "Body", head = "Head", face = "Face", scene = "Scene", gear = "Gear", chrome = "Chrome" }
    @State private var chosen: Shelf?
    @State private var touched = 0
    /// Equipment still to find, just touched: the line says where to look.
    @State private var wished: Gear?

    private var shelf: Shelf { chosen ?? (building ? .body : .head) }
    private var shelves: [Shelf] {
        building ? [.body, .head, .face, .scene, .gear] : [.head, .face, .gear] + ((account.player?.chromes.count ?? 0) > 1 ? [.chrome] : [])
    }
    private var whole: Bool { [.body, .scene, .gear].contains(shelf) || (shelf == .chrome && fitting.gear != nil) }

    /// What the player's Chromes unlock, in the colours they have it.
    private var owned: [Accessory] {
        let mine = account.owned
        return Accessory.all.compactMap { one in
            let hues = one.colors.filter { mine.contains(Look.Piece.key(one.model, $0.tint)) }
            return hues.isEmpty ? nil : Accessory(model: one.model, slot: one.slot, under: one.under, colors: hues)
        }
    }

    private var slot: Accessory.Slot { shelf == .face ? .face : .head }

    var body: some View {
        VStack(alignment: .leading, spacing: 12) {
            HStack(spacing: 0) {
                // Smaller on a narrow phone, rather than cut.
                ViewThatFits(in: .horizontal) {
                    tabs(.subheadline, 11)
                    tabs(.subheadline, 7)
                    tabs(.footnote, 6)
                    tabs(.caption2, 4)
                }
                Spacer(minLength: 0)
                if !fitting.untouched {
                    round("arrow.uturn.backward", building ? "Start again" : "Back to what it wears") { fitting = Fitting(); touched += 1 }
                        .transition(.scale.combined(with: .opacity))
                }
                round(building ? "checkmark" : "xmark", building ? "Done" : "Close the fitting room", close)
            }
            if shelf == .chrome {
                line("Try it on another of yours.", nil)
                ChromeShelf(account: account, ink: ink, ring: ring, inset: 14, wearing: nil)
                    .padding(.horizontal, -14).frame(height: 68)
            } else if shelf == .body {
                line(from(fitting.body) ?? "Raw graphite", nil)
                colours(fitting.body, "Raw graphite", { fitting.body = $0 }) { Bust(look: $0 ?? .graphite) }
            } else if shelf == .scene {
                line(from(fitting.scene) ?? "In the dark", nil)
                colours(fitting.scene, "In the dark", { fitting.scene = $0 }) {
                    Scenery(backdrop: $0?.backdrop ?? []).clipShape(RoundedRectangle(cornerRadius: 11)).padding(6)
                }
            } else if shelf == .gear {
                line(wished?.clue ?? fitting.gear.map { "\($0.name), from the game" } ?? "What you find in the Hub comes here.", nil)
                garage
            } else {
                let worn = fitting.worn(slot, on: own)
                line(name(worn), worn)
                rail(worn)
            }
        }
        .padding(14)
        .floating(tint: nil, plain: ink.opacity(0.1), in: RoundedRectangle(cornerRadius: 28))
        .animation(.snappy(duration: 0.25), value: fitting)
        .animation(.snappy(duration: 0.25), value: wished)
        .sensoryFeedback(.selection, trigger: touched)
        .onChange(of: whole, initial: true) { _, now in seeWhole(now) }
        #if DEBUG
        // `-fit garage` opens on the equipment, `-fit bicycle` on it.
        .onAppear { if UserDefaults.standard.string(forKey: "fit") == "garage" { chosen = .gear } }
        .onChange(of: fitting.gear, initial: true) { _, now in if now != nil, ["gears", now?.rawValue].contains(UserDefaults.standard.string(forKey: "fit")) { chosen = .gear } }
        #endif
    }

    private func tabs(_ font: Font, _ side: CGFloat) -> some View {
        HStack(spacing: 2) {
            ForEach(shelves, id: \.self) { one in
                Button { chosen = one; wished = nil } label: {
                    Text(one.rawValue).font(font.monospaced().weight(shelf == one ? .bold : .regular)).lineLimit(1).fixedSize()
                        .foregroundStyle(ink.opacity(shelf == one ? 1 : 0.65))
                        .padding(.horizontal, side).frame(minHeight: 44)
                        .background { if shelf == one { Capsule().fill(ink.opacity(0.13)).frame(height: 34) } }
                        .contentShape(Rectangle())
                }
                .buttonStyle(.plain)
                .accessibilityAddTraits(shelf == one ? .isSelected : [])
            }
        }
    }

    private func from(_ id: Int?) -> String? { id.map { "From Chrome #\($0)" } }

    /// The colours of the player's own Chromes, after the blank.
    private func colours(_ now: Int?, _ blank: String, _ set: @escaping (Int?) -> Void, @ViewBuilder picture: @escaping (Look?) -> some View) -> some View {
        ScrollViewReader { rail in
            ScrollView(.horizontal) {
                LazyHStack(spacing: 8) {
                    tile(on: now == nil, says: blank) { choose(nil, now, set) } picture: { picture(nil) }.id(-1)
                    ForEach(account.player?.chromes ?? []) { held in
                        if let look = account.bodies[held.id] {
                            tile(on: now == held.id, says: from(held.id) ?? "") { choose(held.id, now, set) } picture: { picture(look) }.id(held.id)
                        }
                    }
                }
                .padding(.horizontal, 14)
            }
            .scrollIndicators(.hidden)
            .padding(.horizontal, -14)
            .frame(height: 68)
            .onAppear { rail.scrollTo(now ?? -1, anchor: .center) }
        }
        .id(shelf)
    }

    private func choose(_ id: Int?, _ now: Int?, _ set: (Int?) -> Void) {
        guard id != now else { return }
        set(id)
        touched += 1
    }

    /// The wings and the bicycle, once found.
    private var garage: some View {
        HStack(spacing: 8) {
            tile(on: fitting.gear == nil, says: "On foot") { lend(nil) } picture: {
                Image(systemName: "nosign").font(.title2).foregroundStyle(ink.opacity(0.6))
            }
            ForEach(Gear.allCases) { gear in
                if account.found.contains(gear) {
                    tile(on: fitting.gear == gear, says: gear.name) { lend(gear) } picture: {
                        if let picture = gear.picture { Image(uiImage: picture).resizable().scaledToFit().padding(5) }
                    }
                    .overlay(alignment: .topTrailing) {
                        if account.fresh.contains(gear.rawValue) {
                            Circle().fill(ring).frame(width: 9, height: 9).padding(7).accessibilityHidden(true)
                        }
                    }
                } else {
                    tile(on: false, says: gear.secret ? "Still to find" : "\(gear.name), still to find") { wish(gear) } picture: { missing(gear) }
                        .accessibilityHint(gear.clue)
                }
            }
            Spacer(minLength: 0)
        }
        .frame(height: 68)
    }

    /// The shape of it in the dark; a secret one shows nothing of itself.
    @ViewBuilder private func missing(_ gear: Gear) -> some View {
        if gear.secret {
            Text("?").font(.title2.monospaced().bold()).foregroundStyle(ink.opacity(0.6))
        } else if let picture = gear.picture {
            Image(uiImage: picture).renderingMode(.template).resizable().scaledToFit().padding(5).foregroundStyle(ink.opacity(0.3))
                .overlay { Image(systemName: "lock.fill").font(.footnote).foregroundStyle(ink.opacity(0.85)) }
        }
    }

    private func wish(_ gear: Gear) {
        wished = gear
        touched += 1
    }

    private func lend(_ gear: Gear?) {
        wished = nil
        guard fitting.gear != gear else { return }
        fitting.gear = gear
        touched += 1
    }

    private func round(_ symbol: String, _ says: String, _ act: @escaping () -> Void) -> some View {
        Button(action: act) {
            Image(systemName: symbol).font(.subheadline.bold()).foregroundStyle(ink)
                .frame(width: 34, height: 34).background(ink.opacity(0.13), in: Circle())
                .frame(width: 44, height: 44).contentShape(Rectangle())
        }
        .buttonStyle(.plain)
        .accessibilityLabel(says)
        .accessibilityRemoveTraits(.isSelected)
    }

    private func name(_ worn: (model: String, tint: String)?) -> String {
        guard let worn else { return slot == .head ? "Nothing on its head" : "Nothing on its face" }
        let hues = Accessory.named(worn.model)?.colors ?? []
        // Without its colours, the plainest of its names.
        if own?.mono != nil { return hues.map(\.name).min { $0.count < $1.count } ?? "" }
        return (hues.first { $0.tint == worn.tint } ?? hues.first)?.name ?? ""
    }

    /// What is worn, and the colours it comes in. A single-colour Chrome keeps everything in its own hue.
    private func line(_ says: String, _ worn: (model: String, tint: String)?) -> some View {
        HStack(spacing: 0) {
            Text(says).font(.footnote).foregroundStyle(ink.opacity(0.8)).lineLimit(1).minimumScaleFactor(0.75)
                .contentTransition(.opacity)
            Spacer(minLength: 8)
            if worn != nil, own?.mono != nil {
                Text("In its own colour").font(.footnote).foregroundStyle(ink.opacity(0.6))
            } else if let worn, let hues = owned.first(where: { $0.model == worn.model })?.colors, hues.count > 1 {
                ForEach(hues, id: \.tint) { hue in
                    let on = hue.tint == worn.tint
                    Button { wear(.wears(model: worn.model, tint: hue.tint)) } label: {
                        Circle().fill(Color(uiColor: Tone(hex: hue.tint).color)).frame(width: 18, height: 18)
                            .overlay(Circle().strokeBorder(ink.opacity(0.35), lineWidth: 1))
                            .padding(3.5)
                            .overlay { if on { Circle().strokeBorder(ring, lineWidth: 2) } }
                            .frame(width: 28, height: 36).contentShape(Rectangle())
                    }
                    .buttonStyle(.plain)
                    .accessibilityLabel(hue.name)
                    .accessibilityAddTraits(on ? .isSelected : [])
                }
            }
        }
        .frame(height: 36)
    }

    private func rail(_ worn: (model: String, tint: String)?) -> some View {
        let mine = owned.filter { $0.slot == slot }
        return ScrollViewReader { rail in
            ScrollView(.horizontal) {
                LazyHStack(spacing: 8) {
                    tile(on: worn == nil, says: "Nothing") { wear(.bare) } picture: {
                        Image(systemName: "nosign").font(.title2).foregroundStyle(ink.opacity(0.6))
                    }
                    .id("")
                    ForEach(mine) { one in
                        tile(on: worn?.model == one.model, says: one.colors.first { $0.tint == worn?.tint && one.model == worn?.model }?.name ?? one.colors.first?.name ?? one.model) {
                            // Its own comes back in its own colour.
                            let mine = Fitting.own(slot, of: own)
                            guard worn?.model != one.model else { return }
                            if mine?.model == one.model { fitting.picks[slot] = nil; touched += 1 } else if let hue = one.colors.first {
                                wear(.wears(model: one.model, tint: hue.tint))
                            }
                        } picture: {
                            // In the colour worn, or the first of theirs.
                            if let picture = one.picture(worn?.model == one.model ? worn?.tint : nil) { Image(uiImage: picture).resizable().scaledToFit().padding(5) }
                        }
                        .overlay(alignment: .topTrailing) {
                            // Just unlocked.
                            if one.colors.contains(where: { account.fresh.contains(Look.Piece.key(one.model, $0.tint)) }) {
                                Circle().fill(ring).frame(width: 9, height: 9).padding(7).accessibilityHidden(true)
                            }
                        }
                        .id(one.model)
                    }
                    if mine.isEmpty {
                        Text("Each Chrome you hold\nunlocks what it wears.").font(.footnote).foregroundStyle(ink.opacity(0.7)).padding(.leading, 6)
                    }
                }
                .padding(.horizontal, 14)
            }
            .scrollIndicators(.hidden)
            .padding(.horizontal, -14)
            .frame(height: 68)
            .onAppear { rail.scrollTo(worn?.model ?? "", anchor: .center) }
            .onChange(of: shelf) { rail.scrollTo(worn?.model ?? "", anchor: .center) }
        }
        .id(slot)
    }

    private func tile(on: Bool, says: String, _ act: @escaping () -> Void, @ViewBuilder picture: () -> some View) -> some View {
        Button(action: act) {
            picture()
                .frame(width: 68, height: 68)
                .background(ink.opacity(on ? 0.16 : 0.07), in: RoundedRectangle(cornerRadius: 16))
                .overlay { if on { RoundedRectangle(cornerRadius: 16).strokeBorder(ring, lineWidth: 2.5) } }
                .contentShape(Rectangle())
        }
        .buttonStyle(.plain)
        .accessibilityLabel(says)
        .accessibilityAddTraits(on ? .isSelected : [])
    }

    private func wear(_ pick: Fitting.Pick) {
        guard fitting.picks[slot] != pick else { return }
        fitting.picks[slot] = pick
        touched += 1
    }
}
