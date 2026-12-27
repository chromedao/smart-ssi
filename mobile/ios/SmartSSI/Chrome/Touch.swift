import AVFoundation
import CoreMotion
import UIKit

/// How the phone is held, as the Chrome feels it.
@MainActor
final class Grip {
    private let motion = CMMotionManager()
    private var hold = Hold(), last: TimeInterval?, force: Float = 0
    #if DEBUG
    /// Development: a lean held by hand.
    var held: Float?
    #endif

    var side: Float {
        #if DEBUG
        if let held { return held }
        #endif
        return hold.side
    }

    /// The strongest jolt since last asked, in g.
    func jolt() -> Float {
        defer { force = 0 }
        return force
    }

    func run(_ on: Bool) {
        guard on, motion.isDeviceMotionAvailable else {
            if motion.isDeviceMotionActive { motion.stopDeviceMotionUpdates() }
            (hold, last, force) = (Hold(), nil, 0)
            return
        }
        guard !motion.isDeviceMotionActive else { return }
        motion.deviceMotionUpdateInterval = 1 / 60
        motion.startDeviceMotionUpdates(to: .main) { [weak self] now, _ in
            guard let now else { return }
            let pull = Float(now.gravity.x), a = now.userAcceleration, at = now.timestamp
            let push = Float((a.x * a.x + a.y * a.y + a.z * a.z).squareRoot())
            MainActor.assumeIsolated { self?.feel(pull, push, at) }
        }
    }

    private func feel(_ pull: Float, _ push: Float, _ at: TimeInterval) {
        hold.feel(pull, Float(min(0.1, at - (last ?? at))))
        last = at
        force = max(force, push)
    }
}

/// How every sound of the app is heard: over the player's own music, and even when the phone is on silent.
enum Sound {
    static func open() { try? AVAudioSession.sharedInstance().setCategory(.playback, options: .mixWithOthers) }
}

/// What the player's hand and ears get back.
@MainActor
final class Touch {
    private let soft = UIImpactFeedbackGenerator(style: .soft), light = UIImpactFeedbackGenerator(style: .light)
    private let heavy = UIImpactFeedbackGenerator(style: .heavy), rigid = UIImpactFeedbackGenerator(style: .rigid)
    private lazy var sounds: [String: AVAudioPlayer] = {
        Sound.open()
        var all: [String: AVAudioPlayer] = [:]
        for name in ["Thud", "Pop"] {
            guard let url = Bundle.main.url(forResource: name, withExtension: "m4a"), let player = try? AVAudioPlayer(contentsOf: url) else { continue }
            player.prepareToPlay()
            all[name] = player
        }
        return all
    }()

    private func sound(_ name: String, _ volume: Float) {
        guard let player = sounds[name] else { return }
        player.volume = volume
        player.currentTime = 0
        player.play()
    }

    /// Each take, and how loud it is every 60th of a second, 0 to 1: Apple's own meter is too slow for a laugh.
    private var voice: [String: (player: AVAudioPlayer, loud: [Float])] = [:], speaking: (player: AVAudioPlayer, loud: [Float])?

    /// Every take ready, so that the first one does not come late.
    func warm() {
        _ = sounds
        for line in Voice.Line.allCases {
            for take in 1...line.takes {
                let name = "Voice-\(line.rawValue)-\(take)"
                guard let url = Bundle.main.url(forResource: name, withExtension: "m4a"), let player = try? AVAudioPlayer(contentsOf: url) else { continue }
                player.prepareToPlay()
                voice[name] = (player, Self.shape(url))
            }
        }
        #if DEBUG
        print("[voice] takes", voice.count)
        #endif
    }

    func say(_ line: Voice.Line, _ take: Int) {
        // One mouth: what it was saying stops short.
        if let cut = speaking?.player, cut.isPlaying {
            cut.setVolume(0, fadeDuration: 0.03)
            Task {
                try? await Task.sleep(for: .milliseconds(40))
                if cut !== speaking?.player { cut.stop() }
            }
        }
        speaking = voice["Voice-\(line.rawValue)-\(take)"]
        guard let player = speaking?.player else { return }
        player.setVolume(0.75, fadeDuration: 0)
        player.currentTime = 0
        player.play()
        #if DEBUG
        print("[voice]", Date().timeIntervalSince1970, line.rawValue, take)
        #endif
    }

    /// How loud its voice is now, 0 to 1, or nil when it is silent.
    var heard: Float? {
        guard let speaking, speaking.player.isPlaying else { return nil }
        // A little ahead: a mouth opens before its sound comes out.
        let at = Int((speaking.player.currentTime + 0.03) * 60)
        return speaking.loud.indices.contains(at) ? speaking.loud[at] : 0
    }

    private static func shape(_ url: URL) -> [Float] {
        guard let file = try? AVAudioFile(forReading: url), let sound = AVAudioPCMBuffer(pcmFormat: file.processingFormat, frameCapacity: AVAudioFrameCount(file.length)),
              (try? file.read(into: sound)) != nil, let samples = sound.floatChannelData?[0] else { return [] }
        let slice = Int(file.processingFormat.sampleRate / 60)
        let loud = stride(from: 0, to: Int(sound.frameLength) - slice, by: slice).map { start in
            ((start..<start + slice).reduce(Float(0)) { $0 + samples[$1] * samples[$1] } / Float(slice)).squareRoot()
        }
        let top = max(0.001, loud.max() ?? 0)
        return loud.map { ($0 / top).squareRoot() }
    }

    func play(_ feel: ChromeFigure.Feel) {
        switch feel {
        case .slipped: rigid.impactOccurred(intensity: 0.5)
        case .landed: heavy.impactOccurred(); sound("Thud", 0.8)
        case .tickled: light.impactOccurred(intensity: .random(in: 0.35...0.7))
        case .tapped: soft.impactOccurred(); sound("Pop", 0.35)
        case .cross: rigid.impactOccurred(intensity: 0.9)
        }
    }
}
