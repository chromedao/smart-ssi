import Foundation
import simd

/// The show of the Ring and the way it turns: no jump, nothing out of bounds, and it always ends where it stands.
@main
struct CheckRing {
    static func main() {
        var failed = 0
        func check(_ name: String, _ good: Bool, _ more: String = "") { print(good ? "ok  " : "FAIL", name, more); if !good { failed += 1 } }
        let step: Float = 1 / 120
        let times = Array(stride(from: Float(0), to: RingShow.end + 0.1, by: step))

        var worst: (Float, Float) = (0, 0), lens: (Float, Float) = (0, 0), ok = true
        for (a, b) in zip(times, times.dropFirst()) {
            let x = RingShow.at(a), y = RingShow.at(b)
            ok = ok && [x.scale, x.light, x.pace, x.far, x.past, x.lens, x.white, x.glow, x.tunnel].allSatisfy { $0.isFinite && $0 >= 0 } && x.white <= 1 && x.lens < 120
            // The cut to the way out hides behind the white; the burst is a burst.
            if a < RingShow.out, b >= RingShow.out { check("the cut is hidden by white", x.white > 0.9 && y.white > 0.9, "\(x.white) \(y.white)"); continue }
            let angle = 2 * acos(min(1, abs(simd_dot(x.turn.vector, y.turn.vector))))
            if angle > worst.0 { worst = (angle, a) }
            if abs(x.lens - y.lens) > lens.0 { lens = (abs(x.lens - y.lens), a) }
        }
        check("every number holds", ok)
        check("the Ring never jumps", worst.0 < 0.5, "\(worst.0) rad at \(worst.1)")
        check("nor does the lens", lens.0 < 4, "\(lens.0) at \(lens.1)")
        let last = RingShow.at(RingShow.end - 0.001), still = RingShow.at(-1)
        check("it ends as it stands", abs(simd_dot(last.turn.vector, still.turn.vector)) > 0.99999 && abs(last.scale - 1) < 0.01 && abs(last.light - 1) < 0.03
              && abs(last.far - 1) < 0.001 && abs(last.lens - still.lens) < 0.01 && last.white < 0.01 && last.glow < 0.01, "\(last)")
        check("dark just before the burst", RingShow.at(1.36).light == 0)
        check("through the Ring before the way out", RingShow.at(3.4).far < 0.001 && RingShow.at(3.4).past > 0.3 && RingShow.at(3.4).tunnel == 1)

        var far: Float = 0, big: Float = 0, sane = true
        for t in times { for i in 0..<RingShow.glyphs {
            let s = RingShow.spark(i, t)
            sane = sane && (0..<36).contains(s.glyph) && (0..<3).contains(s.shade) && s.size.isFinite && s.size >= 0
            (far, big) = (max(far, simd_length(s.at)), max(big, s.size))
        } }
        check("the glyphs stay in the picture", sane && far < 16 && big < 0.3, "\(far) \(big)")
        check("none is left at the end", (0..<RingShow.glyphs).allSatisfy { RingShow.spark($0, RingShow.end - 0.02).size < 0.001 })

        // In the hand.
        var hand = RingHand()
        for _ in 0..<10 { hand.drag(30, 0) }
        check("it clicks as it turns", Int(hand.travel / RingHand.notch) == 10, "\(hand.travel / RingHand.notch)")
        hand = RingHand()
        hand.drag(100, 0)
        check("what is under the finger follows, to the right", hand.turn.act([0, 0, 1]).x > 0.8)
        hand = RingHand(); hand.drag(0, 100)
        check("and down", hand.turn.act([0, 0, 1]).y < -0.8)
        hand = RingHand()
        for _ in 0..<60 { hand.drag(0, 10) }
        check("all the way over", abs(hand.turn.angle.truncatingRemainder(dividingBy: 2 * .pi)) > 0 && hand.turn.vector.x.isFinite)
        var seen: Set<Int> = []
        hand = RingHand()
        for k in 0..<4000 {
            hand.drag(sin(Float(k) * 0.013) * 14, cos(Float(k) * 0.021) * 14)
            let axis = hand.turn.act([0, 1, 0])
            seen.insert((axis.x > 0 ? 1 : 0) + (axis.y > 0 ? 2 : 0) + (axis.z > 0 ? 4 : 0))
        }
        check("its hole can look every way", seen.count == 8, "\(seen.count) of 8")
        hand.release(2000, -900)
        check("a throw is not mad", simd_length(hand.swing) <= 14.001)
        let before = hand.turn
        hand.step(step)
        check("it keeps its swing", abs(simd_dot(before.vector, hand.turn.vector)) < 0.9999)
        for _ in 0..<Int(4 / step) { hand.step(step) }
        check("it waits before going back", !hand.home)
        for _ in 0..<Int(6 / step) { hand.step(step) }
        check("then it is back", hand.home, "\(hand.turn)")
        hand = RingHand()
        hand.pinch(1.5); hand.pinch(2)
        check("two fingers bring it nearer", abs(hand.zoom - 2) < 0.001, "\(hand.zoom)")
        hand.unpinch(); hand.pinch(1.2)
        check("and nearer again from there", abs(hand.zoom - 2.4) < 0.001, "\(hand.zoom)")
        hand.drag(100, 0)
        check("near, a finger turns it finely", abs(hand.travel - 100 * RingHand.grip / 2.4) < 0.001)
        hand.pinch(50)
        check("it does not come through the glass", hand.stretched && hand.zoom < RingHand.nearest * 1.2, "\(hand.zoom)")
        hand.unpinch()
        for _ in 0..<Int(1 / step) { hand.step(step) }
        check("it settles as near as it goes", abs(hand.zoom - RingHand.nearest) < 0.01, "\(hand.zoom)")
        for _ in 0..<Int(9 / step) { hand.step(step) }
        check("it leaves time to look", abs(hand.zoom - RingHand.nearest) < 0.01)
        for _ in 0..<Int(7 / step) { hand.step(step) }
        check("then it is whole again", hand.home, "\(hand.zoom)")
        hand.pinch(2, at: [0.6, -0.4])
        check("it comes near where the fingers are", simd_length(hand.aim - [0.3, -0.2]) < 0.001, "\(hand.aim)")
        hand.unpinch(); hand = RingHand(); hand.pinch(2.6); hand.unpinch()
        var empty: Float = 0
        for k in 0..<3000 {
            hand.drag(sin(Float(k) * 0.013) * 3, cos(Float(k) * 0.021) * 3)
            hand.watch(step, stands: hand.turn, wide: 1.25 / hand.zoom)
            guard k > 60 else { continue }
            let near = (0..<96).map { k -> Float in
                let turn = Float(k) / 96 * 2 * .pi, point = hand.turn.act([sin(turn), 0, cos(turn)]) * 0.93
                return simd_length(SIMD2(point.x, point.y) - hand.aim)
            }.min() ?? 9
            empty = max(empty, near / (1.25 / hand.zoom))
        }
        check("from near there is always some of it to see", empty < 0.8, "\(empty)")
        hand = RingHand()
        hand.pinch(0.2)
        check("it is never small", hand.zoom > 0.5 && hand.stretched)
        hand.unpinch()
        for _ in 0..<Int(1 / step) { hand.step(step) }
        check("it comes back from there", abs(hand.zoom - 1) < 0.01, "\(hand.zoom)")
        exit(failed == 0 ? 0 : 1)
    }
}
