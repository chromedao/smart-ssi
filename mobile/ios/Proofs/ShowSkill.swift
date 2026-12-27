import CoreImage.CIFilterBuiltins
import SwiftUI
import UIKit

private let green = Color(red: 0, green: 1, blue: 0.255)
private let dim = Color.white.opacity(0.6)

/// Meant to be turned toward someone: a QR code they scan with their camera, under the medal.
/// The code is signed by this phone's key and renewed every 30 seconds, so a screenshot of it soon stops working.
struct ShowSkill: View {
    let title: String
    let link: () -> URL?

    private static let lifetime = 30.0
    @State private var url: URL?
    @State private var madeAt = Date()
    @State private var previousBrightness: CGFloat?
    @Environment(\.scenePhase) private var scene

    var body: some View {
        TimelineView(.periodic(from: .now, by: 1)) { context in
            let left = max(0, Self.lifetime - context.date.timeIntervalSince(madeAt))
            VStack(spacing: 0) {
                VStack(spacing: 4) {
                    Text(title).font(.title3.monospaced().bold()).foregroundStyle(.white)
                    Text("HOLD IT UP TO THEM").font(.caption.monospaced()).foregroundStyle(green)
                }
                Spacer(minLength: 22)
                ZStack {
                    if let url, let image = Self.qrCode(url.absoluteString) {
                        Image(uiImage: image).interpolation(.none).resizable().scaledToFit()
                            .padding(16)
                            .background(Color.white, in: RoundedRectangle(cornerRadius: 20))
                            .id(url)
                            .transition(.opacity)
                            .accessibilityLabel("QR code of this skill")
                    }
                }
                .frame(maxWidth: 290)
                .overlay(Viewfinder().stroke(green, lineWidth: 4).padding(-12))
                .animation(.easeInOut(duration: 0.25), value: url)
                .layoutPriority(1)
                Spacer(minLength: 24)
                VStack(spacing: 8) {
                    ProgressView(value: left, total: Self.lifetime).tint(green).frame(maxWidth: 220)
                    Text("New code in \(Int(left.rounded(.up))) s").font(.caption.monospaced()).foregroundStyle(dim)
                }
                Text("They scan it with their camera. Their browser checks the skill on Solana and says yes or no. No app needed.")
                    .font(.subheadline).foregroundStyle(dim).multilineTextAlignment(.center)
                    .fixedSize(horizontal: false, vertical: true)
                    .padding(.top, 16).padding(.horizontal, 12)
            }
            .frame(maxWidth: .infinity)
            .onChange(of: left == 0) { _, expired in if expired { renew() } }
        }
        .onAppear { renew(); brighten() }
        .onDisappear(perform: restore)
        // The rest of the phone gets its own light back.
        .onChange(of: scene) { _, now in if now == .active { brighten() } else { restore() } }
    }

    /// Scanners read a bright screen better.
    private func brighten() {
        if previousBrightness == nil { previousBrightness = UIScreen.main.brightness }
        UIScreen.main.brightness = 1
    }

    private func restore() {
        if let previousBrightness { UIScreen.main.brightness = previousBrightness }
        previousBrightness = nil
    }

    private func renew() {
        url = link()
        madeAt = Date()
    }

    private static func qrCode(_ text: String) -> UIImage? {
        let filter = CIFilter.qrCodeGenerator()
        filter.message = Data(text.utf8)
        filter.correctionLevel = "M"
        guard let output = filter.outputImage,
              let cgImage = CIContext().createCGImage(output, from: output.extent) else { return nil }
        return UIImage(cgImage: cgImage)
    }
}

/// Corner ticks around the code, like a camera viewfinder (the app icon's motif).
private struct Viewfinder: Shape {
    func path(in rect: CGRect) -> Path {
        let length = min(rect.width, rect.height) * 0.16
        var path = Path()
        for (corner, dx, dy) in [(CGPoint(x: rect.minX, y: rect.minY), 1.0, 1.0), (CGPoint(x: rect.maxX, y: rect.minY), -1.0, 1.0),
                                 (CGPoint(x: rect.minX, y: rect.maxY), 1.0, -1.0), (CGPoint(x: rect.maxX, y: rect.maxY), -1.0, -1.0)] {
            path.move(to: CGPoint(x: corner.x, y: corner.y + dy * length))
            path.addLine(to: corner)
            path.addLine(to: CGPoint(x: corner.x + dx * length, y: corner.y))
        }
        return path
    }
}
