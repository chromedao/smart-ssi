import Metal
import RealityKit
import UIKit

/// The code engraved inside the Ring, the Hub's own (lib/ring/code.ts): ten columns, twelve times round. Nothing
/// slides: each glyph keeps its place and runs through the alphabet, or the digits, at its own pace, some backwards.
@MainActor
final class RingCode {
    private static let columns = ["QI XEHCXFZF OV", "171596 950602 ", "932 2962417 65", "698 88642480 7", "XEROMAVDDY KHU",
                                  "QBPOPETBCPY IW", "312850330 2 41", "876919999914 3", "TEARHZVEKXIC P", " 2585 454234 9"].map { Array($0.utf8) }
    private static let rows = 14, px = 64, across = 6, blank = 36

    private struct Place { let column: Int, row: Int, glyph: Int, pace: Float, start: Float }

    let texture: TextureResource
    private let picture: LowLevelTexture
    /// What is on it now, for whoever paints with it.
    var sheet: MTLTexture { picture.read() }
    private let glyphs: MTLTexture
    private let queue: MTLCommandQueue
    private let places: [Place]
    private var drawn: [Int] = []
    private var run: Float = 0, wait: Float = 0

    init() throws {
        guard let device = MTLCreateSystemDefaultDevice(), let queue = device.makeCommandQueue(), let glyphs = Self.draw(device) else { throw Broken.noMetal }
        (self.queue, self.glyphs) = (queue, glyphs)
        let width = Self.columns.count * Self.px, height = Self.rows * Self.px
        picture = try LowLevelTexture(descriptor: .init(pixelFormat: .rgba8Unorm, width: width, height: height,
                                                        mipmapLevelCount: Int(log2(Float(max(width, height)))) + 1, textureUsage: [.shaderRead, .renderTarget]))
        texture = try TextureResource(from: picture)
        func hash(_ n: Int) -> Double { let x = sin(Double(n) * 127.1 + 11.7) * 43758.5453; return x - x.rounded(.down) }
        places = (0..<Self.rows).flatMap { row in
            Self.columns.indices.map { column in
                let glyph = Int(Self.columns[column][row]), i = row * Self.columns.count + column
                guard glyph != 32 else { return Place(column: column, row: row, glyph: Self.blank, pace: 0, start: 0) }
                let pace = (12 + 98 * pow(hash(i), 1.6)) / 10
                return Place(column: column, row: row, glyph: glyph >= 65 ? glyph - 65 : glyph - 48 + 26,
                             pace: Float(hash(i + 500) < 0.62 ? pace : -pace), start: Float(hash(i + 900)))
            }
        }
        step(0, speed: 0)
    }

    private enum Broken: Error { case noMetal }

    /// `speed` 1 is the Hub's pace, 0 is still. Nothing is drawn unless a glyph has changed, thirty times a second at most.
    func step(_ dt: Float, speed: Float) {
        run += dt * speed
        wait -= dt
        guard drawn.isEmpty || (speed > 0.001 && wait <= 0) else { return }
        wait = 1 / 30
        let now = places.map { place in
            guard place.glyph < Self.blank else { return Self.blank }
            let turned = Int((run * place.pace + place.start).rounded(.down))
            let (first, count) = place.glyph < 26 ? (0, 26) : (26, 10)
            let glyph = (place.glyph - first + turned) % count
            return first + (glyph < 0 ? glyph + count : glyph)
        }
        guard now != drawn, let commands = queue.makeCommandBuffer() else { return }
        let target = picture.replace(using: commands)
        guard let blit = commands.makeBlitCommandEncoder() else { return }
        let size = MTLSize(width: Self.px, height: Self.px, depth: 1)
        for (place, glyph) in zip(places, now) {
            blit.copy(from: glyphs, sourceSlice: 0, sourceLevel: 0,
                      sourceOrigin: .init(x: glyph % Self.across * Self.px, y: glyph / Self.across * Self.px, z: 0), sourceSize: size,
                      to: target, destinationSlice: 0, destinationLevel: 0, destinationOrigin: .init(x: place.column * Self.px, y: place.row * Self.px, z: 0))
        }
        blit.generateMipmaps(for: target)
        blit.endEncoding()
        commands.commit()
        drawn = now
    }

    /// The glyphs on one sheet, 26 letters then 10 digits, six by six, and an empty row under them.
    private static func draw(_ device: MTLDevice) -> MTLTexture? {
        let width = across * px, height = (across + 1) * px
        let format = UIGraphicsImageRendererFormat()
        format.scale = 1
        format.opaque = false
        let image = UIGraphicsImageRenderer(size: .init(width: width, height: height), format: format).image { context in
            let font = UIFont(name: "Menlo-Bold", size: 60) ?? .monospacedSystemFont(ofSize: 60, weight: .bold)
            for (i, glyph) in "ABCDEFGHIJKLMNOPQRSTUVWXYZ0123456789".enumerated() {
                let text = NSAttributedString(string: String(glyph), attributes: [.font: font, .foregroundColor: UIColor.white])
                let wide = text.size().width
                // Wide and low once on the wall, as on the Ring's film.
                context.cgContext.saveGState()
                context.cgContext.translateBy(x: (CGFloat(i % across) + 0.5) * CGFloat(px), y: (CGFloat(i / across) + 0.5) * CGFloat(px))
                context.cgContext.scaleBy(x: 1.35, y: 1.12)
                text.draw(at: .init(x: -wide / 2, y: font.capHeight / 2 - font.ascender))
                context.cgContext.restoreGState()
            }
        }
        var bytes = [UInt8](repeating: 0, count: width * height * 4)
        let descriptor = MTLTextureDescriptor.texture2DDescriptor(pixelFormat: .rgba8Unorm, width: width, height: height, mipmapped: false)
        guard let drawing = image.cgImage, let space = CGColorSpace(name: CGColorSpace.sRGB),
              let context = CGContext(data: &bytes, width: width, height: height, bitsPerComponent: 8, bytesPerRow: width * 4, space: space,
                                      bitmapInfo: CGImageAlphaInfo.premultipliedLast.rawValue),
              let texture = device.makeTexture(descriptor: descriptor) else { return nil }
        context.draw(drawing, in: .init(x: 0, y: 0, width: width, height: height))
        guard let data = context.data else { return nil }
        texture.replace(region: MTLRegionMake2D(0, 0, width, height), mipmapLevel: 0, withBytes: data, bytesPerRow: width * 4)
        return texture
    }
}
