import AVKit
import CoreImage.CIFilterBuiltins
import SwiftUI

/// The player's card as a short upright film that loops, made on the phone, ready for Reels, TikTok or a message.
@MainActor
final class Reel: ObservableObject {
    struct Film: Identifiable { let url: URL, key: String, cover: UIImage?; var id: String { key } }

    /// What the card says, as it was when the filming began.
    struct Card: Equatable {
        let caption: String, name: String, figures: [Figure], backdrop: [String], medals: [String]
        /// In points, as on the page.
        let wide: CGFloat, tall: CGFloat
    }

    /// From 0 to 1 while it films.
    @Published private(set) var progress: Double?
    @Published private(set) var failed = false
    /// The film on screen, to look at and to send.
    @Published var shown: Film?
    private var last: Film?
    private var work: Task<Void, Never>?

    nonisolated static let size = CGSize(width: 1080, height: 1920)
    private static let rate: Int32 = 30, frames = 180

    func make(_ card: Card, of stage: ChromeStage, look: Look?) {
        guard work == nil else { return }
        failed = false
        let key = String(describing: (card, look))
        // Nothing changed: the same film.
        if let last, last.key == key, FileManager.default.fileExists(atPath: last.url.path) { shown = last; return }
        progress = 0
        work = Task {
            do {
                let url = try await film(card, of: stage)
                let cover = try? await AVAssetImageGenerator(asset: AVURLAsset(url: url)).image(at: .zero).image
                try Task.checkCancellation()
                last = Film(url: url, key: key, cover: cover.map { UIImage(cgImage: $0) })
                shown = last
            } catch is CancellationError {
            } catch {
                failed = true
                NSLog("[reel] %@", String(describing: error))
            }
            (progress, work) = (nil, nil)
        }
    }

    func stop() { work?.cancel() }

    private func film(_ card: Card, of stage: ChromeStage) async throws -> URL {
        let started = Date()
        let url = FileManager.default.temporaryDirectory.appendingPathComponent("my-chrome.mp4")
        // Whatever stops it, half a film stays nowhere.
        var done = false
        defer { if !done { try? FileManager.default.removeItem(at: url) } }
        guard let wall = Self.picture(Wall(card: card), scale: 1), let glow = Self.picture(Glow(backdrop: card.backdrop), scale: 1) else { throw Trouble.picture }
        let lab = try Lab(url: url, wall: wall, glow: glow, rate: Self.rate)
        // The lab works on a picture while the next one is taken.
        var busy: Task<Void, Error>?
        let ready = Date().timeIntervalSince(started)
        do {
            try await stage.film(Self.frames, rate: Self.rate, sharpness: Lab.width * 1.05 / card.wide) { [self] frame, photo in
                let at = Double(frame) / Double(Self.frames), lean = Self.lean(at)
                let box = CGSize(width: card.wide + 2 * Sheet.side, height: card.tall + Sheet.above)
                guard let sheet = Self.picture(Sheet(card: card, photo: photo, lean: lean), scale: Lab.width / card.wide) else { throw Trouble.picture }
                try await busy?.value
                busy = Task { try await lab.add(sheet, box: box, card: card, lean: lean, zoom: 1 + 0.05 * pow(sin(.pi * at), 2), frame: frame) }
                progress = Double(frame + 1) / Double(Self.frames)
            }
            try await busy?.value
            try Task.checkCancellation()
            try await lab.finish()
        } catch {
            _ = try? await busy?.value
            await lab.cancel()
            throw error
        }
        done = true
        #if DEBUG
        print("[reel] filmed in", Date().timeIntervalSince(started), "s, ready to film after", ready, "s")
        #endif
        return url
    }

    enum Trouble: Error { case picture, writer }

    /// Ends as it began, so that the film loops without a seam.
    static func lean(_ at: Double) -> CGSize { CGSize(width: sin(2 * .pi * at) * 0.9, height: sin(4 * .pi * at) * 0.45) }

    /// One whole turn of the Chrome, in the middle of the film (radians).
    static func spin(_ at: Double) -> Double {
        let x = min(1, max(0, (at - 0.24) / 0.46))
        return 2 * .pi * x * x * x * (x * (x * 6 - 15) + 10)
    }

    private static func picture(_ view: some View, scale: CGFloat) -> CGImage? {
        let renderer = ImageRenderer(content: view.environment(\.colorScheme, .dark).dynamicTypeSize(.large))
        renderer.scale = scale
        return renderer.cgImage
    }
}

/// The card and the Chrome standing out of it, flat: the lab tilts them.
private struct Sheet: View {
    static let side: CGFloat = 20, above: CGFloat = PlayerCard.out + PlayerCard.hat
    let card: Reel.Card, photo: UIImage, lean: CGSize

    var body: some View {
        let shape = RoundedRectangle(cornerRadius: 30, style: .continuous)
        ZStack(alignment: .bottom) {
            ZStack {
                CardBack(backdrop: card.backdrop)
                GlintLook(lean: lean)
            }
            .frame(width: card.wide, height: card.tall).clipShape(shape).overlay(RimLook(lean: lean))
            Image(uiImage: photo).resizable()
                .frame(width: card.wide + 2 * Self.side, height: card.tall + Self.above - PlayerCard.hidden)
                .padding(.bottom, PlayerCard.hidden)
            CardFoot(caption: card.caption, name: card.name, figures: card.figures).padding(2.5).frame(width: card.wide)
        }
        .frame(width: card.wide + 2 * Self.side, height: card.tall + Self.above, alignment: .bottom)
    }
}

/// The light the card throws around it, in its own colours. Wider than the film: it moves.
private struct Glow: View {
    nonisolated static let more: CGFloat = 120
    let backdrop: [String]

    var body: some View {
        let tint = backdrop.count == 4 ? backdrop.map { Color(uiColor: Tone(hex: $0).color) } : Array(repeating: Color(red: 0, green: 0.42, blue: 0.13), count: 4)
        ZStack {
            Color.black
            halo(tint[1], 0.8, UnitPoint(x: 0.24, y: 0.3), 1050)
            halo(tint[2], 0.7, UnitPoint(x: 0.8, y: 0.58), 1000)
        }
        .frame(width: Reel.size.width + 2 * Self.more, height: Reel.size.height + 2 * Self.more)
    }

    /// Falls as a real light does: with two stops, its edge drew a circle on the black.
    private func halo(_ tint: Color, _ most: Double, _ centre: UnitPoint, _ far: CGFloat) -> some View {
        RadialGradient(stops: (0...16).map { i in
            let x = Double(i) / 16, fall = 0.5 + 0.5 * cos(.pi * x)
            return .init(color: tint.opacity(most * fall * fall), location: x)
        }, center: centre, startRadius: 0, endRadius: far)
    }
}

/// What stands under the card, above where the social apps write.
private struct Wall: View {
    let card: Reel.Card

    var body: some View {
        ZStack {
            VStack(spacing: 36) {
                if !card.medals.isEmpty {
                    HStack(spacing: 24) {
                        ForEach(card.medals, id: \.self) { Image("Medal-\($0)").resizable().scaledToFit().frame(maxWidth: 136) }
                    }
                }
                HStack(spacing: 18) {
                    if let logo = UIImage(named: "RingLogo") { Image(uiImage: logo).resizable().scaledToFit().frame(width: 62) }
                    Text("play.chromes.io").font(.system(size: 42, weight: .bold, design: .monospaced)).foregroundStyle(.white)
                }
            }
            .frame(maxHeight: .infinity, alignment: .top).padding(.horizontal, 110).padding(.top, Lab.foot + 52)
        }
        .frame(width: Reel.size.width, height: Reel.size.height)
    }
}

/// Tilts each sheet in front of the wall and writes the film, away from the main thread.
private actor Lab {
    /// Where the card stands in the film, in pixels.
    static let width: CGFloat = 840, foot: CGFloat = 1410

    private let writer: AVAssetWriter, input: AVAssetWriterInput, adaptor: AVAssetWriterInputPixelBufferAdaptor
    private let context = CIContext(options: [.cacheIntermediates: false])
    private let wall: CIImage, glow: CIImage, rate: Int32
    /// The values of the screen as they are, as every other film of a phone's screen.
    private let space = CGColorSpace(name: CGColorSpace.sRGB)!

    init(url: URL, wall: CGImage, glow: CGImage, rate: Int32) throws {
        try? FileManager.default.removeItem(at: url)
        writer = try AVAssetWriter(outputURL: url, fileType: .mp4)
        writer.shouldOptimizeForNetworkUse = true
        input = AVAssetWriterInput(mediaType: .video, outputSettings: [
            AVVideoCodecKey: AVVideoCodecType.h264,
            AVVideoWidthKey: Int(Reel.size.width), AVVideoHeightKey: Int(Reel.size.height),
            AVVideoColorPropertiesKey: [
                AVVideoColorPrimariesKey: AVVideoColorPrimaries_ITU_R_709_2,
                AVVideoTransferFunctionKey: AVVideoTransferFunction_ITU_R_709_2,
                AVVideoYCbCrMatrixKey: AVVideoYCbCrMatrix_ITU_R_709_2,
            ],
            AVVideoCompressionPropertiesKey: [AVVideoAverageBitRateKey: 14_000_000, AVVideoProfileLevelKey: AVVideoProfileLevelH264HighAutoLevel],
        ])
        input.expectsMediaDataInRealTime = false
        adaptor = AVAssetWriterInputPixelBufferAdaptor(assetWriterInput: input, sourcePixelBufferAttributes: [
            kCVPixelBufferPixelFormatTypeKey as String: kCVPixelFormatType_32BGRA,
            kCVPixelBufferWidthKey as String: Int(Reel.size.width), kCVPixelBufferHeightKey as String: Int(Reel.size.height),
            kCVPixelBufferIOSurfacePropertiesKey as String: [String: Any](),
        ])
        writer.add(input)
        guard writer.startWriting() else { throw writer.error ?? Reel.Trouble.writer }
        writer.startSession(atSourceTime: .zero)
        self.wall = CIImage(cgImage: wall)
        self.glow = CIImage(cgImage: Self.grained(glow) ?? glow)
        self.rate = rate
    }

    /// A hair of grain, the same for the three colours: without it the film cuts a smooth dark light into bands.
    private static func grained(_ picture: CGImage) -> CGImage? {
        let wide = picture.width, high = picture.height
        guard let c = CGContext(data: nil, width: wide, height: high, bitsPerComponent: 8, bytesPerRow: wide * 4, space: CGColorSpace(name: CGColorSpace.sRGB)!, bitmapInfo: CGImageAlphaInfo.noneSkipLast.rawValue) else { return nil }
        c.draw(picture, in: CGRect(x: 0, y: 0, width: wide, height: high))
        guard let bytes = c.data?.assumingMemoryBound(to: UInt8.self) else { return nil }
        var seed: UInt32 = 2_463_534_242
        for i in 0..<(wide * high) {
            seed ^= seed << 13; seed ^= seed >> 17; seed ^= seed << 5
            let add = Int(seed % 6) - 2
            for k in 0..<3 { bytes[i * 4 + k] = UInt8(min(255, max(0, Int(bytes[i * 4 + k]) + add))) }
        }
        return c.makeImage()
    }

    func add(_ sheet: CGImage, box: CGSize, card: Reel.Card, lean: CGSize, zoom: CGFloat, frame: Int) async throws {
        while !input.isReadyForMoreMediaData {
            guard writer.status == .writing else { throw writer.error ?? Reel.Trouble.writer }
            try await Task.sleep(for: .milliseconds(4))
        }
        guard let pool = adaptor.pixelBufferPool else { throw writer.error ?? Reel.Trouble.writer }
        var buffer: CVPixelBuffer?
        CVPixelBufferPoolCreatePixelBuffer(nil, pool, &buffer)
        guard let buffer else { throw Reel.Trouble.writer }
        // Around the middle of the card, x to the right and y up; seen from 2.6 card widths away.
        let pixel = Self.width / card.wide * zoom, eye = Self.width * 2.6
        let centre = CGPoint(x: Reel.size.width / 2, y: Reel.size.height - Self.foot + card.tall * Self.width / card.wide / 2)
        let a = lean.width * 20 * .pi / 180, b = lean.height * 12 * .pi / 180
        func corner(_ x: CGFloat, _ y: CGFloat) -> CGPoint {
            let x = x * pixel, y = y * pixel
            let across = x * cos(a), back = x * sin(a)
            let up = y * cos(b) - back * sin(b), deep = y * sin(b) + back * cos(b)
            let near = eye / (eye + deep)
            return CGPoint(x: centre.x + across * near, y: centre.y + up * near)
        }
        let half = box.width / 2, low = -card.tall / 2, high = low + box.height
        let tilt = CIFilter.perspectiveTransform()
        tilt.inputImage = CIImage(cgImage: sheet)
        (tilt.topLeft, tilt.topRight) = (corner(-half, high), corner(half, high))
        (tilt.bottomLeft, tilt.bottomRight) = (corner(-half, low), corner(half, low))
        guard let tilted = tilt.outputImage else { throw Reel.Trouble.picture }
        let behind = glow.transformed(by: CGAffineTransform(translationX: -Glow.more - lean.width * 90, y: -Glow.more + lean.height * 60))
        context.render(tilted.composited(over: wall).composited(over: behind), to: buffer, bounds: CGRect(origin: .zero, size: Reel.size), colorSpace: space)
        guard adaptor.append(buffer, withPresentationTime: CMTime(value: CMTimeValue(frame), timescale: rate)) else { throw writer.error ?? Reel.Trouble.writer }
    }

    func finish() async throws {
        input.markAsFinished()
        await writer.finishWriting()
        guard writer.status == .completed else { throw writer.error ?? Reel.Trouble.writer }
    }

    func cancel() { if writer.status == .writing { writer.cancelWriting() } }
}

// MARK: Looking at it, then sending it

struct ReelPage: View {
    let film: Reel.Film
    @Environment(\.dismiss) private var dismiss

    var body: some View {
        VStack(spacing: 18) {
            HStack {
                Text("Your video").font(.title3.monospaced().bold()).foregroundStyle(.white).accessibilityAddTraits(.isHeader)
                Spacer()
                Button { dismiss() } label: {
                    Image(systemName: "xmark").font(.body.bold()).foregroundStyle(.white).frame(width: 44, height: 44).contentShape(Circle())
                        .floating(tint: nil, plain: Color(white: 0.16), in: Circle())
                }
                .buttonStyle(.plain).accessibilityLabel("Close")
            }
            Loop(url: film.url)
                .aspectRatio(Reel.size.width / Reel.size.height, contentMode: .fit)
                .clipShape(RoundedRectangle(cornerRadius: 26, style: .continuous))
                .overlay(RoundedRectangle(cornerRadius: 26, style: .continuous).strokeBorder(.white.opacity(0.14)))
                .frame(maxWidth: .infinity, maxHeight: .infinity)
                .accessibilityElement().accessibilityLabel("Your card, turning")
            ShareLink(item: film.url, preview: SharePreview("My Chrome", image: Image(uiImage: film.cover ?? UIImage()))) {
                Label("SHARE", systemImage: "square.and.arrow.up").font(.headline.monospaced()).foregroundStyle(.white)
                    .frame(maxWidth: .infinity, minHeight: 56).contentShape(Capsule())
                    .floating(tint: Color(red: 0, green: 1, blue: 0.255).opacity(0.4), plain: Color(red: 0, green: 0.42, blue: 0.13), in: Capsule())
            }
            .buttonStyle(.plain)
            Text("Reels, TikTok, a message, or your photos. Nothing is sent until you choose.").font(.footnote).foregroundStyle(.white.opacity(0.6)).multilineTextAlignment(.center)
        }
        .padding(.horizontal, 20).padding(.vertical, 12)
        .background(Color.black.ignoresSafeArea())
    }
}

/// The film, again and again.
private struct Loop: UIViewRepresentable {
    let url: URL

    final class Screen: UIView {
        override class var layerClass: AnyClass { AVPlayerLayer.self }
        var looper: AVPlayerLooper?
    }

    func makeUIView(context: Context) -> Screen {
        let screen = Screen(), player = AVQueuePlayer()
        player.isMuted = true
        screen.looper = AVPlayerLooper(player: player, templateItem: AVPlayerItem(url: url))
        (screen.layer as? AVPlayerLayer)?.player = player
        player.play()
        return screen
    }

    func updateUIView(_ screen: Screen, context: Context) {}

    static func dismantleUIView(_ screen: Screen, coordinator: ()) {
        (screen.layer as? AVPlayerLayer)?.player?.pause()
        screen.looper?.disableLooping()
    }
}
