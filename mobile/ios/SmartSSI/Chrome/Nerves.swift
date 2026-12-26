import Foundation
import simd

// What the Chrome feels in the hand, in pure numbers: ChromeFigure lays them on the body. Tested by Tests/nerves.sh.

private func two(_ a: Float, _ b: Float) -> SIMD2<Float> { SIMD2(a, b) }
private func three(_ a: Float, _ b: Float, _ c: Float) -> SIMD3<Float> { SIMD3(a, b, c) }
private func smooth(_ t: Float) -> Float { let t = min(1, max(0, t)); return t * t * (3 - 2 * t) }

/// Where a finger lands on it. `left` is the Chrome's own.
enum Zone: Equatable {
    case head, belly
    case hand(left: Bool), leg(left: Bool)
}

/// On its feet, or not: the phone is the floor. `side` is how far it leans, radians, positive with the right edge low.
struct Balance {
    enum State { case standing, falling, down, rising }
    enum Event { case slipped, landed, up }

    /// Beyond this it slides, beyond that it cannot hold.
    static let slip: Float = 0.15, spill: Float = 0.6
    private static let drop: Float = 0.46, rise: Float = 1.05

    private(set) var state = State.standing
    /// Radians toward the low side, metres toward it, and 0 on its feet to 1 on its bottom.
    private(set) var lean: Float = 0, slide: Float = 0, sit: Float = 0
    /// How hard it fights for its balance, 0 to 1.
    private(set) var panic: Float = 0
    /// The steps it takes on the way, in radians of a stride.
    private(set) var stride: Float = 0
    private var leanSpeed: Float = 0, slideSpeed: Float = 0
    private var clock: Float = 0, over: Float = 0, toward: Float = 1

    /// `reach`: how far it may go before the edge of the picture. `steady`: seen from close up, it only leans.
    mutating func step(_ dt: Float, side: Float, reach: Float, steady: Bool) -> Event? {
        let size = abs(side), sign: Float = side < 0 ? -1 : 1
        var event: Event?
        clock += dt

        switch state {
        case .standing:
            over = size > Self.spill && !steady ? over + dt : 0
            if over > 0.28 { event = topple(sign) }
        case .falling:
            sit = min(1, clock / Self.drop)
            sit *= sit
            if clock >= Self.drop { (state, clock, sit) = (.down, 0, 1); event = .landed }
        case .down:
            // One small bounce, then it waits for the floor to be a floor again.
            sit = 1 - 0.09 * abs(sin(clock * 11)) * exp(-7 * clock)
            if clock > 1.5, size < 0.42 { (state, clock) = (.rising, 0) }
        case .rising:
            sit = 1 - smooth(clock / Self.rise)
            if clock >= Self.rise { (state, clock, sit) = (.standing, 0, 0); event = .up }
        }

        let feet = state == .standing
        let push = max(0, size - Self.slip)
        var wantLean = sign * min(0.2, size * 0.36), wantSlide = sign * min(reach, push * 1.15)
        if state == .falling { wantLean = toward * 0.3 }
        if state == .down || state == .rising { wantLean = side * 0.12 }
        if steady { (wantLean, wantSlide) = (wantLean * 0.5, 0) }
        // Heavy and a little loose: it goes past, and comes back.
        let slices = max(1, Int((dt * 120).rounded(.up))), h = dt / Float(slices)
        for _ in 0..<slices {
            leanSpeed += (52 * (wantLean - lean) - 6.4 * leanSpeed) * h
            lean += leanSpeed * h
            slideSpeed += (20 * (wantSlide - slide) - 7.5 * slideSpeed) * h
            slide += slideSpeed * h
        }
        if abs(slide) > reach { (slide, slideSpeed) = (max(-reach, min(reach, slide)), 0) }
        let fear: Float = feet ? min(1, push / 0.3 + abs(slideSpeed) * 0.5) : state == .falling ? 1 : 0
        panic += (fear - panic) * (1 - exp(-9 * dt))
        if feet { stride += (abs(slideSpeed) * 16 + panic * 6) * dt }
        return event
    }

    /// Down it goes, on that side.
    @discardableResult mutating func topple(_ sign: Float) -> Event? {
        guard state == .standing else { return nil }
        (state, clock, over, toward) = (.falling, 0, 0, sign)
        return .slipped
    }

    /// Off its feet or not steady yet: no time for anything else.
    var busy: Bool { state != .standing }
}

/// A finger that goes back and forth, not one that turns the Chrome round.
struct Rub {
    private var anchor: SIMD2<Float>?
    private var way = SIMD2<Float>.zero
    private var turns: [Double] = []

    mutating func start(_ point: SIMD2<Float>) { (anchor, way) = (point, .zero); turns.removeAll(keepingCapacity: true) }

    /// Points and seconds. True while it rubs.
    mutating func move(_ point: SIMD2<Float>, at time: Double) -> Bool {
        guard let from = anchor else { start(point); return false }
        let gone = point - from
        if simd_length(gone) > 9 {
            let now = simd_normalize(gone)
            if simd_dot(now, way) < -0.3 { turns.append(time) }
            (way, anchor) = (now, point)
        }
        turns.removeAll { time - $0 > 0.8 }
        return turns.count >= 2
    }
}

/// What its body does about it, over the way it stands.
struct Posture {
    /// Forward, turned, sideways.
    var torso = SIMD3<Float>.zero, head = SIMD3<Float>.zero
    /// Left, right.
    var armOut = SIMD2<Float>.zero, armTwist = SIMD2<Float>.zero, armAhead = SIMD2<Float>.zero, elbow = SIMD2<Float>.zero
    var leg = SIMD2<Float>.zero
    var shrug: Float = 0, squat: Float = 0, roll: Float = 0
}

/// Tickles, strokes, taps and dizziness.
struct Nerves {
    /// 0 to 1.
    private(set) var tickle: Float = 0, bliss: Float = 0, dizzy: Float = 0, rattle: Float = 0
    /// Seconds of laughing without a rest: too much, and its legs give way.
    private(set) var laughing: Float = 0
    static let helpless: Float = 3.2

    private var tickled: Float = 0, stroked: Float = 0, shaken: Float = 0, from: Float = 0
    /// Seconds into each short act, or -1.
    private var wave: Float = -1, nose: Float = -1, oof: Float = -1, kick: Float = -1
    private var waveLeft = true, kickLeft = true
    private var clock: Float = 0
    private var hits: Float = 0

    /// Rubbed there; `from` is the side the finger is on, -1 to 1.
    mutating func rub(_ zone: Zone, from side: Float) {
        from = side
        if zone == .head { stroked = 0.3 } else { tickled = 0.3 }
    }

    mutating func spin(_ much: Float) { dizzy = max(dizzy, min(1, much)) }
    /// Shaken with the phone, in g.
    mutating func shake(_ force: Float) { if force > 0.9 { shaken = 0.25 } }

    /// Tapped there. True when that was once too many.
    mutating func tap(_ zone: Zone) -> Bool {
        hits += 1
        switch zone {
        case .head: nose = 0
        case .belly: oof = 0
        case .hand(let left): (wave, waveLeft) = (0, left)
        case .leg(let left): (kick, kickLeft) = (0, left)
        }
        guard hits > 5 else { return false }
        hits = 2
        return true
    }

    /// Its legs gave way: the count starts again.
    mutating func collapse() { (laughing, dizzy) = (0, min(dizzy, 0.85)) }
    mutating func rest() { self = Nerves() }

    mutating func step(_ dt: Float) -> Posture {
        clock += dt
        (tickled, stroked, shaken) = (tickled - dt, stroked - dt, shaken - dt)
        tickle += ((tickled > 0 ? 1 : 0) - tickle) * (1 - exp(-(tickled > 0 ? 9 : 3.5) * dt))
        bliss += ((stroked > 0 ? 1 : 0) - bliss) * (1 - exp(-(stroked > 0 ? 5 : 2.5) * dt))
        rattle += ((shaken > 0 ? 1 : 0) - rattle) * (1 - exp(-(shaken > 0 ? 12 : 5) * dt))
        laughing = tickled > 0 ? laughing + dt : max(0, laughing - 1.5 * dt)
        dizzy = max(0, shaken > 0 ? min(1, dizzy + dt * 0.8) : dizzy - dt / 3.2)
        hits = max(0, hits - dt * 0.9)

        var p = Posture()
        // Bent over the finger, elbows in, wriggling away from it, on one foot then the other.
        let t = clock, giggle: Float = sin(t * 23)
        p.torso += three(0.24 + 0.05 * giggle, 0.12 * sin(t * 11), 0.1 * sin(t * 14) + 0.1 * from) * tickle
        p.head += three(-0.12 + 0.05 * giggle, 0.1 * sin(t * 9), 0.13 * sin(t * 12.5)) * tickle
        p.armAhead += two(-0.5 + 0.08 * giggle, -0.5 - 0.08 * giggle) * tickle
        p.elbow += two(-1.12 + 0.15 * sin(t * 19), -1.12 + 0.15 * sin(t * 17)) * tickle
        // Over the belly, to guard it.
        p.armTwist -= SIMD2(repeating: 0.85) * tickle
        p.armOut += SIMD2(repeating: 0.1 + 0.05 * giggle) * tickle
        p.shrug += 0.24 * tickle
        p.squat += (0.3 + 0.07 * giggle) * tickle
        p.leg += two(max(0, sin(t * 10)), max(0, -sin(t * 10))) * 0.4 * tickle
        p.roll += 0.05 * from * tickle

        // The head goes into the hand that strokes it.
        p.head += three(0.1, 0, -0.17 * from + 0.05 * sin(t * 2.6)) * bliss
        p.torso += three(0.03, 0, -0.04 * from + 0.025 * sin(t * 2.6)) * bliss
        p.shrug += 0.08 * bliss

        // The room goes round.
        let round = smooth(dizzy * 1.6)
        p.head += three(0.16 * cos(t * 4.6) + 0.06, 0, 0.22 * sin(t * 4.6)) * round
        p.torso += three(0.07 * cos(t * 4.6 - 0.7), 0, 0.1 * sin(t * 4.6 - 0.7)) * round
        p.roll += 0.05 * sin(t * 4.6 - 1.2) * round
        p.armOut += two(0.3 + 0.12 * sin(t * 4.6), 0.3 - 0.12 * sin(t * 4.6)) * round

        // Everything loose flies about.
        p.armOut += two(0.7 + 0.5 * sin(t * 31), 0.7 + 0.5 * sin(t * 27)) * rattle
        p.elbow += two(-0.5 + 0.4 * sin(t * 25), -0.5 + 0.4 * sin(t * 29)) * rattle
        p.head += three(0.1 * sin(t * 33), 0.12 * sin(t * 21), 0.14 * sin(t * 28)) * rattle
        p.squat += (0.22 + 0.16 * sin(t * 30)) * rattle

        func run(_ at: inout Float, for seconds: Float) -> Float? {
            guard at >= 0 else { return nil }
            at += dt / seconds
            if at >= 1 { at = -1; return nil }
            return at
        }
        if let u = run(&nose, for: 0.75) {
            // Back from the finger at once, then home, a little past it.
            let kick = exp(-5 * u) * sin(min(1, u * 9) * .pi / 2) * cos(u * 7)
            p.head += three(-0.3 * kick, 0, 0.05 * kick)
            p.torso += three(-0.09 * kick, 0, 0)
            p.armOut += SIMD2(repeating: 0.25 * max(0, kick))
        }
        if let u = run(&oof, for: 0.95) {
            let fold = sin(.pi * pow(u, 0.45))
            p.torso += three(0.36 * fold, 0, 0)
            p.head += three(-0.1 * fold, 0, 0)
            p.elbow += SIMD2(repeating: -1.35 * fold)
            p.armAhead += SIMD2(repeating: -0.42 * fold)
            p.armTwist -= SIMD2(repeating: 0.85 * fold)
            p.squat += 0.34 * fold
        }
        if let u = run(&wave, for: 2.1) {
            let up = smooth(u / 0.16) * smooth((1 - u) / 0.2), i = waveLeft ? 0 : 1
            p.armOut[i] += 1.3 * up
            p.armTwist[i] += 1.45 * up
            p.elbow[i] += (-1.35 + 0.42 * sin(u * 2.1 * 13)) * up
            p.torso.z += (waveLeft ? -0.05 : 0.05) * up
            p.head.z += (waveLeft ? 0.08 : -0.08) * up
        }
        if let u = run(&kick, for: 1.0) {
            let up = smooth(u / 0.18) * smooth((1 - u) / 0.35), i = kickLeft ? 0 : 1
            p.leg[i] += (0.95 + 0.12 * sin(u * 26)) * up
            p.armOut += SIMD2(repeating: 0.55 * up)
            p.torso.z += (kickLeft ? -0.1 : 0.1) * up
            p.roll += (kickLeft ? 0.035 : -0.035) * up
        }
        return p
    }
}

/// How the phone is held: its lean, less the way it has been held for a while.
struct Hold {
    private var rest: Float = 0
    private(set) var side: Float = 0

    /// `pull`: gravity along the width of the phone, in g.
    mutating func feel(_ pull: Float, _ dt: Float) {
        let raw = asin(min(1, max(-1, pull)))
        // Lying on a sofa, a slanted phone becomes the floor again; held straight, straight is the floor at once.
        rest += (raw - rest) * (1 - exp(-dt / (abs(raw) < 0.14 ? 0.8 : 9)))
        side += (raw - rest - side) * (1 - exp(-14 * dt))
    }
}
