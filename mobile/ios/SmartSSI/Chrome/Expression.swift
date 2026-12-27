import Foundation

/// The Chrome's acting, ported from the Hub (lib/world/expression.ts and eyes.ts) with the same numbers, so it is
/// the same character on the phone: each expression is a handful of muscles on damped springs, brows lead, the
/// mouth follows, the left side trails the right. Pure numbers; ChromeFigure lays them on the mesh.
enum Muscle: Int, CaseIterable {
    case Straight, Sad, Angry, CornerR, CornerL, Oh, Cheeks, Open
    case BrowUpR, BrowUpL, BrowDownR, BrowDownL, BrowAngryR, BrowAngryL, BrowSadR, BrowSadL
    case LidUp, LidAngry, LidSad
    /// How far each upper lid comes down, 0...1 (a blink adds to it).
    case LidR, LidL
    /// The head: a tilt toward its left shoulder, a nod down (radians).
    case Tilt, Nod
}

enum Expression: String, CaseIterable {
    case calm, smile, grin, laugh, smirk, wink, proud, curious, surprise, focus, sleepy
    /// In the player's hand only.
    case giggle, bliss, dizzy, ouch, cross

    fileprivate var look: [Muscle: Float] {
        switch self {
        case .calm: [.Straight: 0.97, .CornerR: 0.22, .CornerL: 0.22]
        case .smile: [.Straight: 0.96, .CornerR: 0.95, .CornerL: 0.95, .Cheeks: 0.7, .BrowUpR: 0.18, .BrowUpL: 0.18, .LidR: 0.05, .LidL: 0.05]
        case .grin: [.Straight: 0.08, .CornerR: 0.2, .CornerL: 0.2, .Cheeks: 0.9, .BrowUpR: 0.3, .BrowUpL: 0.3, .LidR: 0.04, .LidL: 0.04]
        case .laugh: [.CornerR: 0.3, .CornerL: 0.3, .Cheeks: 1, .Open: 0.85, .BrowUpR: 0.5, .BrowUpL: 0.5, .LidR: 0.3, .LidL: 0.3, .Nod: -0.07]
        case .smirk: [.Straight: 0.97, .CornerL: 1, .CornerR: 0.05, .BrowUpL: 0.7, .BrowDownR: 0.35, .LidR: 0.14, .Tilt: -0.05]
        case .wink: [.Straight: 0.3, .CornerR: 0.6, .CornerL: 0.3, .Cheeks: 0.8, .LidR: 1, .BrowDownR: 0.4, .BrowUpL: 0.6, .Tilt: 0.07]
        case .proud: [.Straight: 0.97, .CornerR: 0.6, .CornerL: 0.6, .BrowUpR: 0.35, .BrowUpL: 0.35, .LidR: 0.2, .LidL: 0.2, .Nod: -0.09]
        case .curious: [.Straight: 0.9, .CornerL: 0.3, .BrowUpL: 1, .BrowDownR: 0.45, .LidUp: 0.25, .LidR: 0.08, .Tilt: 0.1, .Nod: 0.03]
        case .surprise: [.Oh: 0.9, .Open: 0.9, .BrowUpR: 1, .BrowUpL: 1, .LidUp: 1, .Nod: -0.05]
        case .focus: [.Straight: 1, .CornerR: -0.1, .CornerL: -0.1, .BrowDownR: 0.7, .BrowDownL: 0.7, .BrowAngryR: 0.25, .BrowAngryL: 0.25, .LidR: 0.2, .LidL: 0.2, .Nod: 0.05]
        case .giggle: [.CornerR: 0.9, .CornerL: 0.9, .Cheeks: 1, .Open: 0.9, .BrowUpR: 0.8, .BrowUpL: 0.8, .LidR: 0.72, .LidL: 0.72, .Nod: -0.06]
        case .bliss: [.Straight: 0.9, .CornerR: 0.9, .CornerL: 0.9, .Cheeks: 0.9, .BrowUpR: 0.5, .BrowUpL: 0.5, .LidR: 1, .LidL: 1]
        case .dizzy: [.Straight: 0.2, .Oh: 0.35, .Open: 0.25, .BrowSadR: 0.7, .BrowSadL: 0.7, .BrowUpR: 0.6, .LidR: 0.5, .LidL: 0.2]
        case .ouch: [.Straight: 0.1, .CornerR: -0.35, .CornerL: -0.35, .Cheeks: 0.8, .BrowSadR: 0.8, .BrowSadL: 0.8, .BrowDownR: 0.4, .BrowDownL: 0.4, .LidR: 0.8, .LidL: 0.8]
        case .cross: [.Straight: 1, .CornerR: -0.4, .CornerL: -0.4, .BrowDownR: 1, .BrowDownL: 1, .BrowAngryR: 0.9, .BrowAngryL: 0.9, .LidAngry: 0.7, .LidR: 0.15, .LidL: 0.15, .Nod: 0.05]
        case .sleepy: [.Straight: 0.95, .LidR: 0.42, .LidL: 0.42, .BrowUpR: 0.2, .BrowUpL: 0.2, .Nod: 0.06]
        }
    }

    /// Quick to startle, slow to settle: the springs' stiffness (1/s).
    fileprivate var rate: Float {
        switch self {
        case .surprise, .ouch: 22
        case .wink: 20
        case .calm: 7
        case .sleepy: 3
        default: 11
        }
    }
}

struct Face {
    private(set) var now: [Float]
    private var speed = [Float](repeating: 0, count: Muscle.allCases.count)
    private var goals: [Float]
    private var worn = Expression.calm
    private var age: Float = 1
    private var passing: Expression?
    private var left: Float = 0
    private var next = Float.random(in: 2...5)
    private var alone: Float = 0
    /// The jaw follows the voice: how much it leads, and where it is.
    private var talk: Float = 0, jaw: Float = 0
    /// Breathing phase, radians; the body breathes with it.
    private(set) var breath: Float = 0

    private static let breathSeconds: Float = 4.5
    /// Left alone this long, the lids grow heavy between two passing thoughts.
    private static let drowsy: Float = 45
    private static let idle: [Expression] = [.smile, .curious, .smirk, .smile, .proud, .focus, .grin]
    private static let friendly: [Expression] = [.grin, .wink, .smirk, .curious, .laugh]
    private static let delay: [Float] = Muscle.allCases.map {
        ($0.rawValue < 8 ? 0.05 : 0) + (String(describing: $0).hasSuffix("L") ? 0.035 : 0)
    }

    init() {
        goals = Self.goals(.calm)
        now = goals
    }

    private static func goals(_ expression: Expression) -> [Float] {
        let look = expression.look
        return Muscle.allCases.map { look[$0] ?? 0 }
    }

    subscript(_ muscle: Muscle) -> Float { now[muscle.rawValue] }

    /// Wear this now, for a moment: a reaction to the player.
    mutating func react(_ expression: Expression, for seconds: Float) {
        passing = expression
        left = seconds
        next = .random(in: 4...8)
        alone = 0
    }

    /// `facing`: the Chrome and the player look at each other.
    mutating func step(_ dt: Float, facing: Bool, touched: Bool) {
        breath = (breath + dt * 2 * .pi / Self.breathSeconds).truncatingRemainder(dividingBy: 2 * .pi)
        alone = touched ? 0 : alone + dt
        if passing != nil {
            left -= dt
            if left <= 0 { passing = nil }
        } else {
            next -= dt
            if next <= 0 {
                let from = facing && alone < 12 ? Self.friendly : Self.idle
                let pick = from.randomElement()!
                passing = pick == worn ? .smile : pick
                left = passing == .wink ? 0.32 : .random(in: 1.1...2.6)
                next = .random(in: 4...10)
            }
        }
        let want = passing ?? (alone > Self.drowsy ? .sleepy : .calm)
        if want != worn {
            worn = want
            age = 0
            goals = Self.goals(want)
        }
        age += dt
        let rate = want.rate, inhale = sin(breath)
        // Stable at any frame rate: the spring is stepped in slices no longer than a 120th of a second.
        let slices = max(1, Int((dt * 120).rounded(.up))), h = dt / Float(slices)
        for i in now.indices where age >= Self.delay[i] {
            var goal = goals[i]
            // Each breath parts the lips a little.
            if i == Muscle.Straight.rawValue, goal > 0.5 { goal -= 0.035 + 0.035 * inhale }
            for _ in 0..<slices {
                speed[i] += (rate * rate * (goal - now[i]) - 1.7 * rate * speed[i]) * h
                now[i] += speed[i] * h
            }
        }
    }

    /// `loud`: the voice right now, 0 to 1, or nil when it says nothing.
    mutating func speak(_ dt: Float, _ loud: Float?) {
        talk += ((loud == nil ? 0 : 1) - talk) * (1 - exp(-14 * dt))
        let want = loud ?? 0
        jaw += (want - jaw) * (1 - exp(-(want > jaw ? 45 : 30) * dt))
    }

    /// A shape's weight: overshoot stays within what the sculpt can do (a corner may also turn down).
    func weight(_ muscle: Muscle) -> Float {
        if muscle == .Open, talk > 0.01 { return min(1.05, max(0, self[.Open] * (1 - 0.8 * talk) + 0.85 * jaw * talk)) }
        return shape(muscle)
    }

    private func shape(_ muscle: Muscle) -> Float {
        min(1.05, max(muscle == .CornerR || muscle == .CornerL ? -0.4 : 0, self[muscle]))
    }
}

/// Living eyes: they rest on a point, jump to the next, tremble a little, and blink every few seconds.
struct Eyes {
    static let maxYaw: Float = 0.14, maxPitch: Float = 0.08
    private(set) var yaw: Float = 0, pitch: Float = 0, lid: Float = 0
    private var targetYaw: Float = 0, targetPitch: Float = 0
    private var hold: Float = 0.8, micro: Float = 0.3
    private var blinkT: Float = -1, nextBlink: Float = 1.4, again = false

    private static let close: Float = 0.07, shut: Float = 0.03, open: Float = 0.13

    private static func closure(_ t: Float) -> Float {
        if t < 0 { return 0 }
        if t < close { return (t / close) * (t / close) }
        if t < close + shut { return 1 }
        let k = min(1, (t - close - shut) / open)
        return 1 - k * (2 - k)
    }

    /// `focus`: something worth looking at, in the head's frame. `held`: follow it now, do not wander.
    mutating func step(_ dt: Float, focus: SIMD2<Float>?, held: Bool) {
        hold -= dt
        micro -= dt
        if hold <= 0 || held {
            var aim: SIMD2<Float>
            if let focus, held || Float.random(in: 0...1) < 0.75 {
                aim = focus
                hold = .random(in: 0.6...2.2)
            } else {
                aim = [.random(in: -1...1) * Self.maxYaw * 0.7, .random(in: -0.35...0.65) * Self.maxPitch]
                if Float.random(in: 0...1) < 0.3 { aim *= 0.2 }
                hold = .random(in: 0.5...2)
            }
            aim.x = min(Self.maxYaw, max(-Self.maxYaw, aim.x))
            aim.y = min(Self.maxPitch, max(-Self.maxPitch, aim.y))
            // Often a blink rides on a large jump.
            if !held, abs(aim.x - targetYaw) > 0.12, Float.random(in: 0...1) < 0.35 { blink() }
            (targetYaw, targetPitch) = (aim.x, aim.y)
        } else if micro <= 0 {
            targetYaw += .random(in: -0.006...0.006)
            targetPitch += .random(in: -0.004...0.004)
            micro = .random(in: 0.25...0.8)
        }
        let k = 1 - exp(-55 * dt)
        yaw += (targetYaw - yaw) * k
        pitch += (targetPitch - pitch) * k

        nextBlink -= dt
        if nextBlink <= 0 { blink() }
        if blinkT >= 0 {
            blinkT += dt
            if blinkT > Self.close + Self.shut + Self.open {
                blinkT = again ? 0 : -1
                again = false
            }
        }
        lid = max(Self.closure(blinkT), min(0.12, max(0, pitch * 1.4)))
    }

    private mutating func blink() {
        guard blinkT < 0 else { return }
        blinkT = 0
        again = Float.random(in: 0...1) < 0.12
        nextBlink = .random(in: 2.2...6)
    }
}
