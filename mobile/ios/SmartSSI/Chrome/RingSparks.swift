import RealityKit
import UIKit
import simd

/// All that is round the Ring while it connects: the loose glyphs, the waves of light, the glow, the tunnel of code and
/// the white. RingShow says where everything is; nothing is made or thrown away while it plays.
@MainActor
final class RingSparks {
    let set = Entity()
    /// Goes on the Ring itself, and turns with it.
    let tunnel = Entity()

    private struct Point { var position: SIMD3<Float>, uv: SIMD2<Float> }
    private static let across = 9, down = 12, bands = 9
    /// The strip of code inside the Ring, one height of it: the tunnel repeats it.
    private static let strip: Float = 1.48 * 0.25, long = 4 * strip

    private let mesh: LowLevelMesh
    private let cloud = Entity(), glow = Entity(), white = Entity(), leaning = Entity()
    private var waves: [Entity] = []

    init(code: TextureResource) async throws {
        var plan = LowLevelMesh.Descriptor()
        plan.vertexCapacity = RingShow.glyphs * 4
        plan.indexCapacity = RingShow.glyphs * 6
        plan.indexType = .uint32
        plan.vertexAttributes = [
            .init(semantic: .position, format: .float3, offset: MemoryLayout<Point>.offset(of: \.position)!),
            .init(semantic: .uv0, format: .float2, offset: MemoryLayout<Point>.offset(of: \.uv)!),
        ]
        plan.vertexLayouts = [.init(bufferIndex: 0, bufferStride: MemoryLayout<Point>.stride)]
        mesh = try LowLevelMesh(descriptor: plan)
        mesh.replaceUnsafeMutableIndices { raw in
            let index = raw.bindMemory(to: UInt32.self)
            for i in 0..<RingShow.glyphs {
                for (k, corner) in [0, 1, 2, 0, 2, 3].enumerated() { index[i * 6 + k] = UInt32(i * 4 + corner) }
            }
        }
        mesh.parts.replaceAll([.init(indexOffset: 0, indexCount: RingShow.glyphs * 6, topology: .triangle, materialIndex: 0,
                                     bounds: BoundingBox(min: [-16, -16, -16], max: [16, 16, 16]))])
        fill(-1)

        // Covering, not adding: the app's 3D picture has a clear background, and light added to nothing does not show.
        // The mask is read in its red, so it is drawn in greys; the colour comes from the tint or from a picture of its own.
        func lit(_ mask: CGImage, _ name: String, _ color: UnlitMaterial.BaseColor) async throws -> UnlitMaterial {
            var material = UnlitMaterial()
            material.color = color
            material.blending = .transparent(opacity: .init(scale: 1, texture: .init(try await TextureResource(image: mask, withName: name, options: .init(semantic: .raw)))))
            material.faceCulling = .none
            material.writesDepth = false
            return material
        }
        let tones = try await TextureResource(image: Self.tones(), withName: "ring-tones", options: .init(semantic: .color))
        cloud.components.set(ModelComponent(mesh: try await MeshResource(from: mesh), materials: [try await lit(Self.sheet(), "ring-glyphs", .init(tint: .white, texture: .init(tones)))]))
        set.addChild(cloud)

        let square = MeshResource.generatePlane(width: 2, height: 2), flat = MeshResource.generatePlane(width: 2, depth: 2)
        let halo = try await lit(Self.round([(0, 0.62), (0.25, 0.34), (0.55, 0.1), (1, 0)]), "ring-glow", .init(tint: UIColor(red: 0.05, green: 1, blue: 0.36, alpha: 1)))
        glow.components.set(ModelComponent(mesh: square, materials: [halo]))
        glow.position = [0, 0, -1.6]
        glow.scale = [4.6, 4.6, 1]
        set.addChild(glow)
        let wave = try await lit(Self.round([(0, 0), (0.7, 0), (0.9, 0.22), (0.965, 1), (0.985, 0.5), (1, 0)]), "ring-wave", .init(tint: UIColor(red: 0.45, green: 1, blue: 0.65, alpha: 1)))
        leaning.orientation = simd_quatf(angle: RingShow.rest, axis: [1, 0, 0])
        set.addChild(leaning)
        for i in 0..<3 {
            let entity = Entity()
            entity.components.set(ModelComponent(mesh: i == 1 ? square : flat, materials: [wave]))
            (i == 1 ? set : leaning).addChild(entity)
            waves.append(entity)
        }
        var blank = UnlitMaterial(color: UIColor(red: 0.9, green: 1, blue: 0.94, alpha: 1))
        blank.blending = .transparent(opacity: .init(floatLiteral: 1))
        blank.writesDepth = false
        white.components.set(ModelComponent(mesh: .generatePlane(width: 40, height: 40), materials: [blank]))
        set.addChild(white)

        // Darker and darker down the tunnel.
        let sampler = MTLSamplerDescriptor()
        (sampler.sAddressMode, sampler.tAddressMode) = (.repeat, .repeat)
        (sampler.minFilter, sampler.magFilter, sampler.mipFilter) = (.linear, .linear, .linear)
        sampler.maxAnisotropy = 8
        let tube = try Self.tube()
        for i in 0..<Self.bands {
            let near = pow(1 - Float(i) / Float(Self.bands), 1.5)
            var material = UnlitMaterial()
            material.color = .init(tint: UIColor(red: CGFloat(0.42 * near), green: CGFloat(near), blue: CGFloat(0.55 * near), alpha: 1))
            material.blending = .transparent(opacity: .init(scale: 1, texture: .init(code, sampler: .init(sampler))))
            material.faceCulling = .none
            let entity = Entity()
            entity.components.set(ModelComponent(mesh: tube, materials: [material]))
            entity.position.y = -0.25 - (Float(i) + 0.5) * Self.long
            tunnel.addChild(entity)
        }
        tunnel.isEnabled = false
        set.isEnabled = false
    }

    private enum Broken: Error { case noPicture }

    /// `t` is the show's own clock, negative when nothing plays; `camera` is where the player's eye is.
    func step(_ t: Float, _ now: RingShow.Frame, camera: SIMD3<Float>) {
        let on = t >= 0 && t < RingShow.end
        if set.isEnabled != on { set.isEnabled = on }
        let through = on && now.tunnel > 0.001
        if tunnel.isEnabled != through { tunnel.isEnabled = through }
        guard on else { return }
        fill(t)
        fade(glow, now.glow)
        fade(white, now.white)
        white.position = camera + [0, 0, -0.4]
        for (i, wave) in waves.enumerated() {
            let (size, strength) = RingShow.wave(i, t)
            fade(wave, strength)
            wave.scale = SIMD3(repeating: size)
        }
        if through {
            fade(tunnel, now.tunnel)
            // The code repeats: sliding by one height of it, for ever, looks like going on.
            tunnel.position.y = ((t - RingShow.dive) * 5.2).truncatingRemainder(dividingBy: Self.strip)
        }
    }

    private func fade(_ entity: Entity, _ level: Float) {
        let on = level > 0.003
        if entity !== tunnel, entity.isEnabled != on { entity.isEnabled = on }
        if on { entity.components.set(OpacityComponent(opacity: min(1, level))) }
    }

    private func fill(_ t: Float) {
        mesh.replaceUnsafeMutableBytes(bufferIndex: 0) { raw in
            let points = raw.bindMemory(to: Point.self)
            let wide = 1 / Float(Self.across), tall = 1 / Float(Self.down)
            for i in 0..<RingShow.glyphs {
                let spark = RingShow.spark(i, t), cell = spark.shade * 36 + spark.glyph, half = spark.size / 2
                let u = Float(cell % Self.across) * wide, v = 1 - Float(cell / Self.across) * tall
                points[i * 4] = Point(position: spark.at + [-half, -half, 0], uv: [u, v - tall])
                points[i * 4 + 1] = Point(position: spark.at + [half, -half, 0], uv: [u + wide, v - tall])
                points[i * 4 + 2] = Point(position: spark.at + [half, half, 0], uv: [u + wide, v])
                points[i * 4 + 3] = Point(position: spark.at + [-half, half, 0], uv: [u, v])
            }
        }
    }

    /// Nearly white, green, and a deeper green.
    private static func tones() throws -> CGImage {
        try draw(4, 3) { context in
            for (i, tone) in [UIColor(red: 0.85, green: 1, blue: 0.9, alpha: 1), UIColor(red: 0.1, green: 1, blue: 0.36, alpha: 1), UIColor(red: 0, green: 0.66, blue: 0.22, alpha: 1)].enumerated() {
                context.setFillColor(tone.cgColor)
                context.fill(CGRect(x: 0, y: i, width: 4, height: 1))
            }
        }
    }

    /// Letters and digits, once for each tone.
    private static func sheet() throws -> CGImage {
        let px = 72
        return try draw(across * px, down * px) { _ in
            let font = UIFont(name: "Menlo-Bold", size: 54) ?? .monospacedSystemFont(ofSize: 54, weight: .bold)
            for shade in 0..<3 {
                for (i, glyph) in "ABCDEFGHIJKLMNOPQRSTUVWXYZ0123456789".enumerated() {
                    let cell = shade * 36 + i, text = NSAttributedString(string: String(glyph), attributes: [.font: font, .foregroundColor: UIColor.white])
                    let size = text.size()
                    text.draw(at: CGPoint(x: (CGFloat(cell % across) + 0.5) * CGFloat(px) - size.width / 2, y: (CGFloat(cell / across) + 0.5) * CGFloat(px) - size.height / 2))
                }
            }
        }
    }

    /// Light that changes from the middle to the edge.
    private static func round(_ stops: [(at: CGFloat, light: CGFloat)]) throws -> CGImage {
        try draw(1024, 1024) { context in
            let colors = stops.map { UIColor(white: $0.light, alpha: 1).cgColor }
            guard let gradient = CGGradient(colorsSpace: CGColorSpace(name: CGColorSpace.sRGB), colors: colors as CFArray, locations: stops.map(\.at)) else { return }
            context.drawRadialGradient(gradient, startCenter: .init(x: 512, y: 512), startRadius: 0, endCenter: .init(x: 512, y: 512), endRadius: 510, options: [])
        }
    }

    private static func draw(_ width: Int, _ height: Int, _ paint: (CGContext) -> Void) throws -> CGImage {
        let format = UIGraphicsImageRendererFormat()
        (format.scale, format.opaque, format.preferredRange) = (1, true, .standard)
        let image = UIGraphicsImageRenderer(size: .init(width: width, height: height), format: format).image { context in
            UIColor.black.setFill()
            context.fill(.init(x: 0, y: 0, width: width, height: height))
            paint(context.cgContext)
        }
        guard let picture = image.cgImage else { throw Broken.noPicture }
        return picture
    }

    /// A length of tunnel, read from within like the wall of the Ring.
    private static func tube() throws -> MeshResource {
        let around = 96, half = long / 2
        var points: [SIMD3<Float>] = [], uvs: [SIMD2<Float>] = [], index: [UInt32] = []
        for j in 0...1 { for i in 0...around {
            let a = -Float(i) / Float(around) * 2 * .pi
            points.append([cos(a) * 0.86, (Float(j) * 2 - 1) * half, -sin(a) * 0.86])
            uvs.append([Float(i) / Float(around) * 12, Float(j) * 4])
        } }
        let row = UInt32(around + 1)
        for i in 0..<UInt32(around) { index += [i, i + 1, i + row, i + 1, i + row + 1, i + row] }
        var plan = MeshDescriptor(name: "tunnel")
        plan.positions = .init(points)
        plan.textureCoordinates = .init(uvs)
        plan.primitives = .triangles(index)
        return try MeshResource.generate(from: [plan])
    }
}
