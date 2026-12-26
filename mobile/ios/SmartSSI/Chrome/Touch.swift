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

/// What the player's hand and ears get back.
@MainActor
final class Touch {
    private let soft = UIImpactFeedbackGenerator(style: .soft), light = UIImpactFeedbackGenerator(style: .light)
    private let heavy = UIImpactFeedbackGenerator(style: .heavy), rigid = UIImpactFeedbackGenerator(style: .rigid)
    private lazy var sounds: [String: AVAudioPlayer] = {
        // Under the player's own music, and silent when the phone is.
        try? AVAudioSession.sharedInstance().setCategory(.ambient)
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
