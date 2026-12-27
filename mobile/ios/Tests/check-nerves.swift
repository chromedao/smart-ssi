import Foundation
import simd

@main enum Check {
    static var bad = 0
    static func check(_ ok: Bool, _ what: String) { print(ok ? "ok  " : "FAIL", what); if !ok { bad += 1 } }

    /// Runs it for a while, and says what happened.
    static func run(_ b: inout Balance, _ seconds: Float, side: Float, steady: Bool = false, dt: Float = 1 / 60) -> [Balance.Event] {
        var out: [Balance.Event] = [], t: Float = 0
        while t < seconds { if let e = b.step(dt, side: side, reach: 0.3, steady: steady) { out.append(e) }; t += dt }
        return out
    }

    static func main() {
        var b = Balance()
        check(run(&b, 5, side: 0).isEmpty && b.lean == 0 && b.slide == 0, "a level phone: it does not move")
        check(run(&b, 3, side: 0.35).isEmpty && b.slide > 0.1 && b.lean > 0.1 && b.panic > 0.4, "leaning right: it slides right, and fights")
        check(run(&b, 3, side: -0.35).isEmpty && b.slide < -0.1 && b.lean < -0.1, "and left")
        b = Balance()
        check(run(&b, 2, side: 0.9) == [.slipped, .landed] && b.sit > 0.98, "too far: it falls, once")
        check(run(&b, 6, side: 0.9).isEmpty && b.state == .down, "it stays down while the phone leans")
        check(run(&b, 3, side: 0) == [.up] && b.sit == 0 && !b.busy, "level again: it gets up")
        b = Balance()
        check(run(&b, 4, side: 1.2, steady: true).isEmpty && b.slide == 0, "close up: it never falls out of the picture")
        for dt: Float in [1 / 120, 1 / 60, 1 / 30, 0.1] {
            b = Balance(); var far: Float = 0, t: Float = 0
            while t < 4 { _ = b.step(dt, side: 1.4, reach: 0.3, steady: false); far = max(far, abs(b.slide)); t += dt }
            check(far <= 0.3 && abs(b.lean) < 0.7 && b.state == .down, "stable at \(Int(1 / dt)) pictures a second")
        }

        var r = Rub(), rubbed = false
        r.start(.zero)
        for i in 0..<40 { rubbed = r.move([Float(i) * 8, 0], at: Double(i) / 60) || rubbed }
        check(!rubbed, "a swipe turns the Chrome, it does not tickle")
        r.start(.zero); rubbed = false
        for i in 0..<60 { rubbed = r.move([30 * sin(Float(i) * 0.4), 4], at: Double(i) / 60) || rubbed }
        check(rubbed, "back and forth tickles")
        check(!r.move([30, 4], at: 9), "and stops with the finger")

        var n = Nerves()
        for _ in 0..<120 { n.rub(.belly, from: 0.5); _ = n.step(1 / 60) }
        check(n.tickle > 0.95 && n.laughing > 1.9 && n.bliss == 0, "rubbed on the belly: it laughs")
        for _ in 0..<90 { n.rub(.belly, from: 0.5); _ = n.step(1 / 60) }
        check(n.laughing > Nerves.helpless, "too long: its legs give way")
        n.collapse()
        n.rub(.belly, from: 0.5); _ = n.step(1 / 60)
        check(n.laughing < 0.1, "once, not again as soon as it is up")
        for _ in 0..<400 { _ = n.step(1 / 60) }
        let calm = n.step(1 / 60)
        check(n.tickle < 0.001 && n.laughing == 0 && simd_length(calm.torso) < 0.001 && calm.squat < 0.001, "then it calms down, back as it stood")
        for _ in 0..<60 { n.rub(.head, from: 0); _ = n.step(1 / 60) }
        check(n.bliss > 0.9 && n.tickle < 0.001, "stroked on the head: it does not laugh")
        n.rest()
        check((0..<5).allSatisfy { _ in !n.tap(.head) } && n.tap(.head), "six quick taps annoy it")
        n.rest()
        var angry = false
        for _ in 0..<10 { angry = n.tap(.belly) || angry; for _ in 0..<90 { _ = n.step(1 / 60) } }
        check(!angry, "a tap now and then does not")
        n.rest(); n.shake(0.3); _ = n.step(0.1)
        check(n.rattle == 0, "walking with the phone is not shaking it")
        for _ in 0..<80 { n.shake(2); _ = n.step(1 / 60) }
        check(n.dizzy > 0.9, "shaking it makes it dizzy")

        var h = Hold()
        for _ in 0..<60 { h.feel(0.7, 1 / 60) }
        check(h.side > 0.6, "leaning the phone is felt within a second")
        for _ in 0..<120 { h.feel(0, 1 / 60) }
        check(abs(h.side) < 0.03, "straight again, straight is straight")
        for _ in 0..<2400 { h.feel(0.7, 1 / 60) }
        check(abs(h.side) < 0.05, "held slanted for long, that is the floor")

        /// Seconds of one mood, and all it says.
        func said(_ v: inout Voice, _ seconds: Float, _ mood: Voice.Mood) -> [Voice.Line] {
            (0..<Int(seconds * 60)).compactMap { _ in v.step(1 / 60, mood)?.line }
        }
        var v = Voice()
        check(said(&v, 5, .init()).isEmpty, "left alone, it says nothing")
        let giggles = said(&v, 1.7, .init(tickle: 1, laughing: 0.5))
        check(giggles == [.giggle, .giggle], "tickled, it giggles, one after the other")
        check(said(&v, 3, .init(tickle: 1, laughing: 2.5)).allSatisfy { $0 == .laugh }, "for long, it laughs out loud")
        check(v.say(.ouch)?.line == .ouch, "a fall cuts a laugh short")
        check(v.say(.oh) == nil && v.say(.ouch) == nil, "but nothing cuts the ouch")
        v = Voice()
        check(said(&v, 6, .init(panic: 1)) == [.whoa], "held tilted, it cries out once, not all along")
        _ = said(&v, 1, .init())
        check(said(&v, 1, .init(panic: 1)) == [.whoa], "and again the next time")
        v = Voice()
        check(said(&v, 1, .init(dizzy: 0.9, busy: true)).isEmpty && said(&v, 4, .init(dizzy: 0.9)) == [.dizzy], "dizzy, it moans once, when it is on its feet")
        v = Voice()
        check(said(&v, 6, .init(bliss: 1)).count == 3, "stroked, it hums now and then")
        v = Voice()
        var takes: [Int] = []
        for _ in 0..<40 { if let one = v.say(.giggle) { takes.append(one.take) }; _ = said(&v, 1, .init()) }
        check(takes.count == 40 && zip(takes, takes.dropFirst()).allSatisfy { $0 != $1 } && Set(takes) == [1, 2, 3], "never the same laugh twice in a row")
        for line in Voice.Line.allCases {
            check((1...line.takes).allSatisfy { FileManager.default.fileExists(atPath: "SmartSSI/Chrome/Voice/Voice-\(line.rawValue)-\($0).m4a") }, "\(line.rawValue): its takes are there")
        }
        exit(bad == 0 ? 0 : 1)
    }
}
