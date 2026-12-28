import Metal
import RealityKit
import simd

/// Paints the medals that are earned (MedalPaint.msl.txt): the oil film on a rim and the scene behind a symbol, each in
/// a picture of its own that moves. The camera is so far that a medal is seen from one direction only: its picture
/// follows its turn, and nothing else is needed.
@MainActor
final class MedalPaint {
    /// The scene and the two colours of each symbol.
    private static let looks: [String: (scene: Float, a: UInt32, b: UInt32)] = [
        "wingsuit": (0, 0x4F7BFF, 0xFF8FB0), "bicycle": (1, 0xFFB21A, 0x37D67A), "freefall": (2, 0x5A2BFF, 0x23E0FF),
        "developer": (3, 0x00D18F, 0xB8F01C), "listener": (4, 0xFF2E4D, 0x8A1FD0), "passport": (5, 0x7A3CFF, 0x22C8EE),
        "dao": (6, 0xFF5FC4, 0x2FE0D0), "athlete": (7, 0xFF4326, 0xFFB03A), "gamer": (8, 0x6A35FF, 0xFF35B0), "chess": (9, 0xA3123F, 0xFFB638),
        "rockstar": (10, 0xA6E58C, 0xB05CFF), "lighteater": (11, 0xFF8A1F, 0xFF4FA0),
    ]

    private struct Look {
        var turn = matrix_identity_float4x4
        var a = SIMD4<Float>(), b = SIMD4<Float>()
        var time: Float = 0, level: Float = 0, over: Float = 0, scene: Float = 0
    }

    /// The two pictures of a medal, at one size.
    @MainActor
    final class Pictures {
        let rim: TextureResource, scene: TextureResource
        fileprivate let rimSheet: LowLevelTexture, sceneSheet: LowLevelTexture

        fileprivate init(_ side: Int) throws {
            func sheet(_ width: Int, _ height: Int) throws -> LowLevelTexture {
                try LowLevelTexture(descriptor: .init(pixelFormat: .rgba8Unorm_srgb, width: width, height: height,
                                                      mipmapLevelCount: Int(log2(Float(max(width, height)))) + 1, textureUsage: [.shaderRead, .renderTarget]))
            }
            (rimSheet, sceneSheet) = (try sheet(side * 2, side / 2), try sheet(side, side))
            (rim, scene) = (try TextureResource(from: rimSheet), try TextureResource(from: sceneSheet))
        }
    }

    private let device: MTLDevice, queue: MTLCommandQueue
    private let rimPipe: MTLRenderPipelineState, scenePipe: MTLRenderPipelineState
    private let places: MTLBuffer, normals: MTLBuffer, uvs: MTLBuffer, index: MTLBuffer
    private let count: Int

    private enum Broken: Error { case noMetal, noRim }

    init(rim: MeshResource) async throws {
        guard let device = MTLCreateSystemDefaultDevice(), let queue = device.makeCommandQueue(),
              let file = Bundle.main.url(forResource: "MedalPaint.msl", withExtension: "txt") else { throw Broken.noMetal }
        (self.device, self.queue) = (device, queue)
        let library = try await device.makeLibrary(source: String(contentsOf: file, encoding: .utf8), options: nil)
        func pipe(_ vertex: String, _ fragment: String) async throws -> MTLRenderPipelineState {
            let descriptor = MTLRenderPipelineDescriptor()
            descriptor.vertexFunction = library.makeFunction(name: vertex)
            descriptor.fragmentFunction = library.makeFunction(name: fragment)
            descriptor.colorAttachments[0].pixelFormat = .rgba8Unorm_srgb
            return try await device.makeRenderPipelineState(descriptor: descriptor)
        }
        rimPipe = try await pipe("rimSkin", "rimPaint")
        scenePipe = try await pipe("sceneSheet", "scenePaint")

        guard let part = rim.contents.models.first(where: { _ in true })?.parts.first(where: { _ in true }),
              let n = part.normals?.elements, let uv = part.textureCoordinates?.elements, let triangles = part.triangleIndices?.elements else { throw Broken.noRim }
        func buffer<T: BitwiseCopyable>(_ list: [T]) throws -> MTLBuffer {
            guard let made = device.makeBuffer(bytes: list, length: list.count * MemoryLayout<T>.stride) else { throw Broken.noMetal }
            return made
        }
        places = try buffer(part.positions.elements.flatMap { [$0.x, $0.y, $0.z] })
        normals = try buffer(n.flatMap { [$0.x, $0.y, $0.z] })
        uvs = try buffer(uv.flatMap { [$0.x, $0.y] })
        index = try buffer(triangles)
        count = triangles.count
    }

    func pictures(_ side: Int) throws -> Pictures { try Pictures(side) }

    static func edge(_ symbol: String) -> SIMD3<Float> { rgb(looks[symbol]?.b ?? 0x00FF41) }
    static func runsCode(_ symbol: String) -> Bool { looks[symbol]?.scene == 3 }

    private static func rgb(_ hex: UInt32) -> SIMD3<Float> { SIMD3(Float(hex >> 16 & 255), Float(hex >> 8 & 255), Float(hex & 255)) / 255 }

    /// One brush for everything painted in a frame.
    func paint(_ jobs: [(pictures: Pictures, symbol: String, turn: simd_quatf, level: Float)], time: Float, code: MTLTexture) {
        guard !jobs.isEmpty, let commands = queue.makeCommandBuffer() else { return }
        for job in jobs {
            guard let kind = Self.looks[job.symbol] else { continue }
            var look = Look(turn: simd_float4x4(job.turn), a: SIMD4(Self.rgb(kind.a), 1), b: SIMD4(Self.rgb(kind.b), 1),
                            time: time, level: min(1, job.level), over: max(0, job.level - 1), scene: kind.scene)
            for flat in [false, true] {
                let target = (flat ? job.pictures.sceneSheet : job.pictures.rimSheet).replace(using: commands)
                let pass = MTLRenderPassDescriptor()
                pass.colorAttachments[0].texture = target
                pass.colorAttachments[0].loadAction = .clear
                pass.colorAttachments[0].storeAction = .store
                pass.colorAttachments[0].clearColor = MTLClearColor(red: 0, green: 0, blue: 0, alpha: 1)
                guard let encoder = commands.makeRenderCommandEncoder(descriptor: pass) else { return }
                encoder.setRenderPipelineState(flat ? scenePipe : rimPipe)
                encoder.setFragmentBytes(&look, length: MemoryLayout<Look>.stride, index: 0)
                if flat {
                    encoder.setFragmentTexture(code, index: 0)
                    encoder.drawPrimitives(type: .triangle, vertexStart: 0, vertexCount: 3)
                } else {
                    for (i, buffer) in [places, normals, uvs].enumerated() { encoder.setVertexBuffer(buffer, offset: 0, index: i) }
                    encoder.drawIndexedPrimitives(type: .triangle, indexCount: count, indexType: .uint32, indexBuffer: index, indexBufferOffset: 0)
                }
                encoder.endEncoding()
                guard let blit = commands.makeBlitCommandEncoder() else { return }
                blit.generateMipmaps(for: target)
                blit.endEncoding()
            }
        }
        commands.commit()
    }
}
