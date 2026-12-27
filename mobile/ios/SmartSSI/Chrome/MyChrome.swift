import RealityKit
import SwiftUI
import simd

private let green = Color(red: 0, green: 1, blue: 0.255)

/// The Chrome, alive and full screen: drag to turn it, pinch to come closer, touch it to get a reaction.
struct MyChromeTab: View {
    @Binding var bright: Bool
    let front: Bool
    /// The card on the Me tab shows the same one.
    @ObservedObject var stage: ChromeStage
    @ObservedObject var account: HubAccount
    @Environment(\.scenePhase) private var scene
    @Environment(\.accessibilityReduceMotion) private var reduceMotion
    /// Trying accessories on, over what the Chrome wears.
    @State private var fitting = Fitting()
    @State private var trying = false

    /// The creation on stage, in place of a Chrome held.
    @State private var making: UUID?
    @State private var removing = false
    @ObservedObject private var workshop = Workshop.shared

    /// The Chrome as it is, everywhere; or the blank one the player builds on.
    private var own: Look? { making != nil ? fitting.base(account.bodies) : stage.staged ?? account.player?.chrome?.look }

    private func room(_ open: Bool) {
        if open {
            Task { await Wardrobe.open(); await Garage.open() }
        } else {
            account.seen()
            if let making {
                if fitting.untouched { workshop.remove(making); self.making = nil } else {
                    if front { stage.portrait { face in if self.making == making { workshop.keep(making, face: face) } } }
                }
            } else { fitting = Fitting() }
        }
        trying = open
        stage.fitting = open
    }

    /// One of the player's creations on stage, or their Chrome again.
    private func show(_ creation: Creation?) {
        fitting = creation?.fitting.only(account.owned, account.found) ?? Fitting()
        making = creation?.id
    }

    var body: some View {
        let backdrop = Backdrop(own)
        ZStack(alignment: .topLeading) {
            backdrop.view
            GeometryReader { box in
                StageView(stage: stage, front: front)
                .opacity(stage.ready ? 1 : 0)
                .animation(.easeOut(duration: 0.5), value: stage.ready)
                .gesture(stage.drag(in: box.size))
                .simultaneousGesture(stage.pinch)
                .onChange(of: box.size, initial: true) { _, size in
                    stage.aspect = Float(size.width / max(1, size.height))
                    stage.points = Float(max(1, size.height))
                }
            }
            .ignoresSafeArea()
            .accessibilityElement()
            .accessibilityLabel("My Chrome, a living 3D character")
            .accessibilityAction(named: "Say hello") { stage.poke() }
            .accessibilityAction(named: "Tickle") { stage.tickle() }
            VStack(alignment: .leading, spacing: 4) {
                HStack(alignment: .top) {
                    VStack(alignment: .leading, spacing: 4) {
                        // Hold the line for a second to see how fast the phone draws (for testers).
                        Text(making != nil ? "MADE BY YOU" : account.player?.chrome.map { "CHROME #\($0.id)" } ?? "CHROMES COMPANION")
                            .font(.caption.monospaced()).foregroundStyle(backdrop.accent)
                            .contentTransition(.numericText())
                            .contentShape(Rectangle().inset(by: -14))
                            .onLongPressGesture(minimumDuration: 1) { stage.measuring.toggle() }
                        Text(account.player?.name ?? "My Chrome")
                            .font(.largeTitle.monospaced().bold()).lineLimit(1).minimumScaleFactor(0.6)
                            .foregroundStyle(backdrop.ink)
                            .allowsHitTesting(false)
                        // Until the player has found out.
                        if stage.ready, !stage.played, !reduceMotion {
                            Text("Tilt the phone. Tickle me.").font(.footnote.monospaced()).foregroundStyle(backdrop.ink.opacity(0.75))
                                .allowsHitTesting(false).transition(.opacity)
                        }
                    }
                    // Face to face, the hair takes that place.
                    .opacity(stage.close || trying ? 0 : 1)
                    .animation(.easeOut(duration: 0.25), value: stage.close || trying)
                    Spacer(minLength: 12)
                    VStack(alignment: .trailing, spacing: 12) {
                        // What there is to try on is the player's own.
                        if stage.ready, !trying, account.signedIn {
                            Button { room(true) } label: {
                                Label(making != nil ? "EDIT" : "TRY ON", systemImage: making != nil ? "slider.horizontal.3" : "hanger").font(.footnote.monospaced().bold()).foregroundStyle(backdrop.ink)
                                    .padding(.horizontal, 14).frame(minHeight: 44).contentShape(Capsule())
                                    .floating(tint: nil, plain: backdrop.ink.opacity(0.1), in: Capsule())
                            }
                            .buttonStyle(.plain)
                            .accessibilityLabel(making != nil ? "Edit your creation" : "Try accessories on")
                            .transition(.opacity)
                        }
                        if !trying, let making {
                            Button { removing = true } label: {
                                Image(systemName: "trash").font(.subheadline.bold()).foregroundStyle(backdrop.ink)
                                    .frame(width: 44, height: 44).contentShape(Circle())
                                    .floating(tint: nil, plain: backdrop.ink.opacity(0.1), in: Circle())
                            }
                            .buttonStyle(.plain)
                            .accessibilityLabel("Delete your creation")
                            .transition(.opacity)
                            .confirmationDialog("Delete this creation?", isPresented: $removing, titleVisibility: .visible) {
                                Button("Delete", role: .destructive) { workshop.remove(making); show(nil) }
                            } message: { Text("Your Chromes and their accessories stay yours.") }
                        }
                    }
                }
                if stage.failed {
                    Text("Your Chrome could not be loaded. Close the app and open it again.")
                        .font(.callout.monospaced()).foregroundStyle(backdrop.ink.opacity(0.75)).padding(.top, 8)
                        .allowsHitTesting(false)
                }
                if stage.measuring {
                    Text("\(stage.fps) fps, lowest \(stage.lowest)")
                        .font(.caption.monospacedDigit()).foregroundStyle(backdrop.ink.opacity(0.75)).allowsHitTesting(false)
                }
                Spacer()
                if trying {
                    FittingRoom(account: account, fitting: $fitting, own: own, ink: backdrop.ink, ring: backdrop.ring, building: making != nil, seeWhole: { stage.whole = $0 }) { room(false) }
                        .transition(.move(edge: .bottom).combined(with: .opacity))
                } else {
                    Foot(account: account, backdrop: backdrop, making: making, show: show) {
                        show(workshop.add())
                        room(true)
                    }
                        .transition(.opacity)
                }
            }
            .padding(20)
            .animation(.snappy(duration: 0.35), value: account.player)
            .animation(.snappy(duration: 0.25), value: account.notice)
            .animation(.snappy(duration: 0.35), value: trying)
            .animation(.easeOut(duration: 0.5), value: stage.played)
            .animation(.easeOut(duration: 0.5), value: stage.ready)
        }
        .onChange(of: backdrop.bright, initial: true) { _, now in bright = now }
        .task { await account.refresh(); await News.shared.renew(for: account) }
        .onChange(of: scene) { _, now in if now == .active { Task { await account.refresh(); await News.shared.renew(for: account) } } }
        .onChange(of: fitting.dress(own), initial: true) { _, look in if front { stage.wear(look) } }
        .onChange(of: fitting.gear) { _, gear in if front { stage.take(gear) } }
        // Back from the card, which wears the Chrome held.
        .onChange(of: front) { _, now in if now { stage.leaveCard(); stage.wear(fitting.dress(own), swiftly: true); stage.take(fitting.gear) } }
        .onChange(of: fitting) { _, now in if let making, trying { workshop.keep(making, now) } }
        .onChange(of: account.signedIn) { _, signed in
            guard !signed else { return }
            if trying { room(false) }
            show(nil)
        }
        #if DEBUG
        .onChange(of: stage.ready) { if let name = UserDefaults.standard.string(forKey: "act") { Task { try? await Task.sleep(for: .seconds(1.5)); await stage.act(name) } } }
        // Development: `-fit cap` at launch opens the fitting room with something on.
        .onChange(of: stage.ready) {
            guard let model = UserDefaults.standard.string(forKey: "fit") else { return }
            room(true)
            if let gear = Gear(rawValue: model) { fitting.gear = gear }
            if let turn = UserDefaults.standard.string(forKey: "turn").flatMap(Float.init) { Task { try? await Task.sleep(for: .seconds(2.5)); stage.figure?.spin = turn } }
            // `-fit gears`: on foot, wings, wheels, wings, on foot, with a hat half-way.
            if model == "gears" {
                Task {
                    for gear in [Gear.wingsuit, .bicycle, .wingsuit, nil] {
                        try? await Task.sleep(for: .seconds(3))
                        fitting.gear = gear
                        if gear == .bicycle { fitting.picks[.head] = .wears(model: "cap", tint: "#ffffff") }
                    }
                }
            }
            // `-fit all`: one after the other.
            if model == "all" {
                Task {
                    for one in Accessory.all {
                        fitting.picks = [one.slot: .wears(model: one.model, tint: one.colors.last?.tint ?? "#ffffff")]
                        try? await Task.sleep(for: .seconds(1.3))
                    }
                }
            }
            if let one = Accessory.named(model), let hue = one.colors.last { fitting.picks[one.slot] = .wears(model: model, tint: hue.tint) }
        }
        #endif
        .onChange(of: stage.dressed) { stage.figure?.calmBody = reduceMotion }
        .sensoryFeedback(.impact(flexibility: .soft), trigger: stage.pokes)
        .onAppear { stage.figure?.calmBody = reduceMotion }
        .onChange(of: front && scene == .active && !reduceMotion, initial: true) { _, on in stage.hold(on) }
        .onChange(of: reduceMotion) { _, calm in stage.figure?.calmBody = calm }
        .onChange(of: stage.ready) { stage.figure?.calmBody = reduceMotion }
    }
}

extension View {
    /// Liquid Glass for what floats over the Chrome; a flat colour before iOS 26.
    @ViewBuilder func floating(tint: Color?, plain: Color, in shape: some Shape) -> some View {
        if #available(iOS 26, *) {
            glassEffect(.regular.tint(tint).interactive(), in: shape)
        } else {
            background(plain, in: shape)
        }
    }
}

private let glassy = if #available(iOS 26, *) { true } else { false }

/// Under the Chrome: signing in, or the Chromes the player can show.
private struct Foot: View {
    @ObservedObject var account: HubAccount
    let backdrop: Backdrop
    let making: UUID?
    let show: (Creation?) -> Void
    let add: () -> Void

    var body: some View {
        VStack(spacing: 12) {
            if let notice = account.notice {
                Text(notice).font(.footnote).foregroundStyle(.white).multilineTextAlignment(.center)
                    .padding(.horizontal, 14).padding(.vertical, 9)
                    .background(.black.opacity(0.55), in: RoundedRectangle(cornerRadius: 12))
                    .transition(.opacity)
            }
            if !account.signedIn {
                Button { account.signIn() } label: {
                    ZStack {
                        Text("SIGN IN TO MEET YOURS").opacity(account.signingIn ? 0 : 1)
                        if account.signingIn { ProgressView().tint(glassy ? backdrop.ink : .black) }
                    }
                    .font(.headline.monospaced()).foregroundStyle(glassy ? backdrop.ink : .black)
                    .frame(maxWidth: .infinity, minHeight: 56)
                    .contentShape(Capsule())
                    .floating(tint: green.opacity(0.4), plain: green, in: Capsule())
                }
                .buttonStyle(.plain)
                .disabled(account.signingIn)
            } else if account.player != nil {
                ChromeShelf(account: account, ink: backdrop.ink, ring: backdrop.ring, inset: 20, wearing: making, show: show, add: add).padding(.horizontal, -20)
            }
        }
        .frame(maxWidth: .infinity)
    }
}

/// The Chromes the player holds: touching one shows it, here and in the game. After them, those they built, and a blank one.
struct ChromeShelf: View {
    @ObservedObject var account: HubAccount
    let ink: Color, ring: Color
    /// The empty space at both ends.
    let inset: CGFloat
    /// The creation on stage.
    let wearing: UUID?
    var show: (Creation?) -> Void = { _ in }
    /// Starts from a blank Chrome; without it, only the Chromes held are here.
    var add: (() -> Void)?
    @ObservedObject private var workshop = Workshop.shared

    private func framed(_ on: Bool, _ picture: some View) -> some View {
        picture.frame(width: 60, height: 60)
            .clipShape(RoundedRectangle(cornerRadius: 12))
            .overlay(RoundedRectangle(cornerRadius: 12).strokeBorder(on ? ring : ink.opacity(0.2), lineWidth: on ? 2.5 : 1))
    }

    var body: some View {
        let worn = wearing == nil ? account.choosing ?? account.player?.chrome?.id : nil
        ScrollViewReader { shelf in
            ScrollView(.horizontal) {
                HStack(spacing: 10) {
                    ForEach(account.player?.chromes ?? []) { held in
                        Button { if wearing != nil { show(nil) }; account.choose(held.id) } label: {
                            framed(held.id == worn, AsyncImage(url: held.art) { $0.resizable().scaledToFill() } placeholder: { ink.opacity(0.08) })
                                .overlay { if account.choosing == held.id { ProgressView().tint(.white) } }
                        }
                        .buttonStyle(.plain)
                        .id(held.id)
                        .accessibilityLabel(held.name)
                        .accessibilityAddTraits(held.id == worn ? .isSelected : [])
                    }
                    if let add {
                        ForEach(workshop.made.filter { !$0.fitting.untouched }) { one in
                            Button { if wearing != one.id { show(one) } } label: {
                                framed(one.id == wearing, ZStack {
                                    Scenery(backdrop: one.fitting.scene.flatMap { account.bodies[$0]?.backdrop } ?? [])
                                    if let face = workshop.face(one.id) { Image(uiImage: face).resizable().scaledToFill() }
                                })
                            }
                            .buttonStyle(.plain)
                            .id(one.id)
                            .accessibilityLabel("Your creation \((workshop.made.firstIndex(of: one) ?? 0) + 1)")
                            .accessibilityAddTraits(one.id == wearing ? .isSelected : [])
                        }
                        Button(action: add) {
                            Image(systemName: "plus").font(.title2.weight(.semibold)).foregroundStyle(ink)
                                .frame(width: 60, height: 60)
                                .background(ink.opacity(0.08), in: RoundedRectangle(cornerRadius: 12))
                                .overlay(RoundedRectangle(cornerRadius: 12).strokeBorder(ink.opacity(0.45), style: StrokeStyle(lineWidth: 1.5, dash: [5, 4])))
                                .contentShape(Rectangle())
                        }
                        .buttonStyle(.plain)
                        .accessibilityLabel("Build a Chrome")
                    }
                }
                .frame(minWidth: 0)
                .padding(.horizontal, inset)
            }
            .scrollIndicators(.hidden)
            .disabled(account.choosing != nil)
            .sensoryFeedback(.selection, trigger: account.choosing) { _, now in now != nil }
            .onAppear {
                if let wearing { shelf.scrollTo(wearing, anchor: .center) } else if let worn { shelf.scrollTo(worn, anchor: .center) }
            }
            .onChange(of: wearing) { _, now in if let now { withAnimation(.snappy) { shelf.scrollTo(now, anchor: .center) } } }
        }
    }
}

/// What is behind the Chrome: its picture's own background, or plain black for the graphite one.
private struct Backdrop: Equatable {
    let corners: [Tone]

    init(_ look: Look?) {
        let read = look?.backdrop ?? []
        corners = read.count == 4 ? read.map(Tone.init(hex:)) : []
    }

    /// Light enough for dark words.
    var bright: Bool {
        guard !corners.isEmpty else { return false }
        let light = corners.map { simd_dot($0.rgb, [0.2126, 0.7152, 0.0722]) }.reduce(0, +) / Float(corners.count)
        return light > 0.2
    }

    var ink: Color { bright ? Color(red: 0.05, green: 0.06, blue: 0.09) : .white }
    /// Round what is chosen.
    var ring: Color { bright ? ink : green }
    var accent: Color { corners.isEmpty ? green : ink.opacity(0.7) }

    @ViewBuilder var view: some View {
        ZStack {
            Color.black
            if !corners.isEmpty {
                MeshGradient(width: 2, height: 2, points: [[0, 0], [1, 0], [0, 1], [1, 1]], colors: corners.map { Color(uiColor: $0.color) })
                    .transition(.opacity)
            }
        }
        // Changes with the Chrome, while its back is turned.
        .animation(.easeInOut(duration: 0.55).delay(0.2), value: self)
        .ignoresSafeArea()
    }
}

@MainActor
final class ChromeStage: ObservableObject, StageSet {
    let set = Entity()
    var loading: Task<Void, Never>?
    @Published private(set) var ready = false
    @Published private(set) var failed = false
    @Published private(set) var pokes = 0
    /// The player found out that it feels the phone.
    @Published private(set) var played = UserDefaults.standard.bool(forKey: "played")
    private let grip = Grip(), touch = Touch()
    private var rub = Rub(), rubbing = false
    /// How much it was turned lately, radians, and how much wider the camera looks when it goes to the side.
    private var turned: Float = 0, wide: Float = 0

    /// Whether the phone's movements reach it.
    func hold(_ on: Bool) {
        grip.run(on)
        if !on { figure?.compose() }
    }

    private func know() {
        guard !played else { return }
        played = true
        UserDefaults.standard.set(true, forKey: "played")
    }

    /// Fingers on the glass, in metres on the stage.
    private func spot(_ point: CGPoint, in size: CGSize) -> SIMD2<Float> {
        let metre = seen.tall / Float(max(1, size.height))
        return [Float(point.x - size.width / 2) * metre, seen.middle - Float(point.y - size.height / 2) * metre]
    }
    @Published private(set) var fps = 0
    @Published private(set) var lowest = 0
    @Published var measuring = UserDefaults.standard.bool(forKey: "fps") {
        didSet { (fps, lowest, frames, counted) = (0, 0, 0, 0) }
    }
    private(set) var figure: ChromeFigure?
    @Published private(set) var dressed = 0
    var asleep = false
    /// The look put on by hand in development, for its backdrop.
    @Published private(set) var staged: Look?
    /// What to wear once on stage.
    private var wanted: Look?

    /// `swiftly`: under the eyes of nobody, without a turn.
    func wear(_ look: Look?, swiftly: Bool = false) {
        // The background is not on the Chrome.
        var look = look
        look?.backdrop = nil
        // Coming back to the tab asks again for what is already on.
        guard look != wanted else { return }
        // The same Chrome with something else on needs no turn: the player is looking at its head.
        func body(_ look: Look?) -> [String] { look.map { $0.bare == true ? [] : [$0.skin, $0.outfit, $0.accent] } ?? [] }
        let turn = !swiftly && body(look) != body(wanted)
        wanted = look
        guard let figure, ready else { return }
        Task {
            await figure.wear(look, turn: turn, pop: !swiftly)
            dressed += 1
        }
    }
    /// Face to face, higher up: the fitting room is under the Chrome.
    var fitting = false {
        didSet {
            guard fitting != oldValue else { return }
            whole = false
            if fitting { (nearBefore, nearGoal) = (nearGoal, 0.55) } else { nearGoal = nearBefore }
        }
    }
    /// In the fitting room, from head to toe: what it wears there is bigger than a hat.
    var whole = false {
        didSet { if fitting, whole != oldValue { nearGoal = whole ? 0 : 0.55 } }
    }
    /// How far the camera has made room above the shelves, and for what: how tall, how wide, its middle (metres).
    private var room: Float = 0, shot = ChromeStage.standing
    private static let standing = SIMD3<Float>(1.94, 1.08, 0.95)
    /// On the player's card, and not on the Chromes tab.
    var card = false
    /// How the phone leans, which moves the eye round the Chrome on its card.
    var lean: SIMD2<Float> = .zero
    /// On the card a metre is always as long: a taller card shows more of the body.
    private static let metre: Float = 396

    /// From the finger, on the card.
    func turn(_ points: Float, letGo speed: Float? = nil) {
        spinGoal = nil
        dragging = speed == nil
        if let speed { spinSpeed = min(9, max(-9, speed * 0.011)) } else { spinSpeed = 0; figure?.spin += points * 0.011 }
    }

    /// Facing whoever looks at the card, with a smile.
    func face(quietly: Bool = false) {
        spinSpeed = 0
        if let figure { spinGoal = (figure.spin / (2 * .pi)).rounded() * 2 * .pi }
        if !quietly { figure?.greet() }
    }

    func leaveCard() { (card, lean, dragging) = (false, .zero, false) }

    /// Where the turntable goes by itself.
    private var spinGoal: Float?

    func take(_ gear: Gear?) {
        spinSpeed = 0
        // The short way round.
        if let figure {
            let want = gear?.spin ?? 0
            spinGoal = want + ((figure.spin - want) / (2 * .pi)).rounded() * 2 * .pi
        }
        Task { await figure?.take(gear) }
    }
    private var feet: Entity?, wheels: Entity?
    private var nearBefore: Float = 0, raised: Float = 0
    var aspect: Float = 0.46
    /// The height of the screen, in points.
    var points: Float = 874
    /// What the clock and the name, the shelves and the bar cover of it: at rest, then trying things on.
    private static let above = SIMD2<Float>(140, 68), below = SIMD2<Float>(196, 312)

    let camera = PerspectiveCamera()
    private static let fov: Float = 24

    private var spinSpeed: Float = 0
    private var dragging = false
    private var dragged: CGSize = .zero
    /// 0: from head to toe. 1: face to face.
    private var near: Float = 0, pinchStart: Float?
    private var nearGoal: Float = 0 {
        didSet { if close != (nearGoal > 0.45) { close = nearGoal > 0.45 } }
    }
    @Published private(set) var close = false
    private var tilt: Float = 0, tiltGoal: Float = 0
    private var frames = 0, counted: Float = 0

    func build() async {
        let started = Date()
        do {
            async let warm: Void = Wardrobe.warm()
            let chrome = try await ChromeFigure()
            await warm
            set.addChild(chrome.root)
            chrome.onFeel = { [weak self] feel in
                self?.touch.play(feel)
                self?.know()
            }
            touch.warm()
            chrome.onSay = { [weak self] line, take in self?.touch.say(line, take) }
            chrome.heard = { [weak self] in self?.touch.heard }
            try await light(chrome)
            camera.camera.fieldOfViewInDegrees = Self.fov
            camera.camera.fieldOfViewOrientation = .vertical
            camera.camera.near = 0.05
            figure = chrome
            #if DEBUG
            // Development: `-near 1 -spin 0.6` at launch frames a shot.
            near = UserDefaults.standard.float(forKey: "near")
            nearGoal = near
            chrome.spin = UserDefaults.standard.float(forKey: "spin")
            #endif
            #if DEBUG
            // LOOK='{"skin":"#3a2fc4",…}' in the environment dresses it without signing in.
            if let text = ProcessInfo.processInfo.environment["LOOK"] { 
                wanted = try JSONDecoder().decode(Look.self, from: Data(text.utf8))
                staged = wanted
            }
            #endif
            #if DEBUG
            print("[chrome] body after", Date().timeIntervalSince(started), "s")
            #endif
            await chrome.wear(wanted, turn: false)
            step(0.016)
            chrome.greet()
            #if DEBUG
            // `-wear wink` holds an expression.
            if let look = UserDefaults.standard.string(forKey: "wear").flatMap(Expression.init) { chrome.wear(look) }
            #endif
            ready = true
            // Signed in or out while it was loading.
            if wanted != chrome.look3D {
                await chrome.wear(wanted, turn: true)
                dressed += 1
            }
            #if DEBUG
            print("[chrome] on stage after", Date().timeIntervalSince(started), "s")
            #endif
        } catch {
            failed = true
            NSLog("[chrome] could not load: %@", String(describing: error))
        }
    }

    /// The Hub's portrait studio (lib/world/portrait.ts): a key from the front left, and the brand's green and a
    /// cool blue from behind.
    private func light(_ chrome: ChromeFigure) async throws {
        func lamp(_ color: UIColor, _ lux: Float, _ from: SIMD3<Float>) {
            let lamp = DirectionalLight()
            lamp.light.color = color
            lamp.light.intensity = lux
            lamp.look(at: [0, 0.9, 0], from: from + [0, 0.9, 0], relativeTo: nil)
            set.addChild(lamp)
        }
        lamp(.white, 2600, [2.2, 2.4, 3])
        lamp(UIColor(red: 0.30, green: 1, blue: 0.49, alpha: 1), 4200, [-3, 1.2, -2.2])
        lamp(UIColor(red: 0.62, green: 0.85, blue: 1, alpha: 1), 2600, [3, 1.6, -2.4])

        let sky = Entity()
        let map = try await EnvironmentResource(equirectangular: Studio.sky(), withName: "studio")
        sky.components.set(ImageBasedLightComponent(source: .single(map), intensityExponent: 0.4))
        set.addChild(sky)
        receive(chrome.root, sky)
        chrome.onNewPart = { [weak self] part in self?.receive(part, sky) }
        // Polished metal is what it reflects: the gear has a brighter room round it.
        let hall = Entity()
        let walls = try await EnvironmentResource(equirectangular: Studio.hall(), withName: "hall")
        hall.components.set(ImageBasedLightComponent(source: .single(walls), intensityExponent: 0.7))
        set.addChild(hall)
        chrome.onNewGear = { [weak self] gear in self?.receive(gear, hall) }

        // The floor is only its shadow: the Chrome stands in the backdrop.
        var pool = UnlitMaterial()
        pool.color = .init(tint: .white, texture: .init(try await TextureResource(image: Studio.contact(), options: .init(semantic: .color))))
        pool.blending = .transparent(opacity: 1.0)
        let floor = ModelEntity(mesh: .generatePlane(width: 1.5, depth: 1.1), materials: [pool])
        floor.position = [0, 0.001, 0.02]
        set.addChild(floor)
        feet = floor
        // The bicycle's own, which turns with it.
        pool.color = .init(tint: .white, texture: .init(try await TextureResource(image: Studio.tracks(), options: .init(semantic: .color))))
        let tracks = ModelEntity(mesh: .generatePlane(width: 0.9, depth: 2.2), materials: [pool])
        tracks.position = [0, 0.001, 0]
        tracks.isEnabled = false
        chrome.root.addChild(tracks)
        wheels = tracks
    }

    private func receive(_ entity: Entity, _ sky: Entity) {
        entity.components.set(ImageBasedLightReceiverComponent(imageBasedLight: sky))
        for child in entity.children { receive(child, sky) }
    }

    // MARK: Filming

    /// While it films, time goes one frame of the film at a time, however long each takes to draw.
    @Published private(set) var filming = false
    private var tick: (dt: Float, done: CheckedContinuation<Void, Never>)?

    /// One turn of the Chrome on its card, picture by picture, on a clear background.
    func film(_ frames: Int, rate: Int32, sharpness: CGFloat, each: (Int, UIImage) async throws -> Void) async throws {
        // Asked for while the Chrome was still coming, or still dressing.
        for _ in 0..<200 where !(ready && figure?.look3D == wanted) { try await Task.sleep(for: .milliseconds(100)) }
        guard ready, let figure, card, !filming else { throw failed ? Reel.Trouble.picture : CancellationError() }
        filming = true
        StageView.sharpness(sharpness)
        let home = (figure.spin / (2 * .pi)).rounded() * 2 * .pi
        (spinGoal, spinSpeed, dragging) = (nil, 0, true)
        defer {
            figure.spin = home
            StageView.sharpness(nil)
            (filming, dragging, lean) = (false, false, .zero)
        }
        figure.greet()
        // It smiles before the first picture, which is the one people see in a feed.
        for frame in -24..<frames {
            let at = Double(max(0, frame)) / Double(frames), eye = Reel.lean(at)
            figure.spin = home + Float(Reel.spin(at))
            lean = SIMD2(Float(eye.width), Float(eye.height))
            if frame == frames * 7 / 10 { figure.greet() }
            await advance(1 / Float(rate))
            try Task.checkCancellation()
            guard frame >= 0 else { continue }
            guard let photo = await StageView.photo() else { throw Reel.Trouble.picture }
            try Task.checkCancellation()
            try await each(frame, photo)
        }
    }

    private func advance(_ dt: Float) async {
        await withCheckedContinuation { tick = (dt, $0) }
    }

    func step(_ dt: Float) {
        guard filming else { return live(dt) }
        guard let now = tick else { return }
        tick = nil
        live(now.dt)
        now.done.resume()
    }

    private func live(_ dt: Float) {
        guard let figure, !asleep else { return }
        if posing > 0 { posing -= dt; return }
        if !dragging {
            figure.spin += spinSpeed * dt
            spinSpeed *= exp(-3.2 * dt)
            // On the card it comes back to face whoever looks.
            if card, spinGoal == nil, abs(spinSpeed) < 0.5 {
                let home = (figure.spin / (2 * .pi)).rounded() * 2 * .pi
                if abs(home - figure.spin) > 0.01 { (spinGoal, spinSpeed) = (home, 0) }
            }
            if let goal = spinGoal {
                figure.spin += (goal - figure.spin) * (1 - exp(-4 * dt))
                if abs(goal - figure.spin) < 0.002 { spinGoal = nil }
            }
        }
        // The gear on its way out still needs its room.
        let gear = figure.wantedGear ?? figure.kit?.gear
        func box(_ gear: Gear?) -> SIMD3<Float> { gear.map { [$0.tall, $0.width, $0.middle] } ?? Self.standing }
        var wants = box(gear)
        if let old = figure.kit?.gear, old != gear { wants = simd_max(wants, box(old)) }
        room += ((gear != nil || (fitting && whole) ? 1 : 0) - room) * (1 - exp(-4.5 * dt))
        shot = room < 0.02 ? wants : shot + (wants - shot) * (1 - exp(-4.5 * dt))
        near += (nearGoal - near) * (1 - exp(-7 * dt))
        tilt += (tiltGoal - tilt) * (1 - exp(-6 * dt))
        raised += ((fitting ? 1 : 0) - raised) * (1 - exp(-7 * dt))
        // On its card it stands still.
        figure.side = card ? 0 : grip.side
        figure.steady = fitting || nearGoal > 0.3
        if !card {
            let force = grip.jolt()
            if force > 0 { figure.shaken(force) }
        }
        if !dragging { turned += abs(spinSpeed) * dt }
        turned *= exp(-dt / 2.6)
        if turned > 10, abs(spinSpeed) < 2, !dragging { turned = 0; figure.whirled() }
        let gone = min(1, abs(figure.balance.slide) / 0.16)
        wide += (gone - wide) * (1 - exp(-3.5 * dt))
        figure.step(dt)
        feet?.position.x = figure.balance.slide
        feet?.scale = .init(repeating: 1 + 0.2 * figure.balance.sit)
        frame(figure.height)
        let riding = figure.kit?.gear == .bicycle, airborne = figure.kit?.gear == .wingsuit ? figure.kit?.hold ?? 0 : 0
        if wheels?.isEnabled != riding {
            wheels?.isEnabled = riding
            feet?.isEnabled = !riding
        }
        if faded != airborne {
            faded = airborne
            feet?.components.set(OpacityComponent(opacity: 1 - 0.55 * airborne))
        }
        guard measuring else { return }
        frames += 1
        counted += dt
        if counted >= 1 {
            fps = Int((Float(frames) / counted).rounded())
            lowest = lowest == 0 ? fps : min(lowest, fps)
            (frames, counted) = (0, 0)
        }
    }

    private var faded: Float = 0
    /// The height the camera looks at and how much of the world it sees, floor to ceiling (metres).
    private var seen: (middle: Float, tall: Float) = (0.9, 2)

    /// Seconds left holding still for a picture.
    private var posing: Float = 0

    /// Its face now, square, on a clear background. The Chrome and the camera hold still until it is taken.
    func portrait(tries: Int = 3, _ done: @escaping @MainActor (UIImage) -> Void) {
        guard let head = figure?.headCentre else { return }
        let (middle, tall) = seen
        posing = 0.6
        StageView.photo { photo in
            // Too slow to come: it moved in between.
            guard self.posing > 0 else {
                if tries > 1 { self.portrait(tries: tries - 1, done) }
                return
            }
            self.posing = 0
            guard let photo, let picture = photo.cgImage else { return }
            let high = CGFloat(picture.height), metre = high / CGFloat(tall), side = 0.62 * metre
            let x = CGFloat(picture.width) / 2 + CGFloat(head.x) * metre, y = high / 2 - CGFloat(head.y - middle) * metre
            guard let cut = picture.cropping(to: CGRect(x: x - side / 2, y: y - side / 2, width: side, height: side)) else { return }
            let format = UIGraphicsImageRendererFormat()
            (format.scale, format.opaque) = (1, false)
            done(UIGraphicsImageRenderer(size: CGSize(width: 192, height: 192), format: format).image { _ in
                UIImage(cgImage: cut).draw(in: CGRect(x: 0, y: 0, width: 192, height: 192))
            })
        }
    }

    private func frame(_ height: Float) {
        let points = Float(StageView.height)
        if card, points > 1 {
            // The head stays at the same place under the top of the picture, with room above it for a tall hat.
            let tall = points / Self.metre, middle = height * 1.05 + 0.23 - tall / 2, away = tall / 2 / tan(Self.fov * .pi / 360)
            seen = (middle, tall)
            camera.look(at: [0, middle, 0], from: [sin(lean.x * 0.16) * away, middle + sin(lean.y * 0.05) * away, cos(lean.x * 0.16) * away], relativeTo: nil)
            return
        }
        // Tall enough for the body, wide enough for the arms and the ears.
        let half = tan(Self.fov * .pi / 360)
        var whole = max(height * 1.75, 1.08 / aspect), centre = height * 0.513
        if room > 0.001 {
            // Between the clock and the shelves, on any phone.
            let above = simd_mix(Self.above.x, Self.above.y, raised), below = simd_mix(Self.below.x, Self.below.y, raised)
            let clear = max(0.3, 1 - (above + below) / points)
            let need = max(shot.x / clear, shot.y / aspect)
            whole += (need - whole) * room
            centre += (shot.z - ((below - above) / 2 / points - 0.035 * raised) * need - centre) * room
        }
        // Room for it to stumble; the floor stays where it was.
        let more = whole * 0.16 * wide
        whole += more
        centre += more * 0.27 - 0.13 * (figure?.balance.sit ?? 0)
        figure?.reach = whole * aspect / 2 * 0.42
        let close = max(0.62, 0.56 / aspect)
        let tall = whole + (close - whole) * near
        let middle = centre + (height * 0.80 + (figure?.kit?.lift ?? 0) - centre) * near - raised * tall * 0.035
        let away = tall / 2 / half
        seen = (middle, tall)
        let from = SIMD3<Float>(0, middle + sin(tilt) * away, cos(tilt) * away)
        camera.look(at: [0, middle, 0], from: from, relativeTo: nil)
    }

    func poke() {
        figure?.poke()
        pokes += 1
    }

    /// A second and a half of tickles, for whoever cannot rub the glass.
    func tickle() {
        Task {
            for _ in 0..<15 { figure?.rub(.belly, at: figure?.root.position.x ?? 0); try? await Task.sleep(for: .milliseconds(100)) }
        }
    }

    #if DEBUG
    /// Development: `-act tilt|fall|tickle|helpless|pet|nose|belly|hand|leg|shake|spin|cross|demo` at launch.
    func act(_ name: String) async {
        func wait(_ seconds: Double) async { try? await Task.sleep(for: .seconds(seconds)) }
        func rub(_ zone: Zone, _ seconds: Double, at x: Float) async {
            for _ in 0..<Int(seconds * 20) { figure?.rub(zone, at: (figure?.root.position.x ?? 0) + x); await wait(0.05) }
        }
        switch name {
        case "tilt": grip.held = 0.42; await wait(1.8); grip.held = -0.42; await wait(2); grip.held = 0
        case "fall": grip.held = 0.95; await wait(2.4); grip.held = 0
        case "tickle": await rub(.belly, 2.4, at: 0.1)
        case "helpless": await rub(.belly, 4.6, at: 0.1)
        case "pet": await rub(.head, 2.6, at: 0.15)
        case "nose": figure?.tap(.head)
        case "belly": figure?.tap(.belly)
        case "hand": figure?.tap(.hand(left: true))
        case "leg": figure?.tap(.leg(left: false))
        case "shake": for _ in 0..<26 { figure?.shaken(2); await wait(0.05) }
        case "spin": figure?.whirled()
        case "cross": for _ in 0..<7 { figure?.tap(.head); await wait(0.2) }
        case "demo":
            for (one, rest) in [("tilt", 1.2), ("fall", 2.6), ("tickle", 1.2), ("pet", 1.2), ("nose", 1.2), ("belly", 1.4), ("hand", 2.4), ("leg", 1.4), ("shake", 4), ("helpless", 3)] { await act(one); await wait(rest) }
        default: break
        }
    }
    #endif

    func drag(in size: CGSize) -> some Gesture {
        DragGesture(minimumDistance: 0)
            .onChanged { [weak self] value in
                guard let self, let figure = self.figure else { return }
                if !self.dragging {
                    self.dragging = true
                    self.dragged = .zero
                    self.rubbing = false
                    self.rub.start([Float(value.startLocation.x), Float(value.startLocation.y)])
                    self.spinSpeed = 0
                    self.spinGoal = nil
                }
                let moved = Float(value.translation.width - self.dragged.width)
                self.dragged = value.translation
                let here = self.spot(value.location, in: size)
                if self.rub.move([Float(value.location.x), Float(value.location.y)], at: value.time.timeIntervalSinceReferenceDate), let zone = figure.zone(at: here) {
                    self.rubbing = true
                    figure.rub(zone, at: here.x)
                }
                // Tickled, it is not turned.
                if !self.rubbing {
                    figure.spin += moved * 0.011
                    self.turned += abs(moved) * 0.011
                }
                self.tiltGoal = min(0.3, max(-0.04, self.tiltGoal + Float(value.velocity.height) * 0.00001))
                let face = 0.27 + 0.1 * CGFloat(self.near)
                figure.finger = [Float(value.location.x / size.width - 0.5) * 1.1, Float(value.location.y / size.height - face) * 0.8]
            }
            .onEnded { [weak self] value in
                guard let self else { return }
                self.dragging = false
                self.figure?.finger = nil
                if hypot(value.translation.width, value.translation.height) < 8 {
                    if let zone = self.figure?.zone(at: self.spot(value.location, in: size)) { self.figure?.tap(zone) } else { self.poke() }
                } else if self.rubbing {
                    // It turns back to whoever tickles it.
                    if self.figure?.kit == nil { self.face(quietly: true) }
                } else {
                    self.spinSpeed = min(9, max(-9, Float(value.velocity.width) * 0.011))
                }
            }
    }

    var pinch: some Gesture {
        MagnifyGesture()
            .onChanged { [weak self] value in
                guard let self else { return }
                let start = self.pinchStart ?? self.nearGoal
                self.pinchStart = start
                self.nearGoal = min(1, max(0, start + Float(log2(value.magnification)) * 0.9))
            }
            .onEnded { [weak self] _ in self?.pinchStart = nil }
    }
}

/// Pictures the studio is lit with, drawn once at launch.
private enum Studio {
    enum Broken: Error { case noPicture }

    private static func draw(_ width: Int, _ height: Int, _ paint: (CGContext) -> Void) throws -> CGImage {
        guard let space = CGColorSpace(name: CGColorSpace.sRGB),
              let context = CGContext(data: nil, width: width, height: height, bitsPerComponent: 8, bytesPerRow: 0, space: space,
                                      bitmapInfo: CGImageAlphaInfo.premultipliedLast.rawValue) else { throw Broken.noPicture }
        paint(context)
        guard let image = context.makeImage() else { throw Broken.noPicture }
        return image
    }

    private static func color(_ r: CGFloat, _ g: CGFloat, _ b: CGFloat, _ a: CGFloat = 1) -> CGColor {
        CGColor(srgbRed: r, green: g, blue: b, alpha: a)
    }

    /// A sky at blue hour with soft boxes: what the Chrome's skin and eyes reflect.
    static func sky() throws -> CGImage {
        try draw(1024, 512) { c in
            let bands = [color(0.05, 0.05, 0.07), color(0.16, 0.15, 0.20), color(0.62, 0.50, 0.58), color(0.36, 0.42, 0.66), color(0.12, 0.16, 0.34)]
            let gradient = CGGradient(colorsSpace: nil, colors: bands as CFArray, locations: [0, 0.46, 0.53, 0.68, 1])!
            c.drawLinearGradient(gradient, start: .zero, end: CGPoint(x: 0, y: 512), options: [])
            func box(_ x: CGFloat, _ y: CGFloat, _ w: CGFloat, _ h: CGFloat, _ fill: CGColor) {
                c.setShadow(offset: .zero, blur: 26, color: fill)
                c.setFillColor(fill)
                c.addPath(CGPath(roundedRect: CGRect(x: x, y: y, width: w, height: h), cornerWidth: 14, cornerHeight: 14, transform: nil))
                c.fillPath()
            }
            for x in [CGFloat(600), 330] { box(x, 300, 90, 130, color(1, 1, 1)) }
            box(40, 270, 60, 120, color(0.35, 1, 0.55))
            box(900, 270, 60, 120, color(0.45, 0.85, 1))
        }
    }

    /// A white studio with a dark line at the horizon, for chrome.
    static func hall() throws -> CGImage {
        try draw(1024, 512) { c in
            let bands = [color(0.20, 0.21, 0.25), color(0.42, 0.43, 0.48), color(0.03, 0.04, 0.06), color(0.10, 0.11, 0.15), color(0.52, 0.56, 0.66), color(0.30, 0.34, 0.44)]
            let gradient = CGGradient(colorsSpace: nil, colors: bands as CFArray, locations: [0, 0.36, 0.47, 0.58, 0.72, 1])!
            c.drawLinearGradient(gradient, start: .zero, end: CGPoint(x: 0, y: 512), options: [])
            for (x, w) in [(CGFloat(80), CGFloat(120)), (330, 150), (600, 130), (860, 100)] {
                c.setShadow(offset: .zero, blur: 22, color: color(1, 1, 1))
                c.setFillColor(color(1, 1, 1))
                c.fill(CGRect(x: x, y: 300, width: w, height: 150))
            }
        }
    }

    private static func blot(_ c: CGContext, _ x: CGFloat, _ y: CGFloat, _ rx: CGFloat, _ ry: CGFloat, _ dark: CGFloat) {
        c.saveGState()
        c.translateBy(x: x, y: y)
        c.scaleBy(x: rx, y: ry)
        let steps = (0...6).map { i -> CGColor in
            let t = CGFloat(i) / 6
            return color(0, 0, 0.02, dark * (1 - t) * (1 - t))
        }
        let gradient = CGGradient(colorsSpace: nil, colors: steps as CFArray, locations: nil)!
        c.drawRadialGradient(gradient, startCenter: .zero, startRadius: 0, endCenter: .zero, endRadius: 1, options: [])
        c.restoreGState()
    }

    /// Two soft feet of darkness and a wider one around.
    static func contact() throws -> CGImage {
        try draw(512, 376) { c in
            blot(c, 256, 188, 230, 160, 0.55)
            blot(c, 204, 180, 62, 78, 0.8)
            blot(c, 308, 180, 62, 78, 0.8)
        }
    }

    /// Under a bicycle: a long one, and one where each wheel touches.
    static func tracks() throws -> CGImage {
        try draw(256, 626) { c in
            blot(c, 128, 313, 105, 300, 0.6)
            // Metres ahead and behind its middle, 285 points each; the picture's top is behind.
            for z in [CGFloat(0.556), -0.559] {
                blot(c, 128, 313 - z * 285, 26, 70, 0.9)
                blot(c, 128, 313 - z * 285, 60, 120, 0.4)
            }
        }
    }
}
