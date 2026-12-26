import AVFoundation
import RealityKit
import SwiftUI
import simd

/// The Ring in polished chrome with its black clips (Ring/Ring.usdz, built by mobile/scripts/build-ring-usdz.mjs).
/// Awake, the groove round its waist is lit and the code engraved inside runs.
@MainActor
final class RingStage: ObservableObject {
    @Published private(set) var ready = false
    @Published private(set) var failed = false
    var asleep = false
    var calm = false
    var aspect: Float = 0.46
    /// How lit it is: 0 asleep, 1 awake.
    private var glow: Float = 0, glowGoal: Float = 0
    /// Seconds since it woke; negative when nothing happens.
    private var flash: Float = -1
    private var painted: Float = -1

    private let ring = Entity()
    private var lit: (line: ModelEntity, code: ModelEntity)?
    private var code: RingCode?
    /// How close the camera is to the code inside, 0 to 1.
    private var peek: Float = 0
    private let inner = PointLight()
    private let camera = PerspectiveCamera()
    private var updates: EventSubscription?
    private var seconds: Float = 0
    private var spin: Float = 0, speed: Float = 0, tilt: Float = 0
    private var dragging = false, dragged: CGSize = .zero
    private var player: AVAudioPlayer?

    /// The code goes twelve times round.
    private static let round: MaterialParameters.Texture.Sampler = {
        let sampler = MTLSamplerDescriptor()
        (sampler.sAddressMode, sampler.tAddressMode) = (.repeat, .clampToEdge)
        (sampler.minFilter, sampler.magFilter, sampler.mipFilter) = (.linear, .linear, .linear)
        sampler.maxAnisotropy = 8
        return .init(sampler)
    }()

    private static let green = SIMD3<Float>(0, 1, 0.255)

    func light(_ on: Bool) { glowGoal = on ? 1 : 0 }

    /// The moment it wakes: a burst of light, half a turn and three soft notes. Silent when the phone is.
    func wake() {
        glowGoal = 1
        flash = 0
        if !calm { speed += 7 }
        guard let url = Bundle.main.url(forResource: "RingWake", withExtension: "m4a") else { return }
        try? AVAudioSession.sharedInstance().setCategory(.ambient)
        player = try? AVAudioPlayer(contentsOf: url)
        player?.play()
    }

    func build(in content: RealityViewCameraContent) async {
        guard lit == nil else { return }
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
            code = try RingCode()
            lit = (try paint("Light", UnlitMaterial(color: .black)), try paint("Code", UnlitMaterial(color: .black)))

            let content = content
            ring.addChild(model)
            inner.light.color = UIColor(red: 0.1, green: 1, blue: 0.4, alpha: 1)
            inner.light.attenuationRadius = 3
            ring.addChild(inner)
            content.add(ring)
            let sky = Entity()
            sky.components.set(ImageBasedLightComponent(source: .single(try await EnvironmentResource(equirectangular: Self.studio(), withName: "ring-studio")), intensityExponent: 0.6))
            content.add(sky)
            receive(ring, sky)
            camera.camera.fieldOfViewInDegrees = 22
            camera.camera.fieldOfViewOrientation = .vertical
            content.add(camera)
            step(0.016)
            updates = content.subscribe(to: SceneEvents.Update.self) { [weak self] event in self?.step(Float(event.deltaTime)) }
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

    private func step(_ dt: Float) {
        guard !asleep else { return }
        seconds += dt
        if !dragging {
            spin += speed * dt
            speed *= exp(-2.2 * dt)
            // Left alone, it comes back with its logo in front.
            if abs(speed) < 0.6 {
                let home = (spin / (2 * .pi)).rounded() * 2 * .pi
                spin += (home - spin) * (1 - exp(-1.6 * dt))
            }
            tilt *= exp(-1.6 * dt)
        }
        let sway: Float = calm || dragging ? 0 : 1
        ring.orientation = simd_quatf(angle: 0.44 + tilt + sin(seconds * 0.55) * 0.035 * sway, axis: [1, 0, 0])
            * simd_quatf(angle: spin + sin(seconds * 0.4) * 0.16 * sway, axis: [0, 1, 0])
        ring.position.y = sin(seconds * 0.8) * 0.018 * sway

        glow += (glowGoal - glow) * (1 - exp(-2.4 * dt))
        var level = glow * (calm ? 0.8 : 0.8 + 0.12 * sin(seconds * 1.7))
        if flash >= 0 {
            flash += dt
            level += 3.2 * min(1, flash / 0.12) * exp(-2.6 * max(0, flash - 0.12))
            if flash > 5 { flash = -1 }
        }
        shine(level)
        // The code inside comes alive with it: a rush as it wakes, then the Hub's own pace. It is still while it sleeps.
        let rush = flash >= 0 ? 2.2 * exp(-1.1 * flash) : 0
        code?.step(dt, speed: calm ? 0 : glow < 0.02 ? 0 : glow * (1 + rush))
        let near: Float = flash >= 0 && flash < 3.2 && !calm && !dragging ? 1 : 0
        peek += (near - peek) * (1 - exp(-(near > peek ? 2.6 : 1.5) * dt))

        // The whole Ring, whatever the shape of the screen.
        let half = tan(Float(22) * .pi / 360)
        let away = max(1.25 / aspect, 1.6) / half * (1 - 0.42 * peek)
        let height = -0.12 + 0.3 * peek
        camera.look(at: [0, height, 0], from: [0, height, away], relativeTo: nil)
    }

    private func shine(_ level: Float) {
        guard let lit, abs(level - painted) > 0.004 else { return }
        painted = level
        // The light runs out of green before it runs out of strength: past 1 it turns white.
        let over = max(0, level - 1) * 0.28
        let c = simd_min(Self.green * min(1, level) + over, SIMD3(repeating: 1))
        let color = UIColor(red: CGFloat(c.x), green: CGFloat(c.y), blue: CGFloat(c.z), alpha: 1)
        lit.line.model?.materials = [UnlitMaterial(color: color)]
        lit.line.isEnabled = level > 0.02
        inner.light.intensity = 9000 * level
        if let code {
            var engraved = UnlitMaterial()
            let on = min(1, level), base = SIMD3<Float>(0.16, 0.17, 0.2)
            let tone = simd_min(base * (1 - on) + SIMD3(0.35, 1, 0.5) * on + over, SIMD3(repeating: 1))
            engraved.color = .init(tint: UIColor(red: CGFloat(tone.x), green: CGFloat(tone.y), blue: CGFloat(tone.z), alpha: 1))
            engraved.blending = .transparent(opacity: .init(scale: 1, texture: .init(code.texture, sampler: Self.round)))
            lit.code.model?.materials = [engraved]
        }
    }

    func drag() -> some Gesture {
        DragGesture(minimumDistance: 4)
            .onChanged { [weak self] value in
                guard let self else { return }
                if !self.dragging { (self.dragging, self.dragged, self.speed) = (true, .zero, 0) }
                self.spin += Float(value.translation.width - self.dragged.width) * 0.011
                self.tilt = min(0.55, max(-0.38, self.tilt + Float(value.translation.height - self.dragged.height) * 0.005))
                self.dragged = value.translation
            }
            .onEnded { [weak self] value in
                self?.dragging = false
                self?.speed = min(9, max(-9, Float(value.velocity.width) * 0.011))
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
