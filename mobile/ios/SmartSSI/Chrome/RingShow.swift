import Foundation
import simd

/// What happens when a Ring connects, second by second. It draws the code in from all round, goes dark, bursts, turns
/// its hole to the player, swallows the camera into a tunnel of code, and comes back lit.
/// Only numbers here, so that it is checked without a phone (Tests/check-ring.swift).
enum RingShow {
    /// When each part starts, in seconds. The sound (scripts/build-ring-show.py) and the haptics keep the same times.
    static let hold: Float = 1.3, burst: Float = 1.42, dive: Float = 2.3, inside: Float = 2.95, out: Float = 4.2, end: Float = 6.6
    /// The page's words come back a little before the last glyph has gone.
    static let words: Float = 5.3
    /// How the Ring leans when nobody touches it.
    static let rest: Float = 0.44

    struct Frame {
        /// The Ring: where it is turned, and how big it is.
        var turn = simd_quatf(angle: RingShow.rest, axis: [1, 0, 0])
        var scale: Float = 1
        /// Its light (1 is awake, more turns white), and the pace of its code.
        var light: Float = 1, pace: Float = 1
        /// The camera: how far, as a share of its usual distance, then in units once it is through; its lens in degrees.
        var far: Float = 1, past: Float = 0, lens: Float = 22, shake: Float = 0
        /// White over everything, the glow behind the Ring, and the tunnel, 0 to 1.
        var white: Float = 0, glow: Float = 0, tunnel: Float = 0
    }

    static func ease(_ x: Float) -> Float { let k = min(1, max(0, x)); return k * k * (3 - 2 * k) }
    static func out(_ x: Float) -> Float { 1 - pow(1 - min(1, max(0, x)), 3) }
    private static func part(_ t: Float, _ from: Float, _ to: Float) -> Float { min(1, max(0, (t - from) / (to - from))) }

    static func at(_ t: Float) -> Frame {
        var now = Frame()
        guard t >= 0, t < end else { return now }
        let charge = part(t, 0, hold), turns: Float = 1.5 * 2 * .pi
        if t < out {
            // Faster and faster, then it runs on after the burst.
            var spin = turns * pow(charge, 3)
            if t > hold { spin += turns * 3 / hold * 0.55 * (1 - exp(-(t - hold) / 0.55)) }
            let faces = ease(part(t, burst + 0.1, dive + 0.2))
            let tumble = 2 * .pi * out(part(t, burst, dive + 0.2))
            now.turn = simd_quatf(angle: tumble, axis: simd_normalize([0.55, 0, 1]))
                * simd_quatf(angle: rest + (.pi / 2 - rest) * faces, axis: [1, 0, 0]) * simd_quatf(angle: spin, axis: [0, 1, 0])
        }
        if t < hold {
            now.scale = 1 - 0.12 * ease(charge)
            // It strains: the light trembles more and more.
            now.light = 0.15 + 1.1 * charge * charge * (0.78 + 0.22 * sin(t * t * 38))
            now.pace = 0.4 + 5 * charge * charge
            now.far = 1 + 0.12 * ease(charge)
            now.shake = 0.05 * pow(charge, 4)
            now.glow = 0.35 * charge * charge
        } else if t < burst {
            (now.scale, now.light, now.pace, now.far) = (0.86, 0, 0, 1.12)
        } else if t < out {
            let since = t - burst, down = ease(part(t, dive, inside + 0.1))
            now.scale = 1 + 0.2 * exp(-5 * since) * cos(since * 14)
            now.light = 1.05 + 3.4 * exp(-3.2 * since)
            now.pace = 2.2 + 3 * exp(-2 * since)
            now.white = 0.85 * exp(-14 * since)
            now.glow = min(1, exp(-1.9 * since) * 1.2) * (1 - down)
            now.shake = 0.32 * exp(-4.5 * since) + 0.008 * down
            now.far = (1 + 0.12 * exp(-7 * since)) * pow(1 - part(t, dive, inside), 2.4)
            now.past = 0.45 * down
            now.lens = 22 + 76 * down
            now.tunnel = ease(part(t, dive + 0.2, dive + 0.5))
            // The light at the end of it.
            now.white = max(now.white, pow(part(t, out - 0.4, out), 3))
        } else {
            let since = t - out, back = out(part(t, out, out + 1.5))
            now.turn = simd_quatf(angle: rest + 1.5 * (1 - back), axis: [1, 0, 0]) * simd_quatf(angle: -4 * .pi * (1 - out(part(t, out, out + 2.1))), axis: [0, 1, 0])
            now.scale = 1 + 0.14 * exp(-4 * since) * cos(since * 11)
            now.light = 1 + 2.6 * exp(-2.2 * since)
            now.pace = 1 + 2.4 * exp(-1.6 * since)
            now.white = exp(-5.5 * since)
            now.glow = exp(-1.3 * since) * 0.9 * (1 - ease(part(t, end - 1, end)))
            now.shake = 0.12 * exp(-5 * since)
            now.far = 0.42 + 0.58 * back
            now.lens = 22 + 20 * (1 - back)
        }
        return now
    }

    /// How open a wave of light is, in Ring radii, and how strong: one at each burst, and an echo.
    static func wave(_ i: Int, _ t: Float) -> (size: Float, strength: Float) {
        let since = t - [burst, burst + 0.13, out + 0.04][i], long: Float = i == 1 ? 1.1 : 0.85
        guard t < end, since > 0, since < long else { return (1, 0) }
        return (0.9 + 5.2 * out(since / long), pow(1 - since / long, 1.6) * (i == 1 ? 0.5 : 0.95))
    }

    // MARK: The glyphs around it

    static let glyphs = 460
    struct Spark { var at = SIMD3<Float>.zero, size: Float = 0, shade = 0, glyph = 0 }

    /// Always the same number for the same glyph, 0 to 1.
    static func hash(_ i: Int, _ k: Int) -> Float {
        let x = sin(Double(i) * 127.1 + Double(k) * 311.7 + 11.7) * 43758.5453
        return Float(x - x.rounded(.down))
    }

    /// Where glyph `i` is. Its place is worked out from the time alone: nothing to keep, nothing to go wrong.
    static func spark(_ i: Int, _ t: Float) -> Spark {
        var now = Spark()
        guard t >= 0, t < end else { return now }
        let a = hash(i, 0), b = hash(i, 1), c = hash(i, 2), d = hash(i, 3)
        // Letters and digits, each running at its own pace.
        now.glyph = Int(a * 36 + t * (6 + 16 * b)) % 36
        let tone = hash(i, 5)
        now.shade = tone < 0.16 ? 0 : tone < 0.7 ? 1 : 2
        /// Round the Ring, as it leans.
        func round(_ angle: Float, _ radius: Float, _ up: Float) -> SIMD3<Float> {
            let y = up, z = sin(angle) * radius
            return [cos(angle) * radius, y * cos(rest) - z * sin(rest), y * sin(rest) + z * cos(rest)]
        }
        if t < hold {
            // Drawn in, each in its turn.
            let start = 0.62 * b * hold, way = part(t, start, start + 0.38 * hold + 0.12 * c)
            guard way > 0, way < 1 else { return now }
            let near = pow(way, 2.2)
            now.at = round(2 * .pi * a + 4.5 * near, 0.92 + (1.5 + 2.4 * d) * (1 - near), (c - 0.5) * 3.4 * (1 - near))
            now.size = 0.17 * min(1, way * 5) * (1 - 0.6 * near)
        } else if t < burst {
            return now
        } else if t < dive + 0.4 {
            // Thrown out in every direction, some of them at the player.
            let since = t - burst, life: Float = 0.75 + 0.5 * b
            guard since < life else { return now }
            let go = out(since / life), flat = (c - 0.5) * 2
            now.at = round(2 * .pi * a + 0.7 * go, 0.95 + (1.2 + 3.8 * d) * go, flat * flat * flat * 3.6 * go)
            now.at.z += 5 * go * hash(i, 4)
            now.size = 0.19 * (1 - go * go) * (0.6 + 0.8 * b)
        } else if t < out {
            // In the tunnel, rushing past.
            guard i < 150 else { return now }
            let speed: Float = 9 + 9 * b, z = -12 + (d * 12 + (t - dive) * speed).truncatingRemainder(dividingBy: 12)
            now.at = [cos(2 * .pi * a) * (0.3 + 0.45 * c), sin(2 * .pi * a) * (0.3 + 0.45 * c), z - 0.8]
            now.size = 0.05 * ease(part(t, inside - 0.2, inside)) * ease((z + 12) / 4)
        } else {
            // Out again: a crown that turns round the Ring and goes back into it.
            let since = t - out, fall = 0.8 + 1.0 * b, home = ease((since - fall) / 0.55)
            guard home < 1 else { return now }
            let open = out(since / 0.7), radius = 0.95 + (0.32 + 0.85 * d * d) * open
            let angle = 2 * .pi * a + 5.5 * (1 - exp(-1.1 * since)) + 1.4 * home
            now.at = round(angle, radius + (0.97 - radius) * home, (c - 0.5) * 0.62 * open * (1 - home))
            now.size = 0.1 * min(1, since * 7) * (1 - home)
        }
        return now
    }
}

/// The Ring in the player's hand: a finger turns it any way at all, it keeps its swing, and goes back to its place once
/// it has been left alone.
struct RingHand {
    /// Added to how it stands.
    private(set) var turn = simd_quatf(ix: 0, iy: 0, iz: 0, r: 1)
    /// Radians a second, about the screen's own axes.
    private(set) var swing = SIMD3<Float>.zero
    private(set) var held = false
    /// How far it has been turned in all, by the finger and its swing: it clicks as it goes, like a dial.
    private(set) var travel: Float = 0
    static let notch: Float = .pi / 10
    private var alone: Float = 100
    /// How much nearer two fingers brought it, and what it was when they landed.
    private(set) var zoom: Float = 1
    private var pinched: (zoom: Float, aim: SIMD2<Float>)?
    /// Where the eye looks, off the middle of the Ring: it is an unit across, or nearly.
    private(set) var aim = SIMD2<Float>.zero
    static let nearest: Float = 3.4
    /// Seconds before it goes back: someone looking at it from near is given longer.
    private var wait: Float = RingHand.patience
    /// As near as it goes, or as far: one more step only stretches.
    var stretched: Bool { zoom > Self.nearest || zoom < 1 }
    /// How far it turns under a finger, radians a point; seconds before it goes back.
    static let grip: Float = 0.0105, patience: Float = 5, study: Float = 12

    var home: Bool { abs(turn.real) > 0.99999 && simd_length(swing) < 0.01 && abs(zoom - 1) < 0.01 }

    /// A finger moving right turns it about the vertical, moving down about the horizontal: what is under it follows,
    /// from near as from far.
    private func about(_ x: Float, _ y: Float) -> SIMD3<Float> { SIMD3(y, x, 0) * Self.grip / max(1, zoom) }

    private mutating func roll(_ by: SIMD3<Float>) {
        let angle = simd_length(by)
        guard angle > 1e-6 else { return }
        travel += angle
        turn = simd_normalize(simd_quatf(angle: angle, axis: by / angle) * turn)
    }

    mutating func drag(_ x: Float, _ y: Float) {
        (held, swing, alone) = (true, .zero, 0)
        roll(about(x, y))
    }

    mutating func release(_ x: Float, _ y: Float) {
        (held, alone) = (false, 0)
        wait = zoom > 1.05 ? Self.study : Self.patience
        swing = about(x, y)
        let speed = simd_length(swing)
        if speed > 14 { swing *= 14 / speed }
    }

    /// Two fingers, this many times further apart than when they landed, there: what is between them stays between
    /// them. `there` is measured as if nothing was near. Past either end it gives a little.
    mutating func pinch(_ by: Float, at there: SIMD2<Float> = .zero) {
        let from = pinched ?? (zoom, aim)
        pinched = from
        (held, swing, alone) = (true, .zero, 0)
        let asked = from.zoom * max(by, 0.01)
        zoom = asked > Self.nearest ? Self.nearest * (1.18 - 0.18 * exp(1 - asked / Self.nearest)) : asked < 1 ? 1 - 0.25 * (1 - asked) : asked
        aim = from.aim + there * (1 / from.zoom - 1 / zoom)
        rein()
    }

    /// Never further from the middle than coming nearer allows.
    private mutating func rein() {
        let most = max(0, 1 - 1 / zoom) * 1.3, far = simd_length(aim)
        if far > most { aim *= most / max(far, 1e-6) }
    }

    /// From near, one could be left looking through its hole at nothing: the eye keeps some of the Ring before it.
    /// `stands` is how the Ring stands, `wide` half of what the screen shows of it across.
    mutating func watch(_ dt: Float, stands: simd_quatf, wide: Float) {
        rein()
        guard zoom > 1.02 else { return }
        let across = stands.act([1, 0, 0]) * 0.93, along = stands.act([0, 0, 1]) * 0.93
        var best = SIMD2<Float>.zero, least = Float.infinity
        for k in 0..<48 {
            let turn = Float(k) / 48 * 2 * .pi, point = across * sin(turn) + along * cos(turn)
            let off = SIMD2(point.x, point.y) - aim, gap = simd_length(off)
            // The one facing us, and the lower one, when it is all the same.
            let cost = gap - point.z * 0.02 - point.y * -0.01
            if cost < least { (least, best) = (cost, off) }
        }
        let gap = simd_length(best), free = wide * 0.45
        if gap > free { aim += best / gap * (gap - free) * (1 - exp(-9 * dt)) }
    }

    mutating func unpinch() {
        pinched = nil
        release(0, 0)
    }

    mutating func step(_ dt: Float) {
        guard !held else { return }
        if stretched { zoom += (simd_clamp(zoom, 1, Self.nearest) - zoom) * (1 - exp(-11 * dt)) }
        roll(swing * dt)
        swing *= exp(-1.7 * dt)
        alone += dt
        if alone > wait { back(dt, 2.2 * RingShow.ease((alone - wait) / 1.2)) }
    }

    /// Towards its place, by the shorter way.
    mutating func back(_ dt: Float, _ rate: Float) {
        swing *= exp(-rate * dt)
        let near = turn.real < 0 ? simd_quatf(vector: -turn.vector) : turn
        turn = simd_slerp(near, simd_quatf(ix: 0, iy: 0, iz: 0, r: 1), 1 - exp(-rate * dt))
        zoom += (1 - zoom) * (1 - exp(-rate * dt))
        aim *= exp(-rate * dt)
    }
}
