import RealityKit
import SwiftUI
import simd

/// The Ring in polished chrome with its black clips (Ring/Ring.usdz, built by mobile/scripts/build-ring-usdz.mjs).
/// The code engraved inside runs for as long as the Ring is the player's: faintly while it sleeps, in full light once it
/// is awake, with the groove round its waist. When it connects, RingShow plays.
@MainActor
final class RingStage: ObservableObject, StageSet {
    let set = Entity()
    var loading: Task<Void, Never>?
    @Published private(set) var ready = false
    @Published private(set) var failed = false
    var asleep = false
    var calm = false
    var aspect: Float = 0.46
    /// The show is on: the page makes room for it.
    @Published private(set) var showing = false
    /// Someone looks at it from near: the words would be written on the metal.
    @Published private(set) var near = false
    /// Half of what the screen shows, from top to bottom, when nothing is near.
    private var tall: Float { max(1.25 / aspect, 1.6) }
    /// How lit it is, 0 to 1: the groove, and the code.
    private var glow: Float = 0, glowGoal: Float = 0
    private var ink: Float = 0, inkGoal: Float = 0
    /// Seconds since it woke with less motion asked for; negative when nothing happens.
    private var flash: Float = -1
    /// The clock of the show; negative when it is not on.
    private var clock: Float = -1
    private var painted = SIMD2<Float>(-1, -1)

    private let ring = Entity()
    private var lit: (line: ModelEntity, code: ModelEntity)?
    private var code: RingCode?
    private var sparks: RingSparks?
    private let inner = PointLight()
    let camera = PerspectiveCamera()
    private var seconds: Float = 0
    private var hand = RingHand(), dragged: CGSize?, pinching = false
    private let feel = RingFeel()

    /// The code goes twelve times round.
    private static let round: MaterialParameters.Texture.Sampler = {
        let sampler = MTLSamplerDescriptor()
        (sampler.sAddressMode, sampler.tAddressMode) = (.repeat, .clampToEdge)
        (sampler.minFilter, sampler.magFilter, sampler.mipFilter) = (.linear, .linear, .linear)
        sampler.maxAnisotropy = 8
        return .init(sampler)
    }()

    private static let green = SIMD3<Float>(0, 1, 0.255)

    enum Light { case off, asleep, awake }

    func light(_ light: Light) {
        glowGoal = light == .awake ? 1 : 0
        inkGoal = light == .awake ? 1 : light == .asleep ? 0.34 : 0
    }

    /// It has just connected. With less motion asked for: a burst of light and three soft notes, and nothing moves.
    func connect() {
        guard ready else { return }
        guard !calm else {
            flash = 0
            feel.play("RingWake")
            return
        }
        (clock, showing) = (0, true)
        feel.show()
    }

    /// The player has seen enough: straight to the way out, behind its white.
    func skip() {
        guard clock >= 0, clock < RingShow.out - 0.1 else { return }
        clock = RingShow.out
        feel.stop()
        feel.play("RingWake")
    }

    /// The page has gone.
    func leave() {
        asleep = true
        if clock >= 0 { feel.stop() }
        (clock, showing) = (-1, false)
        if dragged != nil || pinching { hand.unpinch() }
        (dragged, pinching) = (nil, false)
    }

    func build() async {
        do {
            let model = try await Entity(named: "Ring", in: .main)
            func part(_ name: String) throws -> ModelEntity {
                guard let found = model.findEntity(named: name) else { throw Broken.missing(name) }
                if let itself = found as? ModelEntity { return itself }
                guard let inside = found.children.first(where: { $0 is ModelEntity }) as? ModelEntity else { throw Broken.missing(name) }
                return inside
            }
            func paint(_ name: String, _ material: any RealityKit.Material) throws -> ModelEntity {
                let entity = try part(name)
                entity.model?.materials = [material]
                return entity
            }
            func metal(_ tone: CGFloat, _ rough: Float, _ metallic: Float) -> PhysicallyBasedMaterial {
                var material = PhysicallyBasedMaterial()
                material.baseColor = .init(tint: UIColor(white: tone, alpha: 1))
                material.roughness = .init(floatLiteral: rough)
                material.metallic = .init(floatLiteral: metallic)
                return material
            }
            _ = try paint("Body", metal(0.93, 0.045, 1))
            _ = try paint("Clips", metal(0.03, 0.34, 0))
            var satin = metal(0.42, 0.36, 1)
            let mask = try await TextureResource(named: "RingLogo", in: .main, options: .init(semantic: .color))
            satin.blending = .transparent(opacity: .init(scale: 1, texture: .init(mask)))
            satin.normal = .init(texture: .init(try await TextureResource(named: "RingLogoNormal", in: .main, options: .init(semantic: .normal))))
            _ = try paint("Logo", satin)
            _ = try paint("Wall", metal(0.05, 0.62, 0))
            let code = try RingCode()
            self.code = code
            lit = (try paint("Light", UnlitMaterial(color: .black)), try paint("Code", UnlitMaterial(color: .black)))

            ring.addChild(model)
            inner.light.color = UIColor(red: 0.1, green: 1, blue: 0.4, alpha: 1)
            inner.light.attenuationRadius = 3
            ring.addChild(inner)
            set.addChild(ring)
            let sparks = try await RingSparks(code: code.texture)
            set.addChild(sparks.set)
            ring.addChild(sparks.tunnel)
            self.sparks = sparks
            let sky = Entity()
            sky.components.set(ImageBasedLightComponent(source: .single(try await EnvironmentResource(equirectangular: Self.studio(), withName: "ring-studio")), intensityExponent: 0.6))
            set.addChild(sky)
            receive(ring, sky)
            camera.camera.fieldOfViewInDegrees = 22
            camera.camera.fieldOfViewOrientation = .vertical
            step(0.016)
            ready = true
        } catch {
            failed = true
            NSLog("[ring] could not load: %@", String(describing: error))
        }
    }

    private enum Broken: Error { case missing(String), noPicture }

    private func receive(_ entity: Entity, _ sky: Entity) {
        entity.components.set(ImageBasedLightReceiverComponent(imageBasedLight: sky))
        for child in entity.children { receive(child, sky) }
    }

    func step(_ delta: Float) {
        guard !asleep else { return }
        // A slow frame must not skip the burst.
        let dt = min(delta, 0.05)
        seconds += dt
        glow += (glowGoal - glow) * (1 - exp(-2.4 * dt))
        ink += (inkGoal - ink) * (1 - exp(-2.4 * dt))
        #if DEBUG
        // Development: `-ringAt 0.7,3.2` at launch holds the show at those seconds, one after the other, and keeps a
        // picture of each in the app's Documents.
        if let at = Self.stops.first {
            clock = at
            held += 1
            if held == 24 {
                StageView.photo { image in
                    try? image?.pngData()?.write(to: .documentsDirectory.appending(path: "ring-\(at).png"))
                    Self.stops.removeFirst()
                    self.held = 0
                    if Self.stops.isEmpty { self.clock = -1; print("[ring] pictures done") }
                }
            }
        }
        #endif
        let on = clock >= 0
        let show = RingShow.at(clock)

        // Where it stands, breathing a little; then what the hand made of it.
        if on { hand.back(dt, 7) } else { hand.step(dt) }
        let notch = Int(hand.travel / RingHand.notch)
        quiet -= dt
        if notch != notches, quiet <= 0 {
            // Fainter as its swing dies.
            feel.click(hand.held ? 0.8 : min(0.8, 0.15 + simd_length(hand.swing) / 9))
            (notches, quiet) = (notch, 0.045)
        }
        let sway: Float = calm || on || hand.held ? 0 : 1
        calmed += (sway - calmed) * (1 - exp(-3 * dt))
        let breath = simd_quatf(angle: sin(seconds * 0.55) * 0.035 * calmed, axis: [1, 0, 0]) * show.turn * simd_quatf(angle: sin(seconds * 0.4) * 0.16 * calmed, axis: [0, 1, 0])
        ring.orientation = hand.turn * breath
        ring.position.y = sin(seconds * 0.8) * 0.018 * calmed
        ring.scale = SIMD3(repeating: show.scale)

        if on {
            shine(show.light, show.light)
            code?.step(dt, speed: show.pace)
        } else {
            let pulse: Float = calm ? 0.8 : 0.8 + 0.12 * sin(seconds * 1.7)
            var burst: Float = 0
            if flash >= 0 {
                flash += dt
                burst = 3.2 * min(1, flash / 0.12) * exp(-2.6 * max(0, flash - 0.12))
                if flash > 5 { flash = -1 }
            }
            shine(glow * pulse + burst, ink * pulse + burst)
            // It dreams while it sleeps.
            code?.step(dt, speed: ink < 0.02 ? 0 : ink * (calm ? 0.3 : 1))
        }

        // The whole Ring, whatever the shape of the screen; the show takes the camera nearer, and through it.
        let away = tall / tan(Float(22) * .pi / 360)
        if !on { hand.watch(dt, stands: ring.orientation, wide: tall * aspect / hand.zoom) }
        if hand.zoom > 1.4, !near { near = true } else if hand.zoom < 1.25, near { near = false }
        let still = simd_clamp((show.far - 0.05) / 0.5, 0, 1)
        var eye = SIMD3<Float>(hand.aim.x, hand.aim.y - 0.12 * still, away * show.far / hand.zoom - show.past)
        let t = seconds * 60
        eye += SIMD3(sin(t * 0.9) + sin(t * 1.7), sin(t * 1.3) + sin(t * 2.1), 0) * 0.5 * show.shake
        camera.camera.fieldOfViewInDegrees = show.lens
        camera.look(at: eye - [0, 0, 1], from: eye, relativeTo: nil)
        sparks?.step(clock, show, camera: eye)

        if on {
            clock += dt
            if showing, clock > RingShow.words { showing = false }
            if clock >= RingShow.end { clock = -1 }
        }
    }

    /// The last notch that clicked, and how long before the next one may.
    private var notches = 0, quiet: Float = 0
    /// How much of its breathing is left while it is held.
    private var calmed: Float = 0
    #if DEBUG
    private static var stops = (UserDefaults.standard.string(forKey: "ringAt") ?? "").split(separator: ",").compactMap { Float($0) }
    private var held = 0
    #endif

    private func shine(_ level: Float, _ text: Float) {
        guard let lit, simd_reduce_max(simd_abs(SIMD2(level, text) - painted)) > 0.004 else { return }
        painted = [level, text]
        // The light runs out of green before it runs out of strength: past 1 it turns white.
        func over(_ x: Float) -> Float { max(0, x - 1) * 0.28 }
        let c = simd_min(Self.green * min(1, level) + over(level), SIMD3(repeating: 1))
        let color = UIColor(red: CGFloat(c.x), green: CGFloat(c.y), blue: CGFloat(c.z), alpha: 1)
        lit.line.model?.materials = [UnlitMaterial(color: color)]
        lit.line.isEnabled = level > 0.02
        inner.light.intensity = 9000 * max(level, text * 0.7)
        if let code {
            var engraved = UnlitMaterial()
            let on = min(1, text), base = SIMD3<Float>(0.16, 0.17, 0.2)
            let tone = simd_min(base * (1 - on) + SIMD3(0.35, 1, 0.5) * on + over(text), SIMD3(repeating: 1))
            engraved.color = .init(tint: UIColor(red: CGFloat(tone.x), green: CGFloat(tone.y), blue: CGFloat(tone.z), alpha: 1))
            engraved.blending = .transparent(opacity: .init(scale: 1, texture: .init(code.texture, sampler: Self.round)))
            lit.code.model?.materials = [engraved]
        }
    }

    /// Any way at all under one finger, nearer under two.
    func touch() -> some Gesture { drag().simultaneously(with: pinch()) }

    private func drag() -> some Gesture {
        DragGesture(minimumDistance: 4)
            .onChanged { [weak self] value in
                guard let self, clock < 0 else { return }
                // Where a finger stands when the other lands or leaves is no movement.
                if let from = dragged, !pinching {
                    hand.drag(Float(value.translation.width - from.width), Float(value.translation.height - from.height))
                }
                dragged = value.translation
            }
            .onEnded { [weak self] value in
                guard let self, dragged != nil else { return }
                dragged = nil
                if !pinching { hand.release(Float(value.velocity.width), Float(value.velocity.height)) }
            }
    }

    private func pinch() -> some Gesture {
        MagnifyGesture(minimumScaleDelta: 0.01)
            .onChanged { [weak self] value in
                guard let self, clock < 0 else { return }
                let before = hand.stretched
                pinching = true
                let at = SIMD2(Float(value.startAnchor.x) - 0.5, 0.5 - Float(value.startAnchor.y)) * 2
                hand.pinch(Float(value.magnification), at: SIMD2(at.x * aspect, at.y) * tall)
                // It has come to the end of its run.
                if hand.stretched, !before { feel.click(0.6) }
            }
            .onEnded { [weak self] _ in
                guard let self, pinching else { return }
                (pinching, dragged) = (false, nil)
                hand.unpinch()
            }
    }

    /// Light from all round at each height: on the chrome it makes bands that run along the Ring, without a blotch.
    private static func studio() throws -> CGImage {
        let size = (w: 512, h: 512)
        guard let space = CGColorSpace(name: CGColorSpace.sRGB),
              let context = CGContext(data: nil, width: size.w, height: size.h, bitsPerComponent: 8, bytesPerRow: 0, space: space,
                                      bitmapInfo: CGImageAlphaInfo.premultipliedLast.rawValue) else { throw Broken.noPicture }
        let bands: [(CGFloat, CGFloat, CGFloat, CGFloat)] = [
            // From straight below to straight above. What the front shows, from its foot to its top edge, runs from 0.05 to 0.6.
            (0, 0.80, 0.81, 0.84), (0.13, 0.70, 0.71, 0.75), (0.23, 0.60, 0.62, 0.67), (0.31, 0.30, 0.32, 0.39),
            (0.375, 0.05, 0.055, 0.08), (0.395, 0.04, 0.045, 0.07), (0.405, 1, 1, 1), (0.45, 0.93, 0.94, 0.97), (0.60, 0.66, 0.68, 0.74),
            (0.66, 0.10, 0.11, 0.15), (0.78, 0.55, 0.57, 0.63), (0.88, 0.10, 0.11, 0.15), (1, 0.04, 0.045, 0.07),
        ]
        let colors = bands.map { CGColor(srgbRed: $0.1, green: $0.2, blue: $0.3, alpha: 1) }
        guard let gradient = CGGradient(colorsSpace: space, colors: colors as CFArray, locations: bands.map(\.0)) else { throw Broken.noPicture }
        context.drawLinearGradient(gradient, start: .zero, end: CGPoint(x: 0, y: size.h), options: [])
        guard let image = context.makeImage() else { throw Broken.noPicture }
        return image
    }
}
