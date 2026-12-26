import RealityKit
import Combine
import SwiftUI

/// What stands on a 3D stage, and what moves it at every frame.
@MainActor
protocol StageSet: AnyObject {
    var set: Entity { get }
    /// How it wants to be seen: the app's one camera takes its place and its lens.
    var camera: PerspectiveCamera { get }
    /// Loads everything into `set`, once.
    func build() async
    func step(_ dt: Float)
    var loading: Task<Void, Never>? { get set }
}

/// Where a tab wants the 3D picture. The app has a single one, handed to the tab in front: with one RealityView per tab,
/// all but the first often stayed empty, and a RealityView cannot move from one tab to another (seen on iOS 26.5).
struct StageView: UIViewRepresentable {
    let stage: any StageSet
    let front: Bool

    /// The 3D picture as it is now, on a clear background.
    static func photo(_ done: @escaping @MainActor (UIImage?) -> Void) { Screen.shared.photo(done) }

    /// The same, for whoever waits. Nothing when the picture does not come: the app may have left the screen.
    static func photo() async -> UIImage? {
        await withCheckedContinuation { waiting in
            var waiting: CheckedContinuation<UIImage?, Never>? = waiting
            func give(_ image: UIImage?) { waiting?.resume(returning: image); waiting = nil }
            photo { give($0) }
            Task { try? await Task.sleep(for: .seconds(3)); give(nil) }
        }
    }

    /// How many pixels a point has in the picture. Nil: as many as the phone.
    static func sharpness(_ scale: CGFloat?) { Screen.shared.sharpness(scale) }

    /// How tall the picture is at this very frame, in points: SwiftUI tells the end of an animation, not its way there.
    static var height: CGFloat { Screen.shared.height }

    func makeUIView(context: Context) -> Slot { Slot() }

    func updateUIView(_ slot: Slot, context: Context) {
        slot.waiting = front ? stage : nil
        slot.fill()
    }

    /// Holds the picture while its tab is in front, at its own size.
    final class Slot: UIView {
        fileprivate var waiting: (any StageSet)?

        fileprivate func fill() {
            if window != nil, let waiting { Screen.shared.show(waiting, in: self) }
        }

        override func didMoveToWindow() {
            super.didMoveToWindow()
            fill()
        }

        override func layoutSubviews() {
            super.layoutSubviews()
            for view in subviews { view.frame = bounds }
        }
    }
}

/// The app's only 3D picture: no camera, no augmented reality, a clear background.
@MainActor
private final class Screen {
    static let shared = Screen()

    private let view = ARView(frame: .zero, cameraMode: .nonAR, automaticallyConfigureSession: false)
    private let world = AnchorEntity(world: .zero)
    private let camera = PerspectiveCamera()
    private var stage: (any StageSet)?
    private var updates: (any Cancellable)?

    private init() {
        view.environment.background = .color(.clear)
        view.isOpaque = false
        view.backgroundColor = .clear
        view.renderOptions = [.disableMotionBlur, .disableDepthOfField, .disableCameraGrain, .disableHDR, .disableGroundingShadows, .disablePersonOcclusion, .disableFaceMesh]
        // The tab's own gestures get the touches.
        view.isUserInteractionEnabled = false
        world.addChild(camera)
        view.scene.addAnchor(world)
        updates = view.scene.subscribe(to: SceneEvents.Update.self) { [weak self] event in self?.step(Float(event.deltaTime)) }
    }

    func show(_ next: any StageSet, in slot: UIView) {
        if view.superview !== slot {
            slot.addSubview(view)
            view.frame = slot.bounds
        }
        guard stage !== next else { return }
        // Everything stays once it came; only the set of the tab in front is on.
        stage?.set.isEnabled = false
        next.set.isEnabled = true
        if next.set.parent == nil { world.addChild(next.set) }
        stage = next
        // Leaving the tab while it loads must not stop it halfway.
        if next.loading == nil { next.loading = Task { await next.build() } }
    }

    var height: CGFloat { view.bounds.height }

    func sharpness(_ scale: CGFloat?) { view.contentScaleFactor = scale ?? view.window?.screen.scale ?? 3 }

    func photo(_ done: @escaping @MainActor (UIImage?) -> Void) {
        view.snapshot(saveToHDR: false) { image in Task { @MainActor in done(image) } }
    }

    private func step(_ dt: Float) {
        guard let stage else { return }
        stage.step(dt)
        camera.camera = stage.camera.camera
        camera.transform = stage.camera.transform
    }
}
