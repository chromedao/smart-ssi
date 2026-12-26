import RealityKit
import UIKit
import simd

/// What the game lends a Chrome to go further with. Models, pictures and poses are the Hub's own, taken from its code
/// by mobile/scripts/build-gear.mjs.
enum Gear: String, Codable, CaseIterable, Identifiable {
    case wingsuit, bicycle
    var id: String { rawValue }
    var name: String { self == .wingsuit ? "Wingsuit" : "Bicycle" }

    /// Where to look, for a player who has not found it. The game does not name the bicycle before it is built.
    var clue: String { self == .wingsuit ? "It waits for you in the Hub." : "Something waits deep under the Hub." }
    var secret: Bool { self == .bicycle }

    @MainActor var picture: UIImage? {
        if let known = Self.pictures[self] { return known }
        let made = Bundle.main.url(forResource: "gear-" + rawValue, withExtension: "webp").flatMap { UIImage(contentsOfFile: $0.path) }
        Self.pictures[self] = made
        return made
    }
    @MainActor private static var pictures: [Gear: UIImage] = [:]

    /// The side to see it from, and how wide it is (metres).
    var spin: Float { self == .wingsuit ? 0.42 : 0.95 }
    var width: Float { self == .wingsuit ? 1.76 : 1.92 }
    /// How far to bring it on the turntable, so that its middle is on the axle.
    var ahead: Float { self == .wingsuit ? 0.06 : -0.19 }
    /// The middle of what there is to see, from the floor.
    var middle: Float { tall / 2 + (self == .wingsuit ? 0.06 : 0) }
    /// From its lowest point to the top of a hat.
    var tall: Float { self == .wingsuit ? 1.96 : 1.76 }
}

/// How the game holds the body: each joint's turn from the rest pose, in the Hub's axes, seen from its parent.
struct Stance {
    static let joints: [String] = {
        let sides = ["Thigh", "KneeHelp", "Shin", "Foot", "Arm", "ShoulderHelp", "Clavicle", "Forearm", "ForearmUpper", "ForearmMid", "ElbowHelp", "Hand"]
        return ["Pelvis", "Torso", "Neck", "Head"] + ["_L", "_R"].flatMap { side in sides.map { $0 + side } } + digits
    }()
    static let digits: [String] = ["L", "R"].flatMap { side in
        ["Thumb", "Index", "Middle", "Ring", "Little"].flatMap { finger in (1...3).map { "\(finger)_\(side)_0\($0)" } }
    }
    static let index = Dictionary(uniqueKeysWithValues: joints.enumerated().map { ($1, $0) })

    var turns = [simd_quatf](repeating: simd_quatf(ix: 0, iy: 0, iz: 0, r: 1), count: joints.count)
    /// Where the hips are, from where they are at rest.
    var hips = SIMD3<Float>.zero

    /// A step from one pose to another, written over this one.
    mutating func set(from a: Stance, to b: Stance, _ t: Float) {
        for i in turns.indices { turns[i] = simd_slerp(a.turns[i], b.turns[i], t) }
        hips = a.hips + (b.hips - a.hips) * t
    }
}

/// Gear.json, read once.
struct GearBook {
    private struct Pose: Decodable { let hips: [Float], turns: [String: [Float]] }
    private struct Page: Decodable { let rest: [Float], glide: [Pose], ride: [Pose], digits: [String: [Float]], links: Int, teeth: Int, steps: Int }

    /// Under the wings: turning right, straight on, turning left.
    let glide: [Stance]
    /// Through one turn of the cranks.
    let ride: [Stance]
    let links: Int, teeth: Int, chains: Int
    /// The hips at rest, where the game has them.
    let rest: SIMD3<Float>

    static let shared: GearBook? = {
        guard let url = Bundle.main.url(forResource: "Gear", withExtension: "json"), let data = try? Data(contentsOf: url),
              let page = try? JSONDecoder().decode(Page.self, from: data) else {
            NSLog("[chrome] the gear has no poses")
            return nil
        }
        return GearBook(page)
    }()

    private init(_ page: Page) {
        let home = SIMD3<Float>(page.rest[0], page.rest[1], page.rest[2])
        func stance(_ pose: Pose, _ more: [String: [Float]] = [:]) -> Stance {
            var made = Stance()
            for (name, q) in pose.turns.merging(more, uniquingKeysWith: { a, _ in a }) {
                if let i = Stance.index[name] { made.turns[i] = simd_quatf(ix: q[0], iy: q[1], iz: q[2], r: q[3]).normalized }
            }
            made.hips = SIMD3<Float>(pose.hips[0], pose.hips[1], pose.hips[2]) - home
            return made
        }
        rest = home
        glide = page.glide.map { stance($0) }
        ride = page.ride.map { stance($0, page.digits) }
        (links, teeth, chains) = (page.links, page.teeth, page.steps)
    }
}

/// A piece of gear on stage, and what it does to the one who uses it.
@MainActor
protocol Kit: AnyObject {
    var gear: Gear { get }
    /// Stands on the floor and turns with the Chrome.
    var ground: Entity { get }
    var stance: Stance { get }
    /// How much of the pose is on: 0 stands as usual.
    var hold: Float { get }
    /// The whole of it: how far off the floor, leaning ahead (x), and to its side (z).
    var lift: Float { get }
    var tilt: SIMD2<Float> { get }
    /// How much of the head and the chest still follows the player.
    var free: (head: Float, chest: Float) { get }
    /// Put on, or about to go.
    var leaving: Bool { get set }
    func poke()
    /// Before the body is posed.
    func step(_ dt: Float, calm: Bool)
    /// Once it is: `move` gives each joint's move from the rest pose, in the Hub's axes.
    func follow(_ move: (String) -> simd_float4x4)
}

@MainActor
enum Garage {
    private static var kept: [Gear: Entity] = [:]

    /// Reads the models ahead, when the player starts trying things on.
    static func open() async {
        _ = GearBook.shared
        for gear in Gear.allCases { _ = try? await model(gear) }
    }

    static func model(_ gear: Gear) async throws -> Entity {
        if let known = kept[gear] { return known.clone(recursive: true) }
        #if DEBUG
        let start = Date()
        defer { NSLog("[chrome] %@ read in %.0f ms", gear.rawValue, -start.timeIntervalSinceNow * 1000) }
        #endif
        let read = try await Entity(named: gear == .wingsuit ? "Wingsuit" : "Bicycle", in: .main)
        kept[gear] = read
        return read.clone(recursive: true)
    }

    static func kit(_ gear: Gear) async throws -> Kit {
        guard let book = GearBook.shared else { throw Wardrobe.Broken.noPicture }
        let model = try await model(gear)
        switch gear {
        case .bicycle: return try Bicycle(model, book)
        case .wingsuit: return try await Wingsuit(model, book)
        }
    }

    enum Broken: Error { case missing(String) }
    static func part(_ name: String, of model: Entity) throws -> Entity {
        guard let found = model.findEntity(named: name) else { throw Broken.missing(name) }
        return found
    }
}

private func ease(_ t: Float) -> Float { let k = min(1, max(0, t)); return k * k * (3 - 2 * k) }

/// The bicycle won under THE FALL, ridden on the spot.
@MainActor
final class Bicycle: Kit {
    let gear = Gear.bicycle
    let ground = Entity()
    private(set) var stance = Stance()
    private(set) var hold: Float = 0
    let lift: Float = 0
    private(set) var tilt = SIMD2<Float>(0, 0)
    let free: (head: Float, chest: Float) = (0.9, 0)
    var leaving = false

    private let book: GearBook
    private let front: Entity, rear: Entity, crank: Entity, pedals: [Entity], chains: [Entity]
    /// Each pedal from the axle, as the model came.
    private let reach: [SIMD3<Float>]
    /// Turns of the cranks.
    private var turned: Double = 0
    private var pace: Float = 0, push: Float = 0, clock: Float = 0

    init(_ model: Entity, _ book: GearBook) throws {
        self.book = book
        front = try Garage.part("Front", of: model)
        rear = try Garage.part("Rear", of: model)
        crank = try Garage.part("Crank", of: model)
        pedals = try (0...1).map { try Garage.part("Pedal\($0)", of: model) }
        chains = try (0..<book.chains).map { try Garage.part("Chain\($0)", of: model) }
        let axle = crank.position
        reach = pedals.map { $0.position - axle }
        ground.addChild(model)
        show()
    }

    func poke() { push = 1 }

    func step(_ dt: Float, calm: Bool) {
        hold = 1
        clock += dt
        push *= exp(-1.1 * dt)
        let wish: Float = calm ? 0 : 0.5 + 0.06 * sin(clock * 0.5) + 0.75 * push
        pace += (wish - pace) * (1 - exp(-1.8 * dt))
        turned = (turned + Double(pace * dt)).truncatingRemainder(dividingBy: 1)
        #if DEBUG
        // Development: `-crank 0.25` holds them there.
        if let held = UserDefaults.standard.string(forKey: "crank").flatMap(Double.init) { turned = held }
        #endif
        // From one pedal to the other.
        tilt.y = calm ? 0 : 0.014 * sin(Float(turned) * 2 * .pi + 0.6) * min(1, pace * 2)
        show()
    }

    private func show() {
        let turn = Float(turned), whole = turn * Float(book.ride.count), at = Int(whole) % book.ride.count
        stance.set(from: book.ride[at], to: book.ride[(at + 1) % book.ride.count], whole - Float(Int(whole)))
        let round = simd_quatf(angle: turn * 2 * .pi, axis: [1, 0, 0])
        crank.orientation = round
        let wheels = simd_quatf(angle: turn * 2 * .pi * Float(book.links) / Float(book.teeth), axis: [1, 0, 0])
        front.orientation = wheels
        rear.orientation = wheels
        for i in 0...1 {
            pedals[i].position = crank.position + round.act(reach[i])
            // The foot lets the pedal tip a little, as in the game.
            pedals[i].orientation = simd_quatf(angle: -0.24 + 0.17 * sin(turn * 2 * .pi + 0.0466) * (i == 0 ? 1 : -1), axis: [1, 0, 0])
        }
        let links = Double(turned) * Double(book.links) / 2
        let shown = Int((links - links.rounded(.down)) * Double(chains.count)) % chains.count
        for (i, chain) in chains.enumerated() where chain.isEnabled != (i == shown) { chain.isEnabled = i == shown }
    }

    func follow(_ move: (String) -> simd_float4x4) {}
}

/// The wingsuit, open in the wind: its hard parts sit on the joints, its cloth is stretched between them every frame
/// (the Hub's lib/world/wings.ts).
@MainActor
final class Wingsuit: Kit {
    let gear = Gear.wingsuit
    let ground = Entity()
    /// In the body's rest space: the figure sets it there.
    let suit = Entity()
    private(set) var stance = Stance()
    private(set) var hold: Float = 0
    private(set) var lift: Float = 0
    private(set) var tilt = SIMD2<Float>(0, 0)
    let free: (head: Float, chest: Float) = (0.8, 0.3)
    var leaving = false

    private static let bones = ["Pack": "Torso", "ArmL": "Arm_L", "ForeL": "Forearm_L", "ShinL": "Shin_L", "ArmR": "Arm_R", "ForeR": "Forearm_R", "ShinR": "Shin_R"]
    private let book: GearBook
    private let parts: [(entity: Entity, bone: String)]
    private let panels: [Panel]
    private let jets: [Entity]
    private var open: Float = 0, speed: Float = 0, clock: Float = 0, bank: Float = 0, gust: Float = 0, wait: Float = 0.12
    private var calm = false

    init(_ model: Entity, _ book: GearBook) async throws {
        self.book = book
        parts = try Self.bones.map { (try Garage.part($0.key, of: model), $0.value) }
        suit.addChild(model)
        let arm = try await Cloth.paint("WingArm"), legs = try await Cloth.paint("WingLegs")
        panels = [
            try Panel(columns: 48, rows: 14, cells: 8, puff: 0.021, bow: 0.05, turn: 1, legs: false),
            try Panel(columns: 48, rows: 14, cells: 8, puff: 0.021, bow: 0.05, turn: -1, legs: false),
            try Panel(columns: 36, rows: 12, cells: 6, puff: 0.018, bow: 0.03, turn: 1, legs: true),
        ]
        for panel in panels { suit.addChild(try await panel.entity(panel.legs ? legs : arm)) }
        jets = try await Cloth.jets()
        if let pack = parts.first(where: { $0.bone == "Torso" })?.entity { for jet in jets { pack.addChild(jet) } }
        stance = book.glide[1]
    }

    func poke() { gust = 1 }

    func step(_ dt: Float, calm: Bool) {
        self.calm = calm
        if !calm { clock += dt }
        wait = max(0, wait - dt)
        gust *= exp(-1.6 * dt)
        let wish: Float = leaving || wait > 0 ? 0 : 1
        // A spring with a little overshoot fills the cloth.
        for _ in 0..<2 {
            let h = min(dt, 0.05) / 2
            speed += ((wish - open) * 95 - speed * 13.5) * h
            open += speed * h
        }
        if open < 0 { (open, speed) = (0, max(0, speed)) }
        if calm { (open, speed) = (wish, 0) }
        hold += (wish - hold) * (1 - exp(-(leaving ? 11 : 6.5) * dt))
        if calm { hold = wish }
        let drift = calm ? 0 : 0.42 * sin(clock * 0.55) + 0.16 * sin(clock * 1.27 + 1) + gust * 0.9 * sin(clock * 5)
        bank += (drift - bank) * (1 - exp(-4 * dt))
        let side = min(1, max(-1, bank))
        stance.set(from: book.glide[1], to: book.glide[side < 0 ? 0 : 2], abs(side))
        lift = hold * (0.17 + (calm ? 0 : 0.028 * sin(clock * 1.15) + 0.05 * gust))
        tilt = [hold * (0.30 + (calm ? 0 : 0.03 * sin(clock * 0.8 + 0.4))), hold * side * -0.2]
    }

    func follow(_ move: (String) -> simd_float4x4) {
        for (part, bone) in parts { part.transform = Transform(matrix: move(bone)) }
        let thrust = min(1, max(0, (open - 0.35) * 1.8)) * (0.8 + 0.3 * gust)
        for (i, jet) in jets.enumerated() {
            jet.isEnabled = thrust > 0.02
            jet.scale = [0.8 + 0.25 * thrust, thrust * (0.17 + 0.03 * sin(clock * 61 + Float(i) * 8) + 0.02 * sin(clock * 97)), 0.8 + 0.25 * thrust]
        }
        drape(move)
    }

    /// Pins the cloth to the body as it stands now, and fills it.
    private func drape(_ move: (String) -> simd_float4x4) {
        let torso = move("Torso"), pelvis = move("Pelvis")
        func on(_ m: simd_float4x4, _ x: Float, _ y: Float, _ z: Float) -> SIMD3<Float> {
            let p = m * SIMD4<Float>(x, y, z, 1)
            return [p.x, p.y, p.z]
        }
        func way(_ c: SIMD4<Float>, _ s: Float) -> SIMD3<Float> { simd_normalize([c.x, c.y, c.z]) * s }
        let across = way(pelvis.columns.0, 1), down = way(pelvis.columns.1, -1), behind = way(pelvis.columns.2, -1)
        let tail = panels[2]
        for k in 0...1 {
            let s: Float = k == 0 ? 1 : -1, mark = k == 0 ? "_L" : "_R", wing = panels[k]
            let arm = move("Arm" + mark), fore = move("Forearm" + mark), hand = move("Hand" + mark), thigh = move("Thigh" + mark), shin = move("Shin" + mark)
            wing.lead[0] = on(torso, s * 0.135, 0.265, -0.035)
            wing.lead[1] = on(arm, s * 0.163, 0.233, -0.036)
            wing.lead[2] = on(arm, s * 0.254, 0.041, -0.032)
            wing.lead[3] = on(fore, s * 0.347, -0.203, -0.012)
            wing.lead[4] = on(hand, s * 0.356, -0.25, -0.012)
            wing.root[0] = wing.lead[0]
            wing.root[1] = on(torso, s * 0.115, 0.08, -0.03)
            wing.root[2] = on(pelvis, s * 0.125, -0.09, -0.03)
            wing.root[3] = on(thigh, s * 0.1825, -0.36, -0.027)
            wing.root[4] = on(thigh, s * 0.177, -0.55, -0.042)
            wing.root[5] = on(shin, s * 0.184, -0.723, -0.042)
            let grip = wing.lead[4], hem = wing.root[5]
            // Into a turn the outside wing takes more air.
            let fin = grip + down * (0.45 + 0.05 * s * bank) + across * (s * 0.06) + behind * 0.035
            wing.tip[0] = grip
            wing.tip[1] = grip + down * 0.17 + across * (s * 0.055) + behind * 0.02
            wing.tip[2] = fin
            wing.trail[0] = hem
            wing.trail[1] = hem + (fin - hem) * 0.34 - down * 0.135 + behind * 0.02
            wing.trail[2] = hem + (fin - hem) * 0.7 - down * 0.105 + behind * 0.03
            wing.trail[3] = fin
            let inside = [on(pelvis, s * 0.02, -0.235, -0.02), on(thigh, s * 0.0525, -0.36, -0.025), on(thigh, s * 0.08, -0.55, -0.04), on(shin, s * 0.112, -0.845, -0.04)]
            if k == 0 { tail.tip = inside } else { tail.root = inside }
        }
        let right = tail.root[3], left = tail.tip[3]
        tail.lead[0] = tail.root[0]
        tail.lead[1] = on(pelvis, 0, -0.241, -0.02)
        tail.lead[2] = tail.tip[0]
        tail.trail[0] = right
        tail.trail[1] = right + (left - right) * 0.28 - down * 0.015 + behind * 0.012
        tail.trail[2] = right + (left - right) * 0.5 - down * 0.105 + behind * 0.02
        tail.trail[3] = right + (left - right) * 0.72 - down * 0.015 + behind * 0.012
        tail.trail[4] = left
        for (k, panel) in panels.enumerated() { panel.fill(open: open, wind: calm ? 0 : 0.75 + 0.6 * gust, beat: clock, phase: Float(k) * 2.1) }
    }
}

/// A wing stretched on four curves: lead and trail (u), root and tip (v). Its last row is the clear edge.
@MainActor
private final class Panel {
    private struct Point { var position: SIMD3<Float>, normal: SIMD3<Float>, uv: SIMD2<Float> }

    let legs: Bool
    var lead: [SIMD3<Float>], trail: [SIMD3<Float>], root: [SIMD3<Float>], tip: [SIMD3<Float>]
    private let nu: Int, nv: Int, bow: Float, turn: Float
    private let us: [Float], vs: [Float], thick: [Float]
    private let mesh: LowLevelMesh
    private var curves: [[SIMD3<Float>]], middle: [SIMD3<Float>], normals: [SIMD3<Float>], skin: [SIMD3<Float>]
    private var shown = false
    private let model = Entity()

    init(columns: Int, rows: Int, cells: Int, puff: Float, bow: Float, turn: Float, legs: Bool) throws {
        (nu, nv, self.bow, self.turn, self.legs) = (columns, rows, bow, turn, legs)
        us = (0...columns).map { Float($0) / Float(columns) }
        // The clear edge starts on a row: it is cut there.
        vs = (0..<rows).map { Float($0) / Float(rows - 1) * 0.935 } + [1]
        let count = (columns + 1) * (rows + 1)
        lead = Array(repeating: .zero, count: legs ? 3 : 5)
        trail = Array(repeating: .zero, count: legs ? 5 : 4)
        root = Array(repeating: .zero, count: legs ? 4 : 6)
        tip = Array(repeating: .zero, count: legs ? 4 : 3)
        curves = [us, us, vs, vs].map { Array(repeating: .zero, count: $0.count) }
        middle = Array(repeating: .zero, count: count)
        normals = middle
        skin = middle
        var thick: [Float] = []
        for (i, u) in us.enumerated() {
            let cell = pow(abs(sin(.pi * Float(cells) * u)), 0.55), ends = min(1, 14 * u, 14 * (1 - u))
            for (j, v) in vs.enumerated() {
                // An aerofoil: fullest near the front, a blade at the back, shut all round.
                let shut: Float = i == 0 || i == columns || j == rows ? 0 : 1
                thick.append(shut * (0.0025 + puff * 2.6 * v.squareRoot() * pow(1 - v, 1.25) * (0.42 + 0.58 * cell) * ends))
            }
        }
        self.thick = thick

        var solid: [UInt32] = [], film: [UInt32] = []
        for face in 0..<2 {
            let out = (face == 0 ? 1 : -1) * turn > 0
            for i in 0..<columns {
                for j in 0..<rows {
                    let a = UInt32(face * count + i * (rows + 1) + j), b = a + UInt32(rows + 1)
                    let two = out ? [a, b, b + 1, a, b + 1, a + 1] : [a, b + 1, b, a, a + 1, b + 1]
                    if j == rows - 1 { film += two } else { solid += two }
                }
            }
        }
        let index = solid + film
        var plan = LowLevelMesh.Descriptor()
        plan.vertexCapacity = count * 2
        plan.indexCapacity = index.count
        plan.indexType = .uint32
        plan.vertexAttributes = [
            .init(semantic: .position, format: .float3, offset: MemoryLayout<Point>.offset(of: \.position)!),
            .init(semantic: .normal, format: .float3, offset: MemoryLayout<Point>.offset(of: \.normal)!),
            .init(semantic: .uv0, format: .float2, offset: MemoryLayout<Point>.offset(of: \.uv)!),
        ]
        plan.vertexLayouts = [.init(bufferIndex: 0, bufferStride: MemoryLayout<Point>.stride)]
        mesh = try LowLevelMesh(descriptor: plan)
        mesh.replaceUnsafeMutableIndices { raw in _ = raw.bindMemory(to: UInt32.self).update(fromContentsOf: index) }
        // It never leaves the body's reach.
        let room = BoundingBox(min: [-1.4, -1.6, -1], max: [1.4, 1.4, 1])
        mesh.parts.replaceAll([
            .init(indexOffset: 0, indexCount: solid.count, topology: .triangle, materialIndex: 0, bounds: room),
            .init(indexOffset: solid.count * 4, indexCount: film.count, topology: .triangle, materialIndex: 1, bounds: room),
        ])
    }

    func entity(_ paint: [Material]) async throws -> Entity {
        model.name = "Cloth"
        model.components.set(ModelComponent(mesh: try await MeshResource(from: mesh), materials: paint))
        model.isEnabled = false
        return model
    }

    /// Catmull-Rom through `through`, at the grid's own steps.
    private func sample(_ through: [SIMD3<Float>], _ at: [Float], _ out: Int) {
        let last = through.count - 1
        for (k, t) in at.enumerated() {
            let x = t * Float(last), i = min(Int(x), last - 1), f = x - Float(i)
            let b = through[i], c = through[i + 1]
            let a = i > 0 ? through[i - 1] : 2 * b - c, d = i + 2 <= last ? through[i + 2] : 2 * c - b
            let cubic = 3 * b - a - 3 * c + d, square = 2 * a - 5 * b + 4 * c - d
            curves[out][k] = 0.5 * (2 * b + (c - a) * f + square * f * f + cubic * f * f * f)
        }
    }

    private func normal(_ from: [SIMD3<Float>], _ i: Int, _ j: Int, _ sign: Float) -> SIMD3<Float> {
        let row = nv + 1
        let u = from[min(nu, i + 1) * row + j] - from[max(0, i - 1) * row + j], v = from[i * row + min(nv, j + 1)] - from[i * row + max(0, j - 1)]
        let n = simd_cross(u, v), size = simd_length(n)
        return size > 1e-9 ? n * (sign / size) : [0, 0, sign]
    }

    func fill(open: Float, wind: Float, beat: Float, phase: Float) {
        if shown != (open > 0.01) {
            shown = open > 0.01
            model.isEnabled = shown
        }
        guard shown else { return }
        sample(lead, us, 0)
        sample(trail, us, 1)
        sample(root, vs, 2)
        sample(tip, vs, 3)
        let full = min(1, open), row = nv + 1
        let a = curves[0][0], b = curves[0][nu], c = curves[1][0], d = curves[1][nu]
        for (i, u) in us.enumerated() {
            // It unrolls from the body out to the hand.
            let out = ease(full * 1.45 - 0.45 * u) * (1 + max(0, open - 1) * 0.25), belly = bow * sin(.pi * u) * full
            let from = curves[0][i], to = curves[1][i], wave = sin(.pi * min(1, u * 1.15 + 0.05)), fine = 0.008 * sin(u * 19 + beat * 23 + phase * 2)
            for (j, v) in vs.enumerated() {
                let sides = (1 - u) * curves[2][j] + u * curves[3][j]
                let corners = (1 - u) * (1 - v) * a + u * (1 - v) * b + (1 - u) * v * c + u * v * d
                let p = (1 - v) * from + v * to + sides - corners
                var at = from + (p - from) * out
                // Back is -z in the figure's space; the ripple runs down the chord and grows to the free edge.
                at.z -= belly * sin(.pi * v) + wind * v * v * wave * (0.011 * sin(v * 9 + u * 5 - beat * 31 + phase) + fine)
                middle[i * row + j] = at
            }
        }
        for i in 0...nu { for j in 0...nv { normals[i * row + j] = normal(middle, i, j, turn) } }
        let air = 0.25 + 0.75 * full, count = middle.count
        mesh.replaceUnsafeMutableBytes(bufferIndex: 0) { raw in
            let points = raw.bindMemory(to: Point.self)
            for face in 0..<2 {
                let side: Float = face == 0 ? 1 : -1
                for k in 0..<count { skin[k] = middle[k] + normals[k] * (side * thick[k] * air) }
                for i in 0...nu {
                    for j in 0...nv {
                        let k = i * row + j
                        points[face * count + k] = Point(position: skin[k], normal: normal(skin, i, j, turn * side), uv: [us[i], 1 - vs[j]])
                    }
                }
            }
        }
    }
}

/// What the wings are made of.
@MainActor
private enum Cloth {
    private static var known: [String: [Material]] = [:]

    /// The cloth, and the clear film along its edge.
    static func paint(_ name: String) async throws -> [Material] {
        if let ready = known[name] { return ready }
        func texture(_ file: String) async throws -> MaterialParameters.Texture {
            guard let url = Bundle.main.url(forResource: file, withExtension: "png") else { throw Wardrobe.Broken.noPicture }
            var fine = MaterialParameters.Texture.Sampler()
            fine.modify { $0.maxAnisotropy = 8; $0.mipFilter = .linear }
            return .init(try await TextureResource(contentsOf: url, options: .init(semantic: .color)), sampler: fine)
        }
        var cloth = PhysicallyBasedMaterial()
        cloth.baseColor = .init(tint: .white, texture: try await texture(name))
        cloth.emissiveColor = .init(color: .black, texture: try await texture(name + "Glow"))
        cloth.emissiveIntensity = 1.1
        cloth.roughness = 0.42
        cloth.metallic = 0.04
        cloth.faceCulling = .none
        var film = cloth
        film.blending = .transparent(opacity: 0.36)
        film.roughness = 0.2
        known[name] = [cloth, film]
        return [cloth, film]
    }

    /// The thrusters' breath: cones of light, bright at the nozzle.
    static func jets() async throws -> [Entity] {
        let sides = 14
        var points: [SIMD3<Float>] = [], uvs: [SIMD2<Float>] = [], index: [UInt32] = []
        for i in 0...sides {
            let a = Float(i) / Float(sides) * 2 * .pi
            points += [[0.018 * cos(a), 0, 0.018 * sin(a)], [0.002 * cos(a), -1, 0.002 * sin(a)]]
            uvs += [[0.5, 1], [0.5, 0]]
            if i < sides { let k = UInt32(i * 2); index += [k, k + 1, k + 3, k, k + 3, k + 2] }
        }
        var shape = MeshDescriptor(name: "Jet")
        shape.positions = .init(points)
        shape.textureCoordinates = .init(uvs)
        shape.primitives = .triangles(index)
        let mesh = try await MeshResource(from: [shape])
        let image = UIGraphicsImageRenderer(size: CGSize(width: 4, height: 64)).image { c in
            for y in 0..<64 {
                let k = pow(1 - CGFloat(y) / 63, 2)
                UIColor(red: 0.85 * k, green: 1, blue: 0.25 + 0.65 * k, alpha: 0.75 * k).setFill()
                c.fill(CGRect(x: 0, y: y, width: 4, height: 1))
            }
        }
        guard let picture = image.cgImage else { throw Wardrobe.Broken.noPicture }
        var light = UnlitMaterial()
        light.color = .init(tint: .white, texture: .init(try await TextureResource(image: picture, options: .init(semantic: .color))))
        light.blending = .transparent(opacity: 1.0)
        light.faceCulling = .none
        return [Float(1), -1].map { side in
            let jet = ModelEntity(mesh: mesh, materials: [light])
            jet.position = [side * 0.0908, 0.002, -0.0953]
            jet.orientation = simd_quatf(angle: side * 0.06, axis: [0, 0, 1])
            return jet
        }
    }
}
