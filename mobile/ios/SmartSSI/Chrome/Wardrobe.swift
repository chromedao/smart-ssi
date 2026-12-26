import RealityKit
import UIKit

/// Linear colour, as the Hub computes with.
struct Tone: Equatable {
    var rgb: SIMD3<Float>

    init(_ rgb: SIMD3<Float>) { self.rgb = rgb }

    /// "#rrggbb", as the Hub writes it.
    init(hex: String) {
        let value = UInt32(hex.dropFirst(), radix: 16) ?? 0x3a3c42
        func channel(_ shift: UInt32) -> Float {
            let c = Float((value >> shift) & 255) / 255
            return c <= 0.04045 ? c / 12.92 : pow((c + 0.055) / 1.055, 2.4)
        }
        rgb = [channel(16), channel(8), channel(0)]
    }

    var color: UIColor {
        func channel(_ v: Float) -> CGFloat {
            let c = min(1, max(0, v))
            return CGFloat(c <= 0.0031308 ? c * 12.92 : 1.055 * pow(c, 1 / 2.4) - 0.055)
        }
        return UIColor(red: channel(rgb.x), green: channel(rgb.y), blue: channel(rgb.z), alpha: 1)
    }

    var hsl: SIMD3<Float> {
        let high = rgb.max(), low = rgb.min(), l = (high + low) / 2, d = high - low
        guard d > 0 else { return [0, 0, l] }
        let s = l <= 0.5 ? d / (high + low) : d / (2 - high - low)
        let h = high == rgb.x ? (rgb.y - rgb.z) / d + (rgb.y < rgb.z ? 6 : 0) : high == rgb.y ? (rgb.z - rgb.x) / d + 2 : (rgb.x - rgb.y) / d + 4
        return [h / 6, s, l]
    }

    init(h: Float, s: Float, l: Float) {
        let q = l <= 0.5 ? l * (1 + s) : l + s - l * s, p = 2 * l - q
        func channel(_ turn: Float) -> Float {
            let t = turn < 0 ? turn + 1 : turn > 1 ? turn - 1 : turn
            if t < 1 / 6 { return p + (q - p) * 6 * t }
            if t < 1 / 2 { return q }
            if t < 2 / 3 { return p + (q - p) * 6 * (2 / 3 - t) }
            return p
        }
        rgb = [channel(h + 1 / 3), channel(h), channel(h - 1 / 3)]
    }

    /// Same light, in the hue of a single-colour Chrome.
    func repainted(_ mono: Tone?) -> Tone {
        guard let mono else { return self }
        return Tone(h: mono.hsl.x, s: mono.hsl.y, l: hsl.z)
    }
}

/// The Hub's head accessories (Traits, built by mobile/scripts/build-traits-usdz.py) and the materials of a
/// dressed Chrome, painted like the Hub's lib/world/head-wear.ts and skins.ts.
@MainActor
enum Wardrobe {
    private struct Paint: Decodable {
        var color: [Float], alpha: Float, metal: Float, rough: Float, glow: [Float], power: Float
        var shaded: Bool?
    }
    enum Broken: Error { case noShaders, noPicture }

    private static let book: [String: [String: Paint]] = {
        guard let url = Bundle.main.url(forResource: "materials", withExtension: "json"), let data = try? Data(contentsOf: url),
              let book = try? JSONDecoder().decode([String: [String: Paint]].self, from: data) else {
            NSLog("[chrome] the accessories have no paint")
            return [:]
        }
        return book
    }()

    private static var graphs: [String: ShaderGraphMaterial] = [:]

    /// One of the node graphs of Dress.usda (built by mobile/scripts/build-dress-usda.py), compiled once.
    private static func graph(_ name: String) async throws -> ShaderGraphMaterial {
        if let known = graphs[name] { return known }
        guard let url = Bundle.main.url(forResource: "Dress", withExtension: "usda") else { throw Broken.noShaders }
        var made = try await ShaderGraphMaterial(named: "/Root/\(name)", from: Data(contentsOf: url))
        made.faceCulling = .none
        graphs[name] = made
        return made
    }

    /// Compiles the graphs ahead, while the body loads.
    static func warm() async {
        for name in ["Skin", "Hair"] { _ = try? await graph(name) }
    }

    /// The rest of the graphs, when the player starts trying things on.
    static func open() async {
        for name in ["Wear", "Glass"] { _ = try? await graph(name) }
        _ = try? await Strands.shared()
    }

    /// The last few accessories read, unpainted: another colour of the same one is there at once.
    private static var shapes: [(model: String, entity: Entity)] = []

    private static func shape(_ model: String) async throws -> Entity {
        if let at = shapes.firstIndex(where: { $0.model == model }) {
            let known = shapes.remove(at: at)
            shapes.append(known)
            return known.entity.clone(recursive: true)
        }
        let read = try await Entity(named: model, in: .main)
        shapes.removeAll { $0.model == model }
        shapes.append((model, read))
        if shapes.count > 6 { shapes.removeFirst() }
        return read.clone(recursive: true)
    }

    private static func plain(_ color: UIColor) async throws -> TextureResource {
        let image = UIGraphicsImageRenderer(size: CGSize(width: 4, height: 4)).image { c in
            color.setFill()
            c.fill(CGRect(x: 0, y: 0, width: 4, height: 4))
        }
        guard let picture = image.cgImage else { throw Broken.noPicture }
        return try await TextureResource(image: picture, options: .init(semantic: .color))
    }

    /// The body in a Chrome's colours; `mask` draws the circuits.
    static func skin(_ look: Look, mask: TextureResource?) async throws -> ShaderGraphMaterial {
        var material = try await graph("Skin")
        try material.setParameter(name: "outfit", value: .simd3Float(Tone(hex: look.outfit).rgb))
        try material.setParameter(name: "bare", value: .simd3Float(Tone(hex: look.skin).rgb))
        try material.setParameter(name: "accent", value: .simd3Float(mask == nil ? .zero : Tone(hex: look.accent).rgb))
        let drawn: TextureResource
        if let mask { drawn = mask } else { drawn = try await plain(.black) }
        try material.setParameter(name: "mask", value: .textureResource(drawn))
        return material
    }

    /// One accessory, painted. Nil for one this version of the app does not have.
    static func piece(_ piece: Look.Piece) async throws -> Entity? {
        guard let paints = book[piece.model] else {
            NSLog("[chrome] no accessory %@ in this version", piece.model)
            return nil
        }
        #if DEBUG
        let start = Date()
        defer { if UserDefaults.standard.string(forKey: "fit") != nil { NSLog("[chrome] %@ in %.0f ms", piece.model, -start.timeIntervalSinceNow * 1000) } }
        #endif
        let entity = try await shape(piece.model)
        try await paint(entity, piece, paints)
        return entity
    }

    private static func paint(_ entity: Entity, _ piece: Look.Piece, _ paints: [String: Paint], under parent: String = "") async throws {
        let name = paints[entity.name] == nil ? parent : entity.name
        if var model = entity.components[ModelComponent.self] {
            var painted: [Material] = []
            for source in model.materials {
                let own = source as? PhysicallyBasedMaterial
                guard let own, let paint = paints[name] else {
                    NSLog("[chrome] %@: unknown paint %@", piece.model, entity.name)
                    painted.append(source)
                    continue
                }
                painted.append(try await material(own, name, paint, piece))
            }
            model.materials = painted
            entity.components.set(model)
        }
        for child in entity.children { try await paint(child, piece, paints, under: name) }
    }

    private static func material(_ source: PhysicallyBasedMaterial, _ name: String, _ paint: Paint, _ piece: Look.Piece) async throws -> Material {
        let tinted = name.hasPrefix("Tint")
        let mono = piece.mono.map(Tone.init(hex:))
        let color = (tinted ? Tone(hex: piece.tint) : Tone([paint.color[0], paint.color[1], paint.color[2]])).repainted(mono)
        var glow = Tone([paint.glow[0], paint.glow[1], paint.glow[2]])
        let lit = glow.rgb.max() > 0
        if lit {
            if tinted {
                // Light keeps its hue: a pale tint at neon strength would burn out to white.
                let hsl = Tone(hex: piece.tint).hsl
                glow = Tone(h: hsl.x, s: min(1, hsl.y * 1.4), l: min(0.5, hsl.z))
            }
            glow = glow.repainted(mono)
        }

        if name.hasPrefix("Tint_Hair") {
            var hair = try await graph("Hair")
            let strands = try await Strands.shared()
            try hair.setParameter(name: "tint", value: .simd3Float(color.rgb))
            try hair.setParameter(name: "strands", value: .textureResource(strands.shade))
            try hair.setParameter(name: "relief", value: .textureResource(strands.relief))
            return hair
        }
        if paint.shaded == true || source.emissiveColor.texture != nil {
            var wear = try await graph(paint.alpha < 1 ? "Glass" : "Wear")
            let white = try await self.plain(.white)
            try wear.setParameter(name: "tint", value: .simd3Float(color.rgb))
            try wear.setParameter(name: "glow", value: .simd3Float(lit ? glow.rgb * paint.power : .zero))
            try wear.setParameter(name: "picture", value: .textureResource(source.baseColor.texture?.resource ?? white))
            try wear.setParameter(name: "light", value: .textureResource(source.emissiveColor.texture?.resource ?? white))
            try wear.setParameter(name: "metal", value: .float(paint.metal))
            try wear.setParameter(name: "rough", value: .float(paint.rough))
            try wear.setParameter(name: "alpha", value: .float(paint.alpha))
            return wear
        }
        var plain = PhysicallyBasedMaterial()
        plain.baseColor = .init(tint: color.color, texture: source.baseColor.texture)
        plain.normal = source.normal
        plain.metallic = .init(floatLiteral: paint.metal)
        plain.roughness = .init(floatLiteral: paint.rough)
        if lit {
            plain.emissiveColor = .init(color: glow.color)
            plain.emissiveIntensity = paint.power
        }
        if paint.alpha < 1 { plain.blending = .transparent(opacity: .init(scale: paint.alpha)) }
        plain.faceCulling = .none
        return plain
    }
}

/// The hairs of a lock, drawn once: their relief and how dark it is between them (the Hub's lib/world/hair.ts).
@MainActor
private struct Strands {
    let relief: TextureResource, shade: TextureResource
    private static var drawn: Strands?

    static func shared() async throws -> Strands {
        if let drawn { return drawn }
        let (wide, long) = (256, 64)
        func hash(_ i: Int) -> Double {
            let x = sin(Double(i) * 127.1 + 11.7) * 43758.5453
            return x - x.rounded(.down)
        }
        func hairs(_ u: Double, _ v: Double) -> Double {
            var height = 0.0, weight = 0.0
            for (ridges, share, wander) in [(9, 1.0, 0.35), (23, 0.9, 0.45), (51, 0.6, 0.6)] {
                let x = u * Double(ridges) + wander * sin(2 * .pi * (v + u * 2)) * 0.5
                let cell = Int(x.rounded(.down))
                let own = hash(((cell % ridges) + ridges) % ridges + ridges * 100)
                height += share * (0.35 + 0.65 * own) * pow(max(0, sin(.pi * (x - Double(cell)))), 0.8)
                weight += share
            }
            return height / weight
        }
        var normal = [UInt8](repeating: 255, count: wide * long * 4), light = normal
        for j in 0..<long {
            for i in 0..<wide {
                let u = Double(i) / Double(wide), v = Double(j) / Double(long), at = (j * wide + i) * 4
                let slope = (hairs(u + 1 / Double(wide), v) - hairs(u - 1 / Double(wide), v)) * 3.2, size = hypot(slope, 1)
                normal[at] = UInt8(127.5 - slope / size * 127.5)
                normal[at + 1] = 127
                normal[at + 2] = UInt8(min(255, 127.5 + 127.5 / size))
                for k in 0..<3 { light[at + k] = UInt8(255 * (0.82 + 0.18 * min(1, hairs(u, v) * 1.6))) }
            }
        }
        func texture(_ pixels: [UInt8], _ semantic: TextureResource.Semantic) async throws -> TextureResource {
            guard let provider = CGDataProvider(data: Data(pixels) as CFData),
                  let image = CGImage(width: wide, height: long, bitsPerComponent: 8, bitsPerPixel: 32, bytesPerRow: wide * 4,
                                      space: CGColorSpace(name: semantic == .color ? CGColorSpace.sRGB : CGColorSpace.linearSRGB)!,
                                      bitmapInfo: CGBitmapInfo(rawValue: CGImageAlphaInfo.noneSkipLast.rawValue),
                                      provider: provider, decode: nil, shouldInterpolate: false, intent: .defaultIntent) else { throw Wardrobe.Broken.noPicture }
            return try await TextureResource(image: image, options: .init(semantic: semantic))
        }
        let made = Strands(relief: try await texture(normal, .raw), shade: try await texture(light, .color))
        drawn = made
        return made
    }
}
