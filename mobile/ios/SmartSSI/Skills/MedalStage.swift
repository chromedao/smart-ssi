import AVFoundation
import RealityKit
import SwiftUI
import simd

/// The medals of My Skills (Skills/Medals.usdz, built by mobile/scripts/build-medals-usdz.mjs), all on one stage laid
/// under the page: each stands where its slot is, and comes forward when it is opened. Earned, a medal has the colours of
/// the Hub's guide on its rim and a scene of its own behind its symbol (MedalPaint); until then it is dark metal.
@MainActor
final class MedalStage: ObservableObject, StageSet {
    let set = Entity()
    var loading: Task<Void, Never>?
    /// Which medals, and the symbol of each.
    private let ids: [(id: String, symbol: String)]

    /// Those that show a question mark until they are earned.
    private let secret: Set<String>
    private var mark: MeshResource?

    init(_ ids: [(id: String, symbol: String)], secret: Set<String> = []) { (self.ids, self.secret) = (ids, secret) }

    @Published private(set) var ready = false
    @Published private(set) var failed = false
    var asleep = false
    var calm = false

    // Where things are, in points. The page and its slots share one space; the page's place on screen comes with it.
    /// The size of the page the stage lies under.
    var page = CGSize(width: 393, height: 852) { didSet { if page != oldValue { frame() } } }
    /// The page's top left corner on the screen.
    var origin = CGPoint.zero
    /// Where the open medal goes, on the screen.
    var hero = CGRect.zero
    var screen: CGFloat = 852

    private struct Medal {
        let body: Entity, name: String
        /// The shape of its symbol, which a secret one shows only once it is earned.
        var own: MeshResource?
        var rim: ModelEntity, symbol: ModelEntity, line: ModelEntity, scene: ModelEntity
        /// Its pictures on the wall, made when it is first lit, and those it wears now.
        var small: MedalPaint.Pictures?, worn: MedalPaint.Pictures?
        var slot = CGRect.zero
        /// How lit it is: 0 never earned, 1 earned.
        var level: Float = 0, goal: Float = 0, painted: Float = -1
        /// Seconds since it was earned; negative when nothing happens.
        var flash: Float = -1
        var spin: Float = 0, speed: Float = 0, tilt: Float = 0
        /// Its pictures have just been put on: they are painted at once.
        var fresh = false
        /// How it was turned and lit when it was last painted: with less motion asked for, nothing else repaints it.
        var seen: (turn: simd_quatf, level: Float)?
        let sway: Float
    }
    private var medals: [String: Medal] = [:]
    private var slots: [String: CGRect] = [:], goals: [String: Float] = [:]

    private(set) var open: String?
    /// How far the open medal is on its way, 0 in its slot, 1 in front.
    private var way: Float = 0, wayGoal: Float = 0
    private var shown = CGRect.zero
    let camera = PerspectiveCamera()
    private var code: RingCode?, paints: MedalPaint?
    /// Finer pictures, for the one that is open.
    private var large: MedalPaint.Pictures?
    private var turn = 0, time: Float = 0
    private var seconds: Float = 0, lean: Float = 0, last: CGFloat?
    private var dragging = false, dragged: CGSize = .zero
    private var player: AVAudioPlayer?

    /// One unit is a hundred points. The camera is far, so a medal at the edge of the page looks as straight as one in the middle.
    private static let unit: CGFloat = 100, away: Float = 60

    // MARK: What the page asks

    func place(_ id: String, _ slot: CGRect) {
        slots[id] = slot
        medals[id]?.slot = slot
    }

    func light(_ id: String, _ earned: Bool) {
        #if DEBUG
        // Development: `-lightAll YES` at launch lights every medal.
        let on = earned || UserDefaults.standard.bool(forKey: "lightAll")
        #else
        let on = earned
        #endif
        goals[id] = on ? 1 : 0
        medals[id]?.goal = on ? 1 : 0
    }

    func show(_ id: String) {
        if open != nil, open != id { way = 0 }
        (open, wayGoal, shown) = (id, 1, .zero)
        (dragging, dragged) = (false, .zero)
    }

    func hide() { (wayGoal, dragging) = (0, false) }

    /// A turn on itself, when it is touched.
    func turn(_ id: String, _ speed: Float = 5) { if !calm { medals[id]?.speed = speed } }

    /// Puts it out, for the moment before it is earned.
    func dim(_ id: String) {
        medals[id]?.level = 0
        medals[id]?.goal = 0
        medals[id]?.flash = -1
    }

    /// The moment it is earned: it lights up, spins, and the Ring's three notes play. Silent when the phone is.
    func wake(_ id: String) {
        light(id, true)
        medals[id]?.flash = 0
        turn(id, 15)
        guard let url = Bundle.main.url(forResource: "RingWake", withExtension: "m4a") else { return }
        Sound.open()
        player = try? AVAudioPlayer(contentsOf: url)
        player?.play()
    }

    func drag() -> some Gesture {
        DragGesture(minimumDistance: 4)
            .onChanged { [weak self] value in
                guard let self, let open else { return }
                if !dragging { (dragging, dragged) = (true, .zero) }
                medals[open]?.speed = 0
                medals[open]?.spin += Float(value.translation.width - dragged.width) * 0.011
                let tilt = (medals[open]?.tilt ?? 0) + Float(value.translation.height - dragged.height) * 0.006
                medals[open]?.tilt = min(0.55, max(-0.55, tilt))
                dragged = value.translation
            }
            .onEnded { [weak self] value in
                guard let self, let open else { return }
                dragging = false
                medals[open]?.speed = min(12, max(-12, Float(value.velocity.width) * 0.011))
            }
    }

    // MARK: Building

    private enum Broken: Error { case missing(String), noPicture }

    func build() async {
        do {
            let model = try await Entity(named: "Medals", in: .main)
            func mesh(_ name: String) throws -> MeshResource {
                guard let found = model.findEntity(named: name) else { throw Broken.missing(name) }
                let entity = found as? ModelEntity ?? found.children.first { $0 is ModelEntity } as? ModelEntity
                guard let mesh = entity?.model?.mesh else { throw Broken.missing(name) }
                return mesh
            }
            func metal(_ tone: CGFloat, _ rough: Float, _ metallic: Float) -> PhysicallyBasedMaterial {
                var material = PhysicallyBasedMaterial()
                material.baseColor = .init(tint: UIColor(white: tone, alpha: 1))
                material.roughness = .init(floatLiteral: rough)
                material.metallic = .init(floatLiteral: metallic)
                return material
            }
            let code = try RingCode()
            self.code = code
            let rim = try mesh("Rim"), clips = try mesh("Clips"), dish = try mesh("Dish"), back = try mesh("Back")
            mark = try mesh("Skill_secret")
            let line = try mesh("Line"), pane = try mesh("Scene")
            let paints = try await MedalPaint(rim: rim)
            (self.paints, large) = (paints, try paints.pictures(1024))
            let black = metal(0.012, 0.42, 0), clip = metal(0.03, 0.34, 0), satin = metal(0.42, 0.36, 1), none = UnlitMaterial(color: .black)

            let sky = Entity()
            sky.components.set(ImageBasedLightComponent(source: .single(try await EnvironmentResource(equirectangular: Self.studio(), withName: "medal-studio")), intensityExponent: 1.5))
            set.addChild(sky)
            for (i, one) in ids.enumerated() {
                var medal = Medal(body: Entity(), name: one.symbol, rim: ModelEntity(mesh: rim, materials: [black]), symbol: ModelEntity(mesh: try mesh("Skill_\(one.symbol)"), materials: [black]),
                                  line: ModelEntity(mesh: line, materials: [none]), scene: ModelEntity(mesh: pane, materials: [none]), sway: Float(i))
                for part in [medal.rim, medal.symbol, medal.line, medal.scene, ModelEntity(mesh: clips, materials: [clip]),
                             ModelEntity(mesh: dish, materials: [black]), ModelEntity(mesh: back, materials: [satin])] {
                    part.components.set(ImageBasedLightReceiverComponent(imageBasedLight: sky))
                    medal.body.addChild(part)
                }
                medal.own = medal.symbol.model?.mesh
                medal.slot = slots[one.id] ?? .zero
                medal.goal = goals[one.id] ?? 0
                medal.level = medal.goal
                medal.body.isEnabled = false
                set.addChild(medal.body)
                medals[one.id] = medal
            }
            camera.camera.fieldOfViewOrientation = .vertical
            frame()
            step(0.016)
            ready = true
        } catch {
            failed = true
            NSLog("[skills] could not load: %@", String(describing: error))
        }
    }

    private func frame() {
        camera.position = [0, 0, Self.away]
        camera.camera.fieldOfViewInDegrees = 2 * atan(Float(page.height / Self.unit) / 2 / Self.away) * 180 / .pi
    }

    // MARK: Every frame

    func step(_ dt: Float) {
        guard !asleep else { return }
        seconds += dt
        way += (wayGoal - way) * (1 - exp(-7 * dt))
        if abs(wayGoal - way) < 0.002 {
            way = wayGoal
            if wayGoal == 0 { open = nil }
        }
        let aim = hero.offsetBy(dx: -origin.x, dy: -origin.y)
        if shown == .zero { shown = aim } else {
            let k = CGFloat(1 - exp(-8 * dt))
            shown = CGRect(x: shown.minX + (aim.minX - shown.minX) * k, y: shown.minY + (aim.minY - shown.minY) * k,
                           width: shown.width + (aim.width - shown.width) * k, height: shown.height + (aim.height - shown.height) * k)
        }
        // Scrolling pushes the medals back a little, like coins on a shelf.
        let moved = Float((last ?? origin.y) - origin.y)
        last = origin.y
        let push: Float = calm || open != nil ? 0 : min(0.3, max(-0.3, moved * 0.02))
        lean += (push - lean) * (1 - exp(-8 * dt))

        let eased = way * way * (3 - 2 * way)
        turn += 1
        if !calm { time += dt }
        var jobs: [(pictures: MedalPaint.Pictures, symbol: String, turn: simd_quatf, level: Float)] = [], code = false
        for id in Array(medals.keys) {
            guard var medal = medals[id] else { continue }
            let mine = id == open
            var box = medal.slot
            if mine {
                let k = CGFloat(eased), side = min(shown.width, shown.height)
                let from = min(box.width, box.height), size = from + (side - from) * k
                let x = box.midX + (shown.midX - box.midX) * k, y = box.midY + (shown.midY - box.midY) * k
                box = CGRect(x: x - size / 2, y: y - size / 2, width: size, height: size)
            }
            let gone: Float = open != nil && !mine ? min(1, eased * 1.6) : 0
            let onScreen = box.width > 0 && box.maxY + origin.y > -40 && box.minY + origin.y < screen + 40
            medal.body.isEnabled = onScreen && gone < 0.99
            move(&medal, held: mine && dragging, dt)
            if medal.body.isEnabled {
                if gone > 0.001 { medal.body.components.set(OpacityComponent(opacity: 1 - gone)) } else { medal.body.components.remove(OpacityComponent.self) }
                medal.body.scale = SIMD3(repeating: Float(min(box.width, box.height) / 2 / Self.unit) / 1.02 * (1 - 0.12 * gone))
                medal.body.position = [Float((box.midX - page.width / 2) / Self.unit), Float((page.height / 2 - box.midY) / Self.unit), mine ? 3 * eased : 0]
                let sway: Float = calm || (mine && dragging) ? 0 : 1
                medal.body.orientation = simd_quatf(angle: 0.08 + medal.tilt + lean + sin(seconds * 0.7 + medal.sway) * 0.035 * sway, axis: [1, 0, 0])
                    * simd_quatf(angle: -0.24 + medal.spin + sin(seconds * 0.5 + medal.sway * 1.7) * 0.15 * sway, axis: [0, 1, 0])
                paint(&medal, open: mine)
                // On the wall, each is painted every other frame: they move slowly.
                let still = calm && medal.seen.map { $0.turn == medal.body.orientation && $0.level == medal.level } ?? false
                if let worn = medal.worn, medal.fresh || !still, mine || medal.flash >= 0 || medal.fresh || (turn + Int(medal.sway)) % 2 == 0 {
                    jobs.append((worn, medal.name, medal.body.orientation, medal.level))
                    code = code || MedalPaint.runsCode(medal.name)
                    (medal.fresh, medal.seen) = (false, (medal.body.orientation, medal.level))
                }
            }
            medals[id] = medal
        }
        guard let sheet = self.code else { return }
        sheet.step(dt, speed: calm || !code ? 0 : 1)
        paints?.paint(jobs, time: time, code: sheet.sheet)
    }

    private func move(_ medal: inout Medal, held: Bool, _ dt: Float) {
        if !held {
            medal.spin += medal.speed * dt
            medal.speed *= exp(-2.1 * dt)
            // Left alone, it comes back with its symbol in front.
            if abs(medal.speed) < 0.9 {
                let home = (medal.spin / (2 * .pi)).rounded() * 2 * .pi
                medal.spin += (home - medal.spin) * (1 - exp(-2.2 * dt))
            }
            medal.tilt *= exp(-1.8 * dt)
        }
        if medal.flash >= 0 {
            medal.flash += dt
            let rise = min(1, medal.flash / 0.35)
            medal.level = rise + 2.2 * rise * exp(-2.4 * max(0, medal.flash - 0.35))
            if medal.flash > 4 { medal.flash = -1 }
        } else {
            medal.level += (medal.goal - medal.level) * (1 - exp(-3 * dt))
        }
    }

    private func paint(_ medal: inout Medal, open: Bool) {
        let lit = medal.level > 0.02
        if lit, medal.small == nil { medal.small = try? paints?.pictures(512) }
        let wear = lit ? (open ? large : medal.small) : nil
        let changed = wear !== medal.worn
        guard changed || abs(medal.level - medal.painted) > 0.004 else { return }
        medal.painted = medal.level
        let on = CGFloat(min(1, medal.level)), over = CGFloat(max(0, medal.level - 1))
        func mix(_ a: CGFloat, _ b: CGFloat) -> CGFloat { a + (b - a) * on }
        func metal(_ tone: CGFloat, _ rough: CGFloat) -> PhysicallyBasedMaterial {
            var material = PhysicallyBasedMaterial()
            material.baseColor = .init(tint: UIColor(red: tone * 0.97, green: tone * 0.98, blue: tone, alpha: 1))
            material.roughness = .init(floatLiteral: Float(rough))
            material.metallic = 1.0
            return material
        }
        var face = metal(mix(0.7, 1), mix(0.4, 0.1))
        // Never black, whatever it reflects.
        face.emissiveColor = .init(color: UIColor(white: 1, alpha: 1))
        face.emissiveIntensity = Float(mix(0.03, 0.24) + over * 0.25)
        medal.symbol.model?.materials = [face]

        (medal.line.isEnabled, medal.scene.isEnabled) = (lit, lit)
        if secret.contains(medal.name), let mark, let own = medal.own { medal.symbol.model?.mesh = lit ? own : mark }
        if changed {
            (medal.worn, medal.fresh) = (wear, true)
            if let wear {
                medal.rim.model?.materials = [Self.picture(wear.rim)]
                medal.scene.model?.materials = [Self.picture(wear.scene)]
            }
        }
        if !lit { medal.rim.model?.materials = [metal(0.36, 0.34)] }
        // The skill's second colour round the scene; past full strength it turns white.
        let edge = MedalPaint.edge(medal.name)
        func tone(_ c: Float) -> CGFloat { min(1, CGFloat(c) * on + over * 0.5) }
        medal.line.model?.materials = [UnlitMaterial(color: UIColor(red: tone(edge.x), green: tone(edge.y), blue: tone(edge.z), alpha: 1))]
    }

    /// Shown as it was painted: the light is already in it.
    private static func picture(_ texture: TextureResource) -> UnlitMaterial {
        var material = UnlitMaterial(applyPostProcessToneMap: false)
        material.color = .init(tint: .white, texture: .init(texture, sampler: around))
        return material
    }

    /// The rim's picture goes all the way round.
    private static let around: MaterialParameters.Texture.Sampler = {
        let sampler = MTLSamplerDescriptor()
        (sampler.sAddressMode, sampler.tAddressMode) = (.repeat, .clampToEdge)
        (sampler.minFilter, sampler.magFilter, sampler.mipFilter) = (.linear, .linear, .linear)
        sampler.maxAnisotropy = 8
        return .init(sampler)
    }()

    // MARK: Pictures

    private static func canvas(_ width: Int, _ height: Int, _ draw: (CGContext, CGColorSpace) -> Void) throws -> CGImage {
        guard let space = CGColorSpace(name: CGColorSpace.sRGB),
              let context = CGContext(data: nil, width: width, height: height, bitsPerComponent: 8, bytesPerRow: 0, space: space,
                                      bitmapInfo: CGImageAlphaInfo.premultipliedLast.rawValue) else { throw Broken.noPicture }
        draw(context, space)
        guard let image = context.makeImage() else { throw Broken.noPicture }
        return image
    }

    /// The Ring's studio, bands of light at each height, darker here and there round the room: a medal that turns catches them.
    private static func studio() throws -> CGImage {
        try canvas(1024, 512) { context, space in
            // From straight below to straight above.
            let bands: [(CGFloat, CGFloat, CGFloat, CGFloat)] = [
                (0, 0.77, 0.78, 0.80), (0.13, 0.60, 0.62, 0.65), (0.27, 0.24, 0.25, 0.29), (0.36, 0.04, 0.047, 0.067), (0.42, 0.03, 0.035, 0.05),
                (0.44, 1, 1, 1), (0.475, 0.93, 0.93, 0.96), (0.56, 0.56, 0.58, 0.62), (0.63, 0.08, 0.09, 0.11), (0.76, 0.43, 0.45, 0.49),
                (0.84, 0.96, 0.96, 0.97), (0.9, 0.42, 0.44, 0.47), (1, 0.06, 0.067, 0.086),
            ]
            if let gradient = CGGradient(colorsSpace: space, colors: bands.map { CGColor(srgbRed: $0.1, green: $0.2, blue: $0.3, alpha: 1) } as CFArray, locations: bands.map(\.0)) {
                context.drawLinearGradient(gradient, start: .zero, end: CGPoint(x: 0, y: 512), options: [])
            }
            let shade: [(CGFloat, CGFloat, CGFloat)] = [(0, 0, 0.72), (0.22, 0, 0.1), (0.36, 1, 0.16), (0.5, 0, 0.12), (0.68, 0, 0.55), (0.8, 0, 0.05), (1, 0, 0.72)]
            if let gradient = CGGradient(colorsSpace: space, colors: shade.map { CGColor(srgbRed: $0.1, green: $0.1, blue: $0.1, alpha: $0.2) } as CFArray, locations: shade.map(\.0)) {
                context.drawLinearGradient(gradient, start: .zero, end: CGPoint(x: 1024, y: 0), options: [])
            }
        }
    }
}
