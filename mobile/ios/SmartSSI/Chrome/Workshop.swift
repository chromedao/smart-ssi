import SwiftUI

/// A Chrome the player built from a blank one, with what their own Chromes unlock.
struct Creation: Codable, Identifiable, Equatable {
    var id = UUID()
    var fitting = Fitting()
}

/// The Chromes the player built. They live on this phone: neither the Hub nor the game knows them.
@MainActor
final class Workshop: ObservableObject {
    static let shared = Workshop()
    @Published private(set) var made: [Creation]
    @Published private var faces: [UUID: UIImage] = [:]

    private static var folder: URL { .applicationSupportDirectory.appending(path: "made") }
    private static var list: URL { folder.appending(path: "made.json") }
    private static func picture(_ id: UUID) -> URL { folder.appending(path: "\(id.uuidString).png") }

    private init() {
        let kept = (try? Data(contentsOf: Self.list)).flatMap { try? JSONDecoder().decode([Creation].self, from: $0) } ?? []
        // Left blank when the app was closed.
        made = kept.filter { !$0.fitting.untouched }
    }

    /// A blank one to build on: the same one until it is touched.
    func add() -> Creation {
        if let blank = made.first(where: { $0.fitting.untouched }) { return blank }
        let new = Creation()
        made.append(new)
        return new
    }

    func keep(_ id: UUID, _ fitting: Fitting) {
        guard let i = made.firstIndex(where: { $0.id == id }), made[i].fitting != fitting else { return }
        made[i].fitting = fitting
        write()
    }

    func remove(_ id: UUID) {
        made.removeAll { $0.id == id }
        faces[id] = nil
        try? FileManager.default.removeItem(at: Self.picture(id))
        write()
    }

    /// With the account.
    func wipe() {
        (made, faces) = ([], [:])
        try? FileManager.default.removeItem(at: Self.folder)
    }

    func face(_ id: UUID) -> UIImage? { faces[id] ?? UIImage(contentsOfFile: Self.picture(id).path) }

    func keep(_ id: UUID, face: UIImage) {
        guard made.contains(where: { $0.id == id }) else { return }
        faces[id] = face
        try? FileManager.default.createDirectory(at: Self.folder, withIntermediateDirectories: true)
        try? face.pngData()?.write(to: Self.picture(id), options: .atomic)
    }

    private func write() {
        do {
            try FileManager.default.createDirectory(at: Self.folder, withIntermediateDirectories: true)
            try JSONEncoder().encode(made).write(to: Self.list, options: .atomic)
        } catch { NSLog("[chrome] could not keep a creation: %@", String(describing: error)) }
    }
}

/// The colours of a body, small: a head over its shoulders.
struct Bust: View {
    let look: Look

    var body: some View {
        let skin = Color(uiColor: Tone(hex: look.skin).color), outfit = Color(uiColor: Tone(hex: look.outfit).color)
        ZStack {
            UnevenRoundedRectangle(topLeadingRadius: 17, bottomLeadingRadius: 5, bottomTrailingRadius: 5, topTrailingRadius: 17)
                .fill(outfit).strokeBorder(.white.opacity(0.18), lineWidth: 1).frame(width: 42, height: 19).offset(y: 17)
            Capsule().fill(Color(uiColor: Tone(hex: look.accent).color)).frame(width: 3, height: 10).offset(y: 18)
            RoundedRectangle(cornerRadius: 11).fill(skin).strokeBorder(.white.opacity(0.18), lineWidth: 1).frame(width: 25, height: 29).offset(y: -9)
        }
        .shadow(color: .black.opacity(0.2), radius: 1.5, y: 1)
    }
}

/// The soft background of a Chrome's picture.
struct Scenery: View {
    let backdrop: [String]

    var body: some View {
        if backdrop.count == 4 {
            MeshGradient(width: 2, height: 2, points: [[0, 0], [1, 0], [0, 1], [1, 1]], colors: backdrop.map { Color(uiColor: Tone(hex: $0).color) })
        } else {
            Color.black
        }
    }
}
