import AVFoundation
import CoreHaptics
import UIKit

/// What the player hears and feels while their Ring connects, on the clock of RingShow.
@MainActor
final class RingFeel {
    private var player: AVAudioPlayer?
    private var engine: CHHapticEngine?
    private var hand: (any CHHapticPatternPlayer)?

    private let tap = UIImpactFeedbackGenerator(style: .rigid)
    private lazy var ticks: [AVAudioPlayer] = {
        guard let url = Bundle.main.url(forResource: "RingTick", withExtension: "m4a") else { return [] }
        Sound.open()
        return (0..<4).compactMap { _ in
            let player = try? AVAudioPlayer(contentsOf: url)
            player?.prepareToPlay()
            return player
        }
    }()
    private var tick = 0

    /// One notch of the Ring as it is turned.
    func click(_ strength: Float) {
        tap.impactOccurred(intensity: CGFloat(strength) * 0.7)
        guard !ticks.isEmpty else { return }
        // One after the other: a click never cuts the one before.
        tick = (tick + 1) % ticks.count
        ticks[tick].volume = strength * 0.35
        ticks[tick].currentTime = 0
        ticks[tick].play()
    }

    func play(_ sound: String) {
        guard let url = Bundle.main.url(forResource: sound, withExtension: "m4a") else { return }
        Sound.open()
        player = try? AVAudioPlayer(contentsOf: url)
        player?.play()
    }

    func show() {
        play("RingShow")
        guard CHHapticEngine.capabilitiesForHardware().supportsHaptics else { return }
        do {
            let engine = try CHHapticEngine()
            engine.isAutoShutdownEnabled = true
            try engine.start()
            let hand = try engine.makePlayer(with: Self.pattern())
            try hand.start(atTime: CHHapticTimeImmediate)
            (self.engine, self.hand) = (engine, hand)
        } catch { NSLog("[ring] no haptics: %@", String(describing: error)) }
    }

    func stop() {
        player?.setVolume(0, fadeDuration: 0.12)
        try? hand?.stop(atTime: CHHapticTimeImmediate)
        (hand, engine) = (nil, nil)
    }

    private static func pattern() throws -> CHHapticPattern {
        func value(_ id: CHHapticEvent.ParameterID, _ x: Float) -> CHHapticEventParameter { .init(parameterID: id, value: x) }
        func hit(_ at: Float, _ strength: Float, _ sharp: Float) -> CHHapticEvent {
            .init(eventType: .hapticTransient, parameters: [value(.hapticIntensity, strength), value(.hapticSharpness, sharp)], relativeTime: Double(at))
        }
        func hum(_ from: Float, _ to: Float, _ strength: Float, _ sharp: Float) -> CHHapticEvent {
            .init(eventType: .hapticContinuous, parameters: [value(.hapticIntensity, strength), value(.hapticSharpness, sharp)], relativeTime: Double(from), duration: Double(to - from))
        }
        // It strains, stops dead, bursts; the code ticks past in the tunnel; it lands.
        var events = [hum(0, RingShow.hold, 0.75, 0.3), hit(RingShow.burst, 1, 0.35), hit(RingShow.burst + 0.05, 1, 0.1), hum(RingShow.burst, RingShow.burst + 0.5, 0.7, 0.1),
                      hum(RingShow.dive + 0.2, RingShow.out, 0.35, 0.15), hit(RingShow.out, 1, 0.6), hit(RingShow.out + 0.13, 0.5, 0.7), hit(RingShow.out + 0.3, 0.35, 0.8)]
        var at = RingShow.inside - 0.3, gap: Float = 0.16
        while at < RingShow.out - 0.05 { events.append(hit(at, 0.5, 0.9)); at += gap; gap = max(0.05, gap * 0.9) }
        let swell = CHHapticParameterCurve(parameterID: .hapticIntensityControl, controlPoints: [
            .init(relativeTime: 0, value: 0.1), .init(relativeTime: Double(RingShow.hold) * 0.6, value: 0.4), .init(relativeTime: Double(RingShow.hold), value: 1),
            .init(relativeTime: Double(RingShow.burst), value: 1),
        ], relativeTime: 0)
        return try CHHapticPattern(events: events, parameterCurves: [swell])
    }
}
