import RealityKit
import SwiftUI

private let green = Color(red: 0, green: 1, blue: 0.255)

/// The player's real Ring: hold it to the phone and it wakes, once a day.
struct MyRingTab: View {
    @ObservedObject var rings: Rings
    @ObservedObject var account: HubAccount
    let front: Bool
    @StateObject private var stage = RingStage()
    @Environment(\.scenePhase) private var scene
    @Environment(\.accessibilityReduceMotion) private var reduceMotion
    /// The system's sheet has already come up by itself since the page was opened.
    @State private var listened = false
    @State private var losing = false
    @State private var giving = false

    var body: some View {
        let ring = rings.ring
        ZStack(alignment: .topLeading) {
            Color.black.ignoresSafeArea()
            GeometryReader { box in
                StageView(stage: stage, front: front)
                .opacity(stage.ready ? (ring?.blocked == true ? 0.45 : 1) : 0)
                .animation(.easeOut(duration: 0.5), value: stage.ready)
                .animation(.easeInOut(duration: 0.4), value: ring?.blocked)
                .gesture(stage.touch())
                // Touched, it plays its show again; touched during the show, it goes to the end.
                .onTapGesture {
                    if stage.showing { stage.skip() } else if ring.map({ rings.lit($0) && !$0.blocked }) == true { stage.connect() }
                }
                .onAppear { stage.aspect = Float(box.size.width / max(1, box.size.height)) }
                .onChange(of: box.size) { _, size in stage.aspect = Float(size.width / max(1, size.height)) }
            }
            .ignoresSafeArea()
            .accessibilityElement()
            .accessibilityLabel("The Chrome Ring, in 3D")
            .accessibilityHint("Drag to turn it any way, pinch to look closer.")
            VStack(alignment: .leading, spacing: 4) {
                HStack(alignment: .top) {
                    VStack(alignment: .leading, spacing: 4) {
                        Text("THE CHROME RING").font(.caption.monospaced()).foregroundStyle(green)
                        Text(ring.map { "Ring #\(String($0.number))" } ?? "My Ring")
                            .font(.largeTitle.monospaced().bold()).foregroundStyle(.white).contentTransition(.numericText())
                    }
                    Spacer(minLength: 12)
                    if let ring { menu(ring) }
                }
                if let all = rings.all, all.count > 1 { others(all) }
                Spacer()
                foot(ring)
            }
            .padding(20)
            .opacity(stage.showing || stage.near ? 0 : 1)
            .allowsHitTesting(!stage.showing && !stage.near)
            .animation(.easeInOut(duration: 0.45), value: stage.showing)
            .animation(.easeInOut(duration: 0.25), value: stage.near)
            .animation(.snappy(duration: 0.35), value: rings.all)
            .animation(.snappy(duration: 0.25), value: rings.notice)
        }
        .task(id: account.player?.ring) { await rings.refresh() }
        .onAppear { stage.asleep = false; stage.calm = reduceMotion }
        .onDisappear { stage.leave() }
        .onChange(of: reduceMotion) { _, calm in stage.calm = calm }
        .onChange(of: scene) { _, now in if now == .active { Task { await rings.refresh() } } }
        .toolbar(stage.showing ? .hidden : .visible, for: .tabBar)
        .onChange(of: light(ring), initial: true) { _, light in stage.light(light) }
        // The show waits for the Ring to be on stage, and for the system's sheet to be out of the way.
        .task(id: Moment(connected: rings.connected, open: stage.ready && scene == .active && !rings.reading && !rings.asking)) {
            guard rings.connected > celebrated, stage.ready, scene == .active, !rings.reading, !rings.asking else { return }
            let gone = Date().timeIntervalSince(rings.read)
            try? await Task.sleep(for: .seconds(max(0.45, 1.5 - gone)))
            guard !Task.isCancelled else { return }
            celebrated = rings.connected
            stage.connect()
        }
        // Someone who comes to this page has nothing to press: it listens at once, one time each visit.
        .onChange(of: front) { _, front in if !front { listened = false } }
        .onChange(of: scene) { _, now in if now == .background { listened = false } }
        .task(id: Visit(open: front && stage.ready && scene == .active, ring: ring.flatMap { $0.blocked ? nil : $0.number })) {
            guard !listened, front, stage.ready, scene == .active, account.signedIn, let ring, !ring.blocked, RingReader.available else { return }
            // A Ring that opened the app gives its link a moment later.
            try? await Task.sleep(for: .seconds(0.7))
            guard !Task.isCancelled else { return }
            listened = true
            guard Date().timeIntervalSince(rings.touched) > 10, !rings.busy, !rings.asking, !stage.showing, !losing, !giving else { return }
            rings.hold()
        }
        .sheet(isPresented: $rings.asking) { LinkRing(rings: rings) }
        .sheet(item: $rings.parting) { PartingCode(parting: $0) }
        .confirmationDialog("Block Ring #\(String(ring?.number ?? 0))?", isPresented: $losing, titleVisibility: .visible) {
            Button("Block it", role: .destructive) { rings.decide(.block) }
        } message: {
            Text("It stops waking, and nobody can take it. You can unblock it when you find it.")
        }
        .confirmationDialog("Give Ring #\(String(ring?.number ?? 0)) away?", isPresented: $giving, titleVisibility: .visible) {
            Button("Make a code") { rings.decide(.give) }
        } message: {
            Text("You get a code to hand over with it. The Ring stays yours until someone uses that code.")
        }
    }

    private struct Moment: Equatable { let connected: Int, open: Bool }
    @State private var celebrated = 0
    private struct Visit: Equatable { let open: Bool, ring: Int? }

    private func light(_ ring: RealRing?) -> RingStage.Light {
        guard let ring, !ring.blocked else { return .off }
        return rings.lit(ring) ? .awake : .asleep
    }

    private func menu(_ ring: RealRing) -> some View {
        Menu {
            if ring.blocked {
                Button("I found it: unblock", systemImage: "lock.open") { rings.decide(.unblock) }
            } else {
                if ring.giving {
                    Button("Keep it after all", systemImage: "arrow.uturn.backward") { rings.decide(.keep) }
                    Button("Make another code", systemImage: "gift") { giving = true }
                } else {
                    Button("Give it away", systemImage: "gift") { giving = true }
                }
                Button("I lost it: block", systemImage: "lock", role: .destructive) { losing = true }
            }
        } label: {
            Image(systemName: "ellipsis").font(.headline).foregroundStyle(.white)
                .frame(width: 44, height: 44).contentShape(Circle())
                .floating(tint: nil, plain: .white.opacity(0.1), in: Circle())
        }
        .disabled(rings.busy)
        .accessibilityLabel("Ring options")
    }

    private func others(_ all: [RealRing]) -> some View {
        ScrollView(.horizontal) {
            HStack(spacing: 8) {
                ForEach(all) { one in
                    let on = one.number == rings.ring?.number
                    Button("#\(String(one.number))") { rings.shown = one.number }
                        .font(.callout.monospaced()).foregroundStyle(on ? .black : .white)
                        .padding(.horizontal, 14).frame(minHeight: 44)
                        .background(on ? green : .white.opacity(0.1), in: Capsule())
                        .accessibilityAddTraits(on ? .isSelected : [])
                }
            }
        }
        .scrollIndicators(.hidden)
    }

    @ViewBuilder private func foot(_ ring: RealRing?) -> some View {
        VStack(spacing: 14) {
            if stage.failed { line("The Ring could not be drawn. It still works.") }
            if let notice = rings.notice { line(notice) } else if let words = words(ring) { line(words) }
            if !account.signedIn {
                button("SIGN IN", busy: account.signingIn) { account.signIn() }
            } else if RingReader.available, ring?.blocked != true {
                // Awake already or not: it connects, and plays its show, as often as the player likes.
                button("HOLD MY RING", busy: rings.busy) { rings.hold() }
            } else if rings.busy {
                ProgressView().tint(.white)
            }
        }
        .frame(maxWidth: .infinity)
    }

    private func words(_ ring: RealRing?) -> String? {
        guard let ring else {
            guard account.signedIn, rings.all != nil else { return nil }
            return "Hold your Ring to the top of your iPhone. Have the code from its box ready."
        }
        if ring.blocked { return "Blocked. It wakes for nobody." }
        if ring.giving { return "Waiting for its next owner. It is still yours." }
        let days = ring.days == 1 ? "1 day" : "\(ring.days) days"
        return rings.lit(ring) ? "Connected. \(days) awake." : "Asleep. Hold it to the top of your iPhone to wake it."
    }

    private func line(_ text: String) -> some View {
        Text(text).font(.callout.monospaced()).foregroundStyle(.white.opacity(0.85)).multilineTextAlignment(.center)
            .fixedSize(horizontal: false, vertical: true).transition(.opacity)
    }

    private func button(_ title: String, busy: Bool, act: @escaping () -> Void) -> some View {
        Button(action: act) {
            ZStack {
                Text(title).opacity(busy ? 0 : 1)
                if busy { ProgressView().tint(.white) }
            }
            .font(.headline.monospaced()).foregroundStyle(.white)
            .frame(maxWidth: .infinity, minHeight: 56)
            .contentShape(Capsule())
            .floating(tint: green.opacity(0.4), plain: Color(red: 0, green: 0.42, blue: 0.13), in: Capsule())
        }
        .buttonStyle(.plain)
        .disabled(busy)
    }
}

/// A free Ring asks for the code of its box.
private struct LinkRing: View {
    @ObservedObject var rings: Rings
    @Environment(\.dismiss) private var dismiss
    @State private var code = ""
    @FocusState private var typing: Bool

    var body: some View {
        let ready = code.filter { $0.isLetter || $0.isNumber }.count == 10
        NavigationStack {
            Form {
                Section {
                    TextField("ABCDE-FGH23", text: $code)
                        .font(.title2.monospaced()).textInputAutocapitalization(.characters).autocorrectionDisabled()
                        .focused($typing).submitLabel(.done).onSubmit { if ready { rings.link(code) } }
                        .accessibilityLabel("Code")
                } header: {
                    Text("The code that came with it")
                } footer: {
                    if let notice = rings.notice { Text(notice).foregroundStyle(.red) } else { Text("It is on the card in the box. If someone gave you this Ring, ask them for the code.") }
                }
                Section {
                    Button { rings.link(code) } label: {
                        HStack { Text("Make it mine"); Spacer(); if rings.busy { ProgressView() } }
                    }
                    .disabled(!ready || rings.busy)
                }
            }
            .navigationTitle("This Ring is genuine")
            .navigationBarTitleDisplayMode(.inline)
            .toolbar { ToolbarItem(placement: .cancellationAction) { Button("Cancel") { rings.notice = nil; dismiss() } } }
        }
        .tint(green)
        .preferredColorScheme(.dark)
        .presentationDetents([.medium, .large])
        .onAppear { typing = true }
    }
}

/// The code to hand over with a Ring.
private struct PartingCode: View {
    let parting: Rings.Parting
    @Environment(\.dismiss) private var dismiss

    var body: some View {
        NavigationStack {
            Form {
                Section {
                    Text(parting.code).font(.title.monospaced().bold()).frame(maxWidth: .infinity).textSelection(.enabled)
                        .accessibilityLabel(parting.code.map(String.init).joined(separator: " "))
                    ShareLink(item: parting.code) { Label("Send the code", systemImage: "square.and.arrow.up") }
                } footer: {
                    Text("Give it with Ring #\(String(parting.number)), only to its next owner. It shows once. The Ring stays yours until the code is used, and you can change your mind before that.")
                }
            }
            .navigationTitle("The code for its next owner")
            .navigationBarTitleDisplayMode(.inline)
            .toolbar { ToolbarItem(placement: .confirmationAction) { Button("Done") { dismiss() } } }
        }
        .tint(green)
        .preferredColorScheme(.dark)
        .presentationDetents([.medium, .large])
    }
}
