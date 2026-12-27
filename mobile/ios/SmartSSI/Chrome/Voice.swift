import Foundation

/// What the Chrome says about it, without a word. In pure numbers: Touch plays it. Tested by Tests/nerves.sh.
struct Voice {
    enum Line: String, CaseIterable {
        case giggle, laugh, oh, whoa, ouch, mmm, hmph, dizzy

        /// Takes of it, Voice-giggle-1.m4a and on, from mobile/scripts/build-voice.py.
        var takes: Int {
            switch self {
            case .giggle: 3
            case .laugh, .oh, .whoa, .ouch, .mmm: 2
            case .hmph, .dizzy: 1
            }
        }
        /// What may be cut short for what: it has only one mouth.
        fileprivate var weight: Int {
            switch self {
            case .ouch: 4
            case .hmph, .whoa: 3
            case .giggle, .laugh, .oh: 2
            case .mmm, .dizzy: 1
            }
        }
        /// Seconds of the longest take, then of silence before anything as light.
        fileprivate var lasts: (sound: Float, rest: Float) {
            switch self {
            case .giggle: (0.80, 0.12)
            case .laugh: (1.28, 0.10)
            case .oh: (0.43, 0.25)
            case .whoa: (0.87, 0.5)
            case .ouch: (0.38, 0.3)
            case .mmm: (1.26, 1.1)
            case .hmph: (0.39, 0.7)
            case .dizzy: (1.35, 0.8)
            }
        }
        /// Said with the lips closed.
        var hummed: Bool { self == .mmm || self == .hmph }
    }

    /// What the body feels, 0 to 1, and the seconds it has laughed.
    struct Mood { var tickle: Float = 0, laughing: Float = 0, bliss: Float = 0, dizzy: Float = 0, panic: Float = 0; var busy = false }

    private var line: Line?, left: Float = 0
    private var last: [Line: Int] = [:]
    /// Said once each time it starts, not all along.
    private var scared = false, giddy = false

    /// A take to play now, or nil: something that matters more is being said.
    mutating func say(_ new: Line) -> (line: Line, take: Int)? {
        if let line, left > 0, new.weight <= line.weight { return nil }
        (line, left) = (new, new.lasts.sound + new.lasts.rest)
        // Never the same take twice in a row.
        var take = Int.random(in: 1...new.takes)
        if take == last[new] { take = take % new.takes + 1 }
        last[new] = take
        return (new, take)
    }

    /// What goes on by itself while it is tickled, stroked, tilted or dizzy.
    mutating func step(_ dt: Float, _ mood: Mood) -> (line: Line, take: Int)? {
        left = max(0, left - dt)
        if mood.panic < 0.2 { scared = false }
        if mood.dizzy < 0.1 { giddy = false }
        if mood.tickle > 0.3 { return say(mood.laughing > 1.8 ? .laugh : .giggle) }
        if mood.panic > 0.55, !scared { scared = true; return say(.whoa) }
        if mood.bliss > 0.5 { return say(.mmm) }
        if mood.dizzy > 0.4, !mood.busy, !giddy, let said = say(.dizzy) { giddy = true; return said }
        return nil
    }
}
