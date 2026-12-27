import Foundation
import RealityKit
import simd

/// The Hub's Chrome (Chrome.usdz, built by mobile/scripts/build-chrome-usdz.py), posed by hand every frame:
/// it breathes, shifts its weight, looks at the player and reacts to them.
@MainActor
final class ChromeFigure {
    /// Stands on y = 0, centred, facing +z.
    let root = Entity()
    /// The body and what it rides, off the floor or leaning, on the turntable.
    private let carriage = Entity()
    private(set) var height: Float = 1.65
    /// The turntable: radians, positive toward the Chrome's left.
    var spin: Float = 0
    /// Where the player's finger is, seen from the Chrome's face (yaw, pitch), or nil.
    var finger: SIMD2<Float>?
    var calmBody = false
    /// How far the phone leans (radians, right edge low), how far there is to go, and whether it is seen from too close to fall.
    var side: Float = 0, reach: Float = 0.25, steady = false
    private(set) var balance = Balance()
    private(set) var nerves = Nerves()
    enum Feel { case slipped, landed, tickled, tapped(Zone), cross }
    var onFeel: ((Feel) -> Void)?
    private var voice = Voice()
    /// Says it, in that take; how loud it is right now comes back, 0 to 1, or nil once it is silent.
    var onSay: ((Voice.Line, Int) -> Void)?
    var heard: (() -> Float?)?
    private var hummed = false
    private var giggled: Float = 0
    /// Hip to knee, knee to ankle.
    private var thigh: Float = 0.35, shin: Float = 0.35

    private var face = Face()
    private var eyes = Eyes()
    private var seconds: Float = 0
    private var look = SIMD2<Float>(0, 0)
    private var hop: Float = -1

    private struct Joint {
        let index: Int
        let rest: Transform
        /// The parent's rest rotation in the skeleton, times the basis of the Hub's axes (x left, y up, z ahead).
        let frame: simd_quatf
    }

    private struct Shape { let index: Int; let muscle: Muscle }

    /// A piece of the face with its own shapes: the mouth, the brows, the teeth, each eyelid.
    private struct Feature {
        let set: Int
        var shapes: [Shape] = []
        /// Lid1, Lid2 and LidShut, for an eyelid.
        var lid: (right: Bool, steps: [Int])?
        /// ShutR and ShutL, on the head: the closed eye, smooth, over the hollow the open one sits in.
        var sockets: [(right: Bool, index: Int)] = []
    }

    private final class Part {
        let model: ModelEntity
        var transforms: [Transform]
        var joints: [String: Joint] = [:]
        var weights: BlendShapeWeightsComponent?
        var features: [Feature] = []
        init(_ model: ModelEntity) {
            self.model = model
            transforms = model.jointTransforms
        }
    }

    private var parts: [Part] = []

    /// A piece of the body a skin repaints, with its own graphite to go back to.
    private struct Cloth { let model: ModelEntity; let graphite: [Material]; let masks: [MaterialParameters.Texture?]; let painted: [Bool] }
    private var cloths: [Cloth] = []

    /// What it wears on its head: follows the head joint, in the skeleton's space.
    private let hat = Entity()
    private struct Neck { let part: Part; let path: [Int]; let undo: simd_float4x4 }
    private var neck: Neck?

    /// Changing: a turn on itself, and the new look appears while its back is to the player.
    private var turning: Float = -1
    private var change: (() -> Void)?
    private var grown: Float = 1
    private(set) var look3D: Look?
    /// Goes up with every look asked for: only the last one is put on.
    private var asked = 0
    /// The wings it flies with, the bicycle it rides.
    private(set) var kit: Kit?
    private var swap: (() -> Void)?
    private var askedGear = 0
    private(set) var wantedGear: Gear?
    /// Fingers round the grips open again once it is gone.
    private var gripping = false
    /// Where the hips are at rest.
    private var hips = SIMD3<Float>.zero
    /// What the joints did this frame, for the suit.
    private var moves: [String: simd_float4x4] = [:]
    private struct Limb { let name: String, path: [Int], undo: simd_float4x4 }
    private var limbs: [Limb] = []
    /// Lights a new accessory like the rest.
    var onNewPart: ((Entity) -> Void)?
    var onNewGear: ((Entity) -> Void)?

    enum Broken: Error { case noFigure }

    init() async throws {
        let body = try await Entity(named: "Chrome", in: .main)
        root.addChild(carriage)
        carriage.addChild(body)
        collect(body)
        guard !parts.isEmpty else { throw Broken.noFigure }
        let box = body.visualBounds(relativeTo: root)
        height = box.extents.y
        body.position -= [box.center.x, box.min.y, box.center.z]
        seatHat()
        findLimbs()
    }

    /// Puts a piece of gear on, or away with nil: it changes with the Chrome's back turned, like its looks.
    func take(_ gear: Gear?) async {
        guard gear != wantedGear else { return }
        askedGear += 1
        wantedGear = gear
        let mine = askedGear
        var next: Kit?
        if let gear {
            do { next = try await Garage.kit(gear) } catch { NSLog("[chrome] gear %@ failed: %@", gear.rawValue, String(describing: error)) }
        }
        guard mine == askedGear else { return }
        swap = { [weak self] in self?.ride(next) }
        kit?.leaving = true
        if calmBody {
            swap?()
            swap = nil
        } else if turning < 0 || turning > 0.5 { turning = 0 }
    }

    private func ride(_ next: Kit?) {
        if let old = kit {
            old.ground.removeFromParent()
            (old as? Wingsuit)?.suit.removeFromParent()
        }
        kit = next
        guard let next else { return }
        balance = Balance()
        nerves.rest()
        carriage.addChild(next.ground)
        next.ground.position = hips - (GearBook.shared?.rest ?? hips)
        next.ground.position.y = 0
        onNewGear?(next.ground)
        if let suit = (next as? Wingsuit)?.suit, let neck {
            neck.part.model.addChild(suit)
            suit.transform = Transform(matrix: toModel)
            onNewGear?(suit)
        }
    }

    /// The joints the suit sits on, each with its way down from the root.
    private func findLimbs() {
        guard let part = neck?.part else { return }
        let names = part.model.jointNames
        let wanted: Set = ["Pelvis", "Torso", "Arm_L", "Arm_R", "Forearm_L", "Forearm_R", "Hand_L", "Hand_R", "Thigh_L", "Thigh_R", "Shin_L", "Shin_R", "Foot_L", "Foot_R", "Head"]
        for name in names {
            let leaf = name.split(separator: "/").last.map(String.init) ?? name
            guard wanted.contains(leaf) else { continue }
            var path: [Int] = [], at = name
            while true {
                if let i = names.firstIndex(of: at) { path.insert(i, at: 0) }
                guard let cut = at.lastIndex(of: "/") else { break }
                at = String(at[..<cut])
            }
            let rest = path.reduce(matrix_identity_float4x4) { $0 * part.transforms[$1].matrix }
            limbs.append(Limb(name: leaf, path: path, undo: rest.inverse))
            if leaf == "Pelvis" {
                let here = part.model.transformMatrix(relativeTo: root) * rest
                hips = [here.columns.3.x, here.columns.3.y, here.columns.3.z]
            }
        }
        if let hip = place("Thigh_L"), let knee = place("Shin_L"), let ankle = place("Foot_L") {
            (thigh, shin) = (simd_distance(hip, knee), simd_distance(knee, ankle))
        }
    }

    /// Where a joint is now, on the stage.
    private func place(_ name: String) -> SIMD3<Float>? {
        guard let part = neck?.part, let limb = limbs.first(where: { $0.name == name }) else { return nil }
        let at = limb.path.reduce(matrix_identity_float4x4) { $0 * part.transforms[$1].matrix }.columns.3
        return part.model.convert(position: [at.x, at.y, at.z], to: nil)
    }

    /// What a finger touches there: `x` and `y` in metres, on the stage.
    func zone(at finger: SIMD2<Float>) -> Zone? {
        func far(_ a: SIMD3<Float>?, _ b: SIMD3<Float>?) -> Float {
            guard let a, let b else { return .infinity }
            let from = SIMD2(a.x, a.y), way = SIMD2(b.x, b.y) - from
            let t = min(1, max(0, simd_dot(finger - from, way) / max(1e-5, simd_length_squared(way))))
            return simd_distance(finger, from + way * t)
        }
        if simd_distance(finger, SIMD2(headCentre.x, headCentre.y)) < 0.36 { return .head }
        // What is under the finger, each with its own thickness.
        let found: [(Zone, Float)] = [
            (.belly, far(place("Pelvis"), place("Head")) - 0.17),
            (.hand(left: true), far(place("Forearm_L"), place("Hand_L")) - 0.12), (.hand(left: false), far(place("Forearm_R"), place("Hand_R")) - 0.12),
            (.leg(left: true), min(far(place("Thigh_L"), place("Shin_L")), far(place("Shin_L"), place("Foot_L"))) - 0.12),
            (.leg(left: false), min(far(place("Thigh_R"), place("Shin_R")), far(place("Shin_R"), place("Foot_R"))) - 0.12),
        ]
        guard let best = found.min(by: { $0.1 < $1.1 }), best.1 < 0 else { return nil }
        return best.0
    }

    /// The suit and its cloth go where the joints went.
    private func carryGear() {
        guard let kit, kit is Wingsuit, let part = neck?.part else { return }
        let back = toModel.inverse
        for limb in limbs {
            let posed = limb.path.reduce(matrix_identity_float4x4) { $0 * part.transforms[$1].matrix }
            moves[limb.name] = back * posed * limb.undo * toModel
        }
        kit.follow { moves[$0] ?? matrix_identity_float4x4 }
    }

    /// Off the floor, leaning, and centred on the turntable.
    private func placeCarriage() {
        guard let kit else {
            carriage.transform = .identity
            return
        }
        // It flies where the phone leans.
        let bank = kit.gear == .wingsuit ? -balance.lean * 1.6 * kit.hold : 0
        let turn = simd_quatf(angle: kit.tilt.y + bank, axis: [0, 0, 1]) * simd_quatf(angle: kit.tilt.x, axis: [1, 0, 0])
        // Wings turn about the hips, wheels about the ground.
        let pivot: SIMD3<Float> = kit.gear == .wingsuit ? hips : .zero
        carriage.orientation = turn
        carriage.position = pivot - turn.act(pivot) + [0, kit.lift, kit.gear.ahead * kit.hold]
    }

    /// Puts a Chrome's look on, or the graphite one back with nil. The first look is worn at once.
    func wear(_ look: Look?, turn: Bool, pop: Bool = false) async {
        asked += 1
        let mine = asked
        guard look != look3D else { return }
        let wanted = look?.pieces ?? []
        let pieces = await withTaskGroup(of: (Int, Entity?).self) { group in
            for (i, piece) in wanted.enumerated() {
                group.addTask { @MainActor in
                    do { return (i, try await Wardrobe.piece(piece)) } catch {
                        NSLog("[chrome] accessory %@ failed: %@", piece.model, String(describing: error))
                        return (i, nil)
                    }
                }
            }
            return await group.reduce(into: [Entity]()) { if let made = $1.1 { $0.append(made) } }
        }
        var coats: [[Material]] = []
        for cloth in cloths {
            var materials = cloth.graphite
            for i in materials.indices where look != nil && look?.bare != true && !cloth.painted[i] {
                do { materials[i] = try await Wardrobe.skin(look!, mask: cloth.masks[i]?.resource) } catch { NSLog("[chrome] skin failed: %@", String(describing: error)) }
            }
            coats.append(materials)
        }
        guard mine == asked else { return }
        change = { [weak self] in self?.dress(coats, pieces) }
        look3D = look
        if turn, !calmBody {
            if turning < 0 || turning > 0.5 { turning = 0 }
        } else {
            change?()
            change = nil
            // Tried on: it springs out of the head, without a turn.
            if !pop || calmBody { grown = 1 }
        }
    }

    private func dress(_ coats: [[Material]], _ pieces: [Entity]) {
        for (cloth, coat) in zip(cloths, coats) { cloth.model.model?.materials = coat }
        for old in Array(hat.children) { old.removeFromParent() }
        for piece in pieces {
            hat.addChild(piece)
            onNewPart?(piece)
        }
        grown = 0
    }

    /// The middle of its head, on the stage.
    var headCentre: SIMD3<Float> { hat.convert(position: [0, 0.68, 0], to: nil) }

    private func seatHat() {
        for part in parts {
            let names = part.model.jointNames
            guard let head = names.firstIndex(where: { $0 == "Head" || $0.hasSuffix("/Head") }) else { continue }
            var path: [Int] = [], at = names[head]
            while true {
                if let i = names.firstIndex(of: at) { path.insert(i, at: 0) }
                guard let cut = at.lastIndex(of: "/") else { break }
                at = String(at[..<cut])
            }
            let rest = path.reduce(matrix_identity_float4x4) { $0 * part.transforms[$1].matrix }
            neck = Neck(part: part, path: path, undo: rest.inverse)
            part.model.addChild(hat)
            return
        }
    }

    /// The accessories sit where they were fitted, then go wherever the head goes; new ones spring out of it.
    private func carryHat(_ dt: Float) {
        guard let neck else { return }
        grown = min(1, grown + dt / 0.42)
        let u = grown - 1, size = max(0.001, 1 + 2.2 * u * u * u + 1.2 * u * u)
        let centre: SIMD3<Float> = [0, 0.68, 0]
        let grow = Transform(scale: .init(repeating: size), translation: centre * (1 - size)).matrix
        let posed = neck.path.reduce(matrix_identity_float4x4) { $0 * neck.part.transforms[$1].matrix }
        hat.transform = Transform(matrix: posed * neck.undo * toModel * grow)
    }
    /// From the Hub's axes (y up) to those of the skeleton's own space (z up, as Blender made it).
    private let toModel = float4x4(simd_quatf(angle: .pi / 2, axis: [1, 0, 0]))

    private func collect(_ entity: Entity) {
        if let model = entity as? ModelEntity, model.model != nil {
            paint(model)
            if !model.jointNames.isEmpty { parts.append(rig(model)) }
        }
        for child in entity.children { collect(child) }
    }

    /// The Hub's satin graphite and green markings; eyes and teeth keep their paint.
    private func paint(_ model: ModelEntity) {
        guard var component = model.model else { return }
        var masks: [MaterialParameters.Texture?] = [], painted: [Bool] = []
        component.materials = component.materials.map { source in
            masks.append(nil)
            painted.append(true)
            guard var material = source as? PhysicallyBasedMaterial else { return source }
            if material.baseColor.texture != nil {
                material.roughness = 0.2
                return material
            }
            painted[painted.count - 1] = false
            masks[masks.count - 1] = material.emissiveColor.texture
            material.baseColor = .init(tint: .init(red: 0x3a / 255, green: 0x3c / 255, blue: 0x42 / 255, alpha: 1))
            material.metallic = 0.28
            material.roughness = 0.5
            if let mask = material.emissiveColor.texture {
                material.emissiveColor = .init(color: .black, texture: mask)
                material.emissiveIntensity = 1.7
            }
            material.faceCulling = .none
            return material
        }
        model.model = component
        cloths.append(Cloth(model: model, graphite: component.materials, masks: masks, painted: painted))
    }

    private func rig(_ model: ModelEntity) -> Part {
        let part = Part(model)
        let names = model.jointNames, rest = part.transforms
        var at: [String: Int] = [:]
        for (i, name) in names.enumerated() { at[name] = i }
        var world: [String: simd_float4x4] = [:]
        func worldOf(_ path: String) -> simd_float4x4 {
            if let known = world[path] { return known }
            var matrix = at[path].map { rest[$0].matrix } ?? matrix_identity_float4x4
            if let cut = path.lastIndex(of: "/") { matrix = worldOf(String(path[..<cut])) * matrix }
            world[path] = matrix
            return matrix
        }
        func place(_ leaf: String) -> SIMD3<Float> {
            guard let path = names.first(where: { $0.hasSuffix("/" + leaf) || $0 == leaf }) else { return .zero }
            let c = worldOf(path).columns.3
            return [c.x, c.y, c.z]
        }
        // The skeleton's own axes depend on the exporter: read them off the body.
        let toLeft = simd_normalize(place("Arm_L") - place("Arm_R"))
        let ahead = simd_normalize(simd_cross(toLeft, place("Head") - place("Pelvis")))
        let axes = simd_quatf(simd_float3x3(toLeft, simd_cross(ahead, toLeft), ahead))
        for (path, i) in at {
            let cut = path.lastIndex(of: "/")
            let parent = cut.map { simd_quatf(simd_float3x3(rotationOf: worldOf(String(path[..<$0])))) } ?? simd_quatf(ix: 0, iy: 0, iz: 0, r: 1)
            let leaf = cut.map { String(path[path.index(after: $0)...]) } ?? path
            part.joints[leaf] = Joint(index: i, rest: rest[i], frame: parent.inverse * axes)
        }

        if let mesh = model.model?.mesh {
            let component = BlendShapeWeightsComponent(weightsMapping: BlendShapeWeightsMapping(meshResource: mesh))
            for set in component.weightSet.indices {
                var feature = Feature(set: set)
                var steps: [String: Int] = [:]
                var right = false
                for (i, raw) in component.weightSet[set].weightNames.enumerated() {
                    var name = raw.split(separator: "/").last.map(String.init) ?? raw
                    if name.hasPrefix("Lid") {
                        right = name.hasSuffix("_R")
                        name = String(name.dropLast(2))
                        steps[name] = i
                    }
                    if name == "ShutR" || name == "ShutL" { feature.sockets.append((name == "ShutR", i)) }
                    if let muscle = Muscle.allCases.first(where: { String(describing: $0) == name }) {
                        feature.shapes.append(Shape(index: i, muscle: muscle))
                    }
                }
                if let a = steps["Lid1"], let b = steps["Lid2"], let c = steps["LidShut"] { feature.lid = (right, [a, b, c]) }
                part.features.append(feature)
            }
            if !part.features.isEmpty { part.weights = component }
        }
        #if DEBUG
        print("[chrome] part", model.name, model.parent?.name ?? "", "joints", names.count, "features", part.features.map { ($0.shapes.count, $0.lid?.right as Any) })
        #endif
        return part
    }

    /// The player touched the Chrome.
    func poke() {
        let look: Expression = [.surprise, .laugh, .wink, .grin].randomElement()!
        face.react(look, for: look == .wink ? 0.35 : 1.3)
        kit?.poke()
        if !calmBody, kit == nil { hop = 0 }
    }

    /// Tapped somewhere on its body.
    func tap(_ zone: Zone) {
        guard kit == nil else { return poke() }
        guard calmBody || !nerves.tap(zone) else {
            face.react(.cross, for: 2)
            onFeel?(.cross)
            say(.hmph)
            return
        }
        switch zone {
        case .head:
            face.react([.surprise, .wink, .grin].randomElement()!, for: 0.7)
            say(.oh)
        case .belly:
            let hurt = Bool.random()
            face.react(hurt ? .ouch : .laugh, for: 0.8)
            say(hurt ? .ouch : .giggle)
        case .hand: face.react(.grin, for: 2)
        case .leg:
            face.react(.surprise, for: 0.9)
            say(.oh)
        }
        onFeel?(.tapped(zone))
    }

    /// Rubbed there: a stroke on the head, a tickle anywhere else.
    func rub(_ zone: Zone, at x: Float) {
        if calmBody || kit != nil { return face.react(zone == .head ? .bliss : .laugh, for: 0.5) }
        nerves.rub(zone, from: min(1, max(-1, (x - root.position.x) / 0.18)))
    }

    /// Spun round and round, or shaken with the phone.
    func whirled() { if !calmBody, kit == nil { nerves.spin(0.9) } }
    func shaken(_ force: Float) { if !calmBody, kit == nil { nerves.shake(force) } }

    /// On its feet and calm, at once.
    func compose() { (balance, side) = (Balance(), 0); nerves.rest() }

    private func say(_ line: Voice.Line) { speak(voice.say(line)) }
    private func speak(_ said: (line: Voice.Line, take: Int)?) {
        guard let said else { return }
        hummed = said.line.hummed
        onSay?(said.line, said.take)
    }

    /// The mood that goes with what the body feels.
    private func feel(_ dt: Float) {
        // On wheels or in the air it only leans.
        let lean = calmBody ? 0 : kit == nil ? side : min(0.5, max(-0.5, side))
        let event = balance.step(dt, side: lean, reach: kit == nil ? reach : 0, steady: steady)
        if nerves.tickle > 0.3 {
            face.react(.giggle, for: 0.4)
            giggled += dt
            if giggled > 0.13 { giggled = 0; onFeel?(.tickled) }
        } else if nerves.bliss > 0.3 { face.react(.bliss, for: 0.35) }
        else if nerves.dizzy > 0.25, !balance.busy { face.react(.dizzy, for: 0.3) }
        else if kit == nil, balance.panic > 0.55 { face.react(.surprise, for: 0.3) }
        var fell = event
        // Laughing too long, or shaken too much, its legs give way.
        if !steady, nerves.laughing > Nerves.helpless || nerves.dizzy > 0.98 {
            fell = balance.topple(balance.lean < 0 ? -1 : 1) ?? event
            nerves.collapse()
        }
        switch fell {
        case .slipped: onFeel?(.slipped)
        case .landed:
            if nerves.tickle < 0.3 { face.react(.ouch, for: 0.9); say(.ouch) }
            onFeel?(.landed)
        case .up: face.react([.smirk, .laugh, .proud].randomElement()!, for: 1.5)
        case nil: break
        }
        speak(voice.step(dt, .init(tickle: nerves.tickle, laughing: nerves.laughing, bliss: nerves.bliss, dizzy: nerves.dizzy,
                                   panic: kit == nil ? balance.panic : 0, busy: balance.busy)))
    }

    #if DEBUG
    func wear(_ expression: Expression) { face.react(expression, for: 60) }
    #endif

    func greet() { face.react(.smile, for: 2.2) }

    func step(_ delta: Float) {
        let dt = min(delta, 0.1)
        seconds += dt
        // The player is ahead of the turntable: turned away, the Chrome looks back over its shoulder, as far as it can.
        let away = atan2(sin(spin), cos(spin))
        let facing = abs(away) < 0.6
        var want = SIMD2<Float>(0, 0)
        if let finger { want = finger - [away, 0] } else if abs(away) < 1.9 { want = [-away, 0] }
        want.x = min(0.62, max(-0.62, want.x))
        want.y = min(0.3, max(-0.35, want.y))
        look += (want - look) * (1 - exp(-(finger == nil ? 3.2 : 7) * dt))
        feel(dt)
        let felt = nerves.step(dt), sit = balance.sit, panic = balance.panic, stride = balance.stride
        face.step(dt, facing: facing, touched: finger != nil)
        face.speak(dt, hummed ? nil : heard?())
        eyes.step(dt, focus: want - look, held: finger != nil)
        if hop >= 0 {
            hop += dt / 0.55
            if hop >= 1 { hop = -1 }
        }

        let lively: Float = calmBody ? 0.25 : 1
        let breath = sin(face.breath)
        // Weight goes from one leg to the other, slowly and never quite evenly.
        let sway = (sin(seconds * 0.62) * 0.7 + sin(seconds * 0.37 + 1.3) * 0.3) * lively
        let drift = sin(seconds * 0.45 + 0.6) * lively
        let lean = sway * 0.016
        // A startle: up through the shoulders and back down, no more than the feet can hold.
        let jolt = hop < 0 ? 0 : sin(hop * .pi) * exp(-2 * hop)

        // On its bottom the legs lie ahead; half-way there the knees fold.
        let buckle = sin(sit * .pi), squat = felt.squat * (1 - sit)
        let thighs = -(squat + 1.42 * sit + 0.75 * buckle), knees = 2 * squat + 1.6 * buckle
        // The hips come down as far as the legs let them, and back so that they stay over the feet.
        let drop = thigh * (1 - cos(thighs)) + shin * (1 - cos(thighs + knees))
        let back = (thigh * sin(-thighs) + shin * sin(-thighs - knees)) * 0.6
        let upright = cos(away)

        kit?.step(dt, calm: calmBody)
        let free = kit?.free ?? (head: 1, chest: 1)
        for part in parts {
            pose(part, "Pelvis", turn(0, drift * 0.02, -lean * 0.8), shift: [lean * 0.76, -drop, -back])
            for side in ["_L", "_R"] {
                let s: Float = side == "_L" ? 1 : -1
                // The pelvis slides over the ankles: the legs lean back against it and the soles stay flat.
                let i = side == "_L" ? 0 : 1
                // Little steps on the way to the low side.
                let lift = (felt.leg[i] + panic * 0.5 * max(0, s * sin(stride))) * (1 - sit)
                pose(part, "Thigh" + side, turn(thighs - lift * 0.95, -drift * 0.02, lean * 0.8 - lean + s * 0.13 * sit))
                pose(part, "Foot" + side, turn((-thighs - knees) * (1 - sit) + lift * 0.2, 0, lean))
                // Straight, unless something bends them.
                let knee = turn(knees + lift * 1.6, 0, 0)
                pose(part, "Shin" + side, knee)
                pose(part, "KneeHelp" + side, simd_slerp(.identity, knee, 0.5))
                let swing = sin(seconds * 0.62 - 0.7 + s * 0.35) * lively
                // They beat the air to hold on, and catch the floor behind.
                let beat = panic * (0.85 + 0.4 * sin(stride * 1.4 + s))
                let ahead = -0.05 + 0.018 * swing + 0.012 * breath + felt.armAhead[i] + panic * 0.45 * sin(stride * 1.4 + s * 1.4) + 0.62 * sit
                let out = 0.012 * breath - 0.15 + 0.32 * jolt + felt.armOut[i] + beat + 0.42 * sit
                let arm = turn(ahead, s * felt.armTwist[i], s * out + lean * 0.6)
                pose(part, "Arm" + side, arm)
                pose(part, "ShoulderHelp" + side, simd_slerp(.identity, arm, 0.5))
                pose(part, "Clavicle" + side, turn(0, 0, s * (0.018 * breath + 0.16 * jolt + felt.shrug + 0.1 * panic)))
                let forearm = turn(min(0, -0.2 - 0.02 * swing - 0.5 * jolt + felt.elbow[i] - 0.3 * panic + 0.2 * sit), 0, 0)
                pose(part, "Forearm" + side, forearm)
                pose(part, "ForearmUpper" + side, forearm)
                pose(part, "ForearmMid" + side, forearm)
                pose(part, "ElbowHelp" + side, simd_slerp(.identity, forearm, 0.5))
                pose(part, "Hand" + side, turn(-0.05 * swing, 0, -s * 0.05))
                fold(part, "White" + side, closure(right: side == "_R"))
                pose(part, "Eye" + side, turn(0, eyes.yaw, 0))
                // Toward the nose the white bulges: the iris comes forward with it.
                pose(part, "Pupil" + side, turn(eyes.pitch, 0, 0), shift: [0, 0, 0.03 * max(0, -s * eyes.yaw)])
            }
            pose(part, "Torso", turn(-0.012 * breath - 0.05 * jolt + felt.torso.x - 0.2 * sit, look.x * 0.14 - drift * 0.02 + felt.torso.y, lean * 0.5 + felt.torso.z + balance.lean * 0.4 * upright),
                 gaze: turn(-0.012 * breath * free.chest, look.x * 0.14 * free.chest, 0))
            pose(part, "Neck", turn(0.006 * breath + look.y * 0.35, look.x * 0.36, 0), gaze: turn(look.y * 0.35 * free.head, look.x * 0.36 * free.head, 0))
            let head = turn(look.y * 0.65 + face[.Nod] + felt.head.x + 0.1 * sit, look.x * 0.5 + felt.head.y, -face[.Tilt] + sway * 0.012 + felt.head.z + balance.lean * 0.7 * upright)
            pose(part, "Head", head, gaze: simd_slerp(.identity, head, free.head))
            if kit != nil || gripping { for digit in Stance.digits { pose(part, digit, .identity) } }
            part.model.jointTransforms = part.transforms
            act(part)
        }
        gripping = kit != nil
        carryHat(dt)
        carryGear()
        placeCarriage()
        var whirl: Float = 0
        if turning >= 0 {
            turning += dt / 0.95
            if turning >= 0.5, let change { change(); self.change = nil }
            if turning >= 0.5, let swap { swap(); self.swap = nil }
            if turning >= 1 {
                turning = -1
                face.react(.smile, for: 1.8)
            } else {
                // Winds up a little the other way, whips round, settles.
                let t = turning, s = t * t * (3 - 2 * t)
                whirl = 2 * .pi * s - 0.35 * sin(.pi * min(1, t * 4)) * (t < 0.25 ? 1 : 0)
            }
        }
        // The whole of it tips toward the low side, about its feet.
        let tip = kit == nil ? felt.roll - balance.lean : kit?.gear == .bicycle ? -balance.lean * 0.4 : 0
        root.orientation = simd_quatf(angle: tip, axis: [0, 0, 1]) * simd_quatf(angle: spin + whirl, axis: [0, 1, 0])
        root.position.x = balance.slide
    }

    /// How far an eye is closed, 0 to 1: its own wink, and the blink of both.
    private func closure(right: Bool) -> Float {
        let own = min(1, max(0, face[right ? .LidR : .LidL]))
        return own + eyes.lid * (1 - own)
    }

    /// The lid lies down on the face as it closes: the eye flattens behind it, whole to Lid1, half at Lid2,
    /// and folds away once shut (the Hub's eyeDepth and foldEye).
    private func fold(_ part: Part, _ name: String, _ closure: Float) {
        guard let joint = part.joints[name] else { return }
        let depth = closure * 3 < 1 ? 1 : max(0, (3 - closure * 3) / 2)
        // The joint's own axis that looks ahead.
        let ahead = (joint.rest.rotation.inverse * joint.frame).act([0, 0, 1])
        part.transforms[joint.index].scale = closure >= 0.96 ? .init(repeating: 0.001) : joint.rest.scale * (1 - (1 - max(0.001, depth)) * ahead * ahead)
        part.transforms[joint.index].translation = joint.rest.translation + joint.frame.act([0, 0, -0.04 * (1 - depth)])
    }

    private func act(_ part: Part) {
        guard var component = part.weights else { return }
        for feature in part.features {
            var data = component.weightSet[feature.set]
            var open: Float = 1
            if let lid = feature.lid {
                let closure = closure(right: lid.right)
                open = 1 - closure
                // Straight lines between three steps follow the eyeball instead of cutting through it.
                let at = closure * 3
                data.weights[lid.steps[0]] = at < 1 ? at : max(0, 2 - at)
                data.weights[lid.steps[1]] = at < 1 ? 0 : at < 2 ? at - 1 : 3 - at
                data.weights[lid.steps[2]] = at < 2 ? 0 : at - 2
            }
            for socket in feature.sockets { data.weights[socket.index] = max(0, closure(right: socket.right) * 3 - 2) }
            for shape in feature.shapes { data.weights[shape.index] = face.weight(shape.muscle) * open }
            component.weightSet.set(data)
        }
        part.weights = component
        part.model.components.set(component)
    }

    /// Angles in the Hub's axes, applied x, then y, then z.
    private func turn(_ x: Float, _ y: Float, _ z: Float) -> simd_quatf {
        simd_quatf(angle: z, axis: [0, 0, 1]) * simd_quatf(angle: y, axis: [0, 1, 0]) * simd_quatf(angle: x, axis: [1, 0, 0])
    }

    /// `gaze` is what is left of the player's pull on a joint its gear holds.
    private func pose(_ part: Part, _ name: String, _ idle: simd_quatf, shift idleShift: SIMD3<Float> = .zero, gaze: simd_quatf = .identity) {
        guard let joint = part.joints[name] else { return }
        var rotation = idle, shift = idleShift
        if let kit, kit.hold > 0, let i = Stance.index[name] {
            rotation = simd_slerp(idle, gaze * kit.stance.turns[i], kit.hold)
            if i == 0 { shift += (kit.stance.hips - shift) * kit.hold }
        }
        part.transforms[joint.index].rotation = joint.frame * rotation * joint.frame.inverse * joint.rest.rotation
        part.transforms[joint.index].translation = joint.rest.translation + joint.frame.act(shift)
    }
}

private extension simd_quatf {
    static let identity = simd_quatf(ix: 0, iy: 0, iz: 0, r: 1)
}

private extension simd_float3x3 {
    init(rotationOf m: simd_float4x4) {
        func axis(_ c: SIMD4<Float>) -> SIMD3<Float> { simd_normalize([c.x, c.y, c.z]) }
        self.init(axis(m.columns.0), axis(m.columns.1), axis(m.columns.2))
    }
}
