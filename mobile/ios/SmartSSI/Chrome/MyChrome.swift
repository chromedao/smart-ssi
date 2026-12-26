import RealityKit
import SwiftUI
import simd

private let green = Color(red: 0, green: 1, blue: 0.255)

/// The Chrome, alive and full screen: drag to turn it, pinch to come closer, touch it to get a reaction.
struct MyChromeTab: View {
    @Binding var bright: Bool
    @StateObject private var stage = ChromeStage()
    @StateObject private var account = HubAccount()
    @Environment(\.scenePhase) private var scene
    @Environment(\.accessibilityReduceMotion) private var reduceMotion

    var body: some View {
        let backdrop = Backdrop(stage.staged ?? account.player?.chrome?.look)
        ZStack(alignment: .topLeading) {
            backdrop.view
            GeometryReader { box in
                RealityView { content in
                    content.camera = .virtual
                    content.renderingEffects.antialiasing = .multisample4X
                    content.renderingEffects.motionBlur = .disabled
                    content.renderingEffects.cameraGrain = .disabled
                    content.renderingEffects.depthOfField = .disabled
                    await stage.build(in: content)
                }
                .opacity(stage.ready ? 1 : 0)
                .animation(.easeOut(duration: 0.5), value: stage.ready)
                .gesture(stage.drag(in: box.size))
                .simultaneousGesture(stage.pinch)
                .onAppear { stage.aspect = Float(box.size.width / max(1, box.size.height)) }
                .onChange(of: box.size) { _, size in stage.aspect = Float(size.width / max(1, size.height)) }
            }
            .ignoresSafeArea()
            .accessibilityElement()
            .accessibilityLabel("My Chrome, a living 3D character")
            .accessibilityAction(named: "Say hello") { stage.poke() }
            VStack(alignment: .leading, spacing: 4) {
                HStack(alignment: .top) {
                    VStack(alignment: .leading, spacing: 4) {
                        // Hold the line for a second to see how fast the phone draws (for testers).
                        Text(account.player?.chrome.map { "CHROME #\($0.id)" } ?? "CHROMES COMPANION")
                            .font(.caption.monospaced()).foregroundStyle(backdrop.accent)
                            .contentTransition(.numericText())
                            .contentShape(Rectangle().inset(by: -14))
                            .onLongPressGesture(minimumDuration: 1) { stage.measuring.toggle() }
                        Text(account.player?.name ?? "My Chrome")
                            .font(.largeTitle.monospaced().bold()).lineLimit(1).minimumScaleFactor(0.6)
                            .foregroundStyle(backdrop.ink)
                            .allowsHitTesting(false)
                    }
                    // Face to face, the hair takes that place.
                    .opacity(stage.close ? 0 : 1)
                    .animation(.easeOut(duration: 0.25), value: stage.close)
                    Spacer(minLength: 12)
                    if account.signedIn { AccountMenu(account: account, ink: backdrop.ink) }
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
                Foot(account: account, backdrop: backdrop)
            }
            .padding(20)
            .animation(.snappy(duration: 0.35), value: account.player)
            .animation(.snappy(duration: 0.25), value: account.notice)
        }
        .onChange(of: backdrop.bright, initial: true) { _, now in bright = now }
        .task { await account.refresh() }
        // Another tab is in front: it holds still.
        .onAppear { stage.asleep = false }
        .onDisappear { stage.asleep = true }
        .onChange(of: scene) { _, now in if now == .active { Task { await account.refresh() } } }
        .onChange(of: account.player?.chrome?.look, initial: true) { _, look in stage.wear(look) }
        .onChange(of: stage.dressed) { stage.figure?.calmBody = reduceMotion }
        .sensoryFeedback(.impact(flexibility: .soft), trigger: stage.pokes)
        .onAppear { stage.figure?.calmBody = reduceMotion }
        .onChange(of: reduceMotion) { _, calm in stage.figure?.calmBody = calm }
        .onChange(of: stage.ready) { stage.figure?.calmBody = reduceMotion }
    }
}

private extension View {
    /// Liquid Glass for what floats over the Chrome; a flat colour before iOS 26.
    @ViewBuilder func floating(tint: Color?, plain: Color, in shape: some Shape) -> some View {
        if #available(iOS 26, *) {
            glassEffect(.regular.tint(tint).interactive(), in: shape)
        } else {
            background(plain, in: shape)
        }
    }
}

private struct AccountMenu: View {
    @ObservedObject var account: HubAccount
    let ink: Color
    @State private var leaving = false

    var body: some View {
        Menu {
            Button("Sign out", systemImage: "rectangle.portrait.and.arrow.right") { leaving = true }
        } label: {
            Image(systemName: "ellipsis").font(.headline).foregroundStyle(ink)
                .frame(width: 44, height: 44).contentShape(Circle())
                .floating(tint: nil, plain: ink.opacity(0.1), in: Circle())
        }
        .accessibilityLabel("Account")
        .confirmationDialog("Sign out of the Hub on this iPhone?", isPresented: $leaving, titleVisibility: .visible) {
            Button("Sign out", role: .destructive) { account.signOut() }
        } message: {
            Text("Your badges stay on this phone.")
        }
    }
}

private let glassy = if #available(iOS 26, *) { true } else { false }

/// Under the Chrome: signing in, or the Chromes the player can show.
private struct Foot: View {
    @ObservedObject var account: HubAccount
    let backdrop: Backdrop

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
            } else if let player = account.player, player.chromes.count > 1 {
                Shelf(account: account, player: player, ink: backdrop.ink, ring: backdrop.bright ? backdrop.ink : green)
            }
        }
        .frame(maxWidth: .infinity)
    }
}

private struct Shelf: View {
    @ObservedObject var account: HubAccount
    let player: Player
    let ink: Color, ring: Color

    var body: some View {
        let worn = account.choosing ?? player.chrome?.id
        ScrollViewReader { shelf in
            ScrollView(.horizontal) {
                HStack(spacing: 10) {
                    ForEach(player.chromes) { held in
                        Button { account.choose(held.id) } label: {
                            AsyncImage(url: held.art) { $0.resizable().scaledToFill() } placeholder: { ink.opacity(0.08) }
                                .frame(width: 60, height: 60)
                                .clipShape(RoundedRectangle(cornerRadius: 12))
                                .overlay(RoundedRectangle(cornerRadius: 12).strokeBorder(held.id == worn ? ring : ink.opacity(0.2), lineWidth: held.id == worn ? 2.5 : 1))
                                .overlay { if account.choosing == held.id { ProgressView().tint(.white) } }
                        }
                        .buttonStyle(.plain)
                        .id(held.id)
                        .accessibilityLabel(held.name)
                        .accessibilityAddTraits(held.id == worn ? .isSelected : [])
                    }
                }
                .padding(.horizontal, 20)
            }
            .scrollIndicators(.hidden)
            .padding(.horizontal, -20)
            .disabled(account.choosing != nil)
            .sensoryFeedback(.selection, trigger: account.choosing) { _, now in now != nil }
            .onAppear { if let worn { shelf.scrollTo(worn, anchor: .center) } }
        }
    }
}

/// The Hub at blue hour, out of focus.
private struct BlueHour: View {
    var body: some View {
        ZStack {
            LinearGradient(stops: [
                .init(color: Color(red: 0.035, green: 0.045, blue: 0.10), location: 0),
                .init(color: Color(red: 0.10, green: 0.12, blue: 0.24), location: 0.45),
                .init(color: Color(red: 0.27, green: 0.22, blue: 0.36), location: 0.74),
                .init(color: Color(red: 0.10, green: 0.10, blue: 0.17), location: 0.86),
                .init(color: Color(red: 0.03, green: 0.035, blue: 0.06), location: 1),
            ], startPoint: .top, endPoint: .bottom)
            RadialGradient(colors: [Color(red: 0.55, green: 0.62, blue: 0.95).opacity(0.28), .clear],
                           center: .init(x: 0.5, y: 0.38), startRadius: 0, endRadius: 330)
        }
    }
}

/// What is behind the Chrome: its picture's own background, or the Hub's sky for the graphite one.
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
    var accent: Color { corners.isEmpty ? green : ink.opacity(0.7) }

    @ViewBuilder var view: some View {
        ZStack {
            BlueHour()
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
final class ChromeStage: ObservableObject {
    @Published private(set) var ready = false
    @Published private(set) var failed = false
    @Published private(set) var pokes = 0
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

    func wear(_ look: Look?) {
        // Coming back to the tab asks again for what is already on.
        guard staged == nil, look != wanted else { return }
        wanted = look
        guard let figure, ready else { return }
        Task {
            await figure.wear(look, turn: true)
            dressed += 1
        }
    }
    var aspect: Float = 0.46

    private let camera = PerspectiveCamera()
    private var updates: EventSubscription?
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

    func build(in content: RealityViewCameraContent) async {
        guard figure == nil else { return }
        let started = Date()
        do {
            async let warm: Void = Wardrobe.warm()
            let chrome = try await ChromeFigure()
            await warm
            var content = content
            content.add(chrome.root)
            try await light(chrome, in: &content)
            camera.camera.fieldOfViewInDegrees = Self.fov
            camera.camera.fieldOfViewOrientation = .vertical
            camera.camera.near = 0.05
            content.add(camera)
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
            updates = content.subscribe(to: SceneEvents.Update.self) { [weak self] event in
                self?.step(Float(event.deltaTime))
            }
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
    private func light(_ chrome: ChromeFigure, in content: inout RealityViewCameraContent) async throws {
        func lamp(_ color: UIColor, _ lux: Float, _ from: SIMD3<Float>) {
            let lamp = DirectionalLight()
            lamp.light.color = color
            lamp.light.intensity = lux
            lamp.look(at: [0, 0.9, 0], from: from + [0, 0.9, 0], relativeTo: nil)
            content.add(lamp)
        }
        lamp(.white, 2600, [2.2, 2.4, 3])
        lamp(UIColor(red: 0.30, green: 1, blue: 0.49, alpha: 1), 4200, [-3, 1.2, -2.2])
        lamp(UIColor(red: 0.62, green: 0.85, blue: 1, alpha: 1), 2600, [3, 1.6, -2.4])

        let sky = Entity()
        let map = try await EnvironmentResource(equirectangular: Studio.sky(), withName: "studio")
        sky.components.set(ImageBasedLightComponent(source: .single(map), intensityExponent: 0.4))
        content.add(sky)
        receive(chrome.root, sky)
        chrome.onNewPart = { [weak self] part in self?.receive(part, sky) }

        // The floor is only its shadow: the Chrome stands in the backdrop.
        var pool = UnlitMaterial()
        pool.color = .init(tint: .white, texture: .init(try await TextureResource(image: Studio.contact(), options: .init(semantic: .color))))
        pool.blending = .transparent(opacity: 1.0)
        let floor = ModelEntity(mesh: .generatePlane(width: 1.5, depth: 1.1), materials: [pool])
        floor.position = [0, 0.001, 0.02]
        content.add(floor)
    }

    private func receive(_ entity: Entity, _ sky: Entity) {
        entity.components.set(ImageBasedLightReceiverComponent(imageBasedLight: sky))
        for child in entity.children { receive(child, sky) }
    }

    private func step(_ dt: Float) {
        guard let figure, !asleep else { return }
        if !dragging {
            figure.spin += spinSpeed * dt
            spinSpeed *= exp(-3.2 * dt)
        }
        near += (nearGoal - near) * (1 - exp(-7 * dt))
        tilt += (tiltGoal - tilt) * (1 - exp(-6 * dt))
        figure.step(dt)
        frame(figure.height)
        guard measuring else { return }
        frames += 1
        counted += dt
        if counted >= 1 {
            fps = Int((Float(frames) / counted).rounded())
            lowest = lowest == 0 ? fps : min(lowest, fps)
            (frames, counted) = (0, 0)
        }
    }

    private func frame(_ height: Float) {
        // Tall enough for the body, wide enough for the arms and the ears.
        let half = tan(Self.fov * .pi / 360)
        let whole = max(height * 1.75, 1.08 / aspect), close = max(0.62, 0.56 / aspect)
        let tall = whole + (close - whole) * near
        let middle = height * (0.513 + (0.80 - 0.513) * near)
        let away = tall / 2 / half
        let from = SIMD3<Float>(0, middle + sin(tilt) * away, cos(tilt) * away)
        camera.look(at: [0, middle, 0], from: from, relativeTo: nil)
    }

    func poke() {
        figure?.poke()
        pokes += 1
    }

    func drag(in size: CGSize) -> some Gesture {
        DragGesture(minimumDistance: 0)
            .onChanged { [weak self] value in
                guard let self, let figure = self.figure else { return }
                if !self.dragging {
                    self.dragging = true
                    self.dragged = .zero
                    self.spinSpeed = 0
                }
                let moved = Float(value.translation.width - self.dragged.width)
                self.dragged = value.translation
                figure.spin += moved * 0.011
                self.tiltGoal = min(0.3, max(-0.04, self.tiltGoal + Float(value.velocity.height) * 0.00001))
                let face = 0.27 + 0.1 * CGFloat(self.near)
                figure.finger = [Float(value.location.x / size.width - 0.5) * 1.1, Float(value.location.y / size.height - face) * 0.8]
            }
            .onEnded { [weak self] value in
                guard let self else { return }
                self.dragging = false
                self.figure?.finger = nil
                if hypot(value.translation.width, value.translation.height) < 8 {
                    self.poke()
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

    /// Two soft feet of darkness and a wider one around.
    static func contact() throws -> CGImage {
        try draw(512, 376) { c in
            func blot(_ x: CGFloat, _ y: CGFloat, _ rx: CGFloat, _ ry: CGFloat, _ dark: CGFloat) {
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
            blot(256, 188, 230, 160, 0.55)
            blot(204, 180, 62, 78, 0.8)
            blot(308, 180, 62, 78, 0.8)
        }
    }
}
