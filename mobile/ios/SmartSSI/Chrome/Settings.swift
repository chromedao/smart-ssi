import SwiftUI

private let green = Color(red: 0, green: 1, blue: 0.255)

/// The player's account, what may ring the phone, and what is kept about them.
struct SettingsSheet: View {
    @ObservedObject var account: HubAccount
    @ObservedObject private var news = News.shared
    @Environment(\.dismiss) private var dismiss
    @State private var leaving = false

    private enum Page: Hashable { case delete }
    static let privacy = URL(string: "https://play.chromes.io/privacy")!

    var body: some View {
        NavigationStack {
            Form {
                if account.signedIn, account.player?.news == true { notifications }
                Section("Privacy") {
                    Link(destination: Self.privacy) {
                        Row(icon: "hand.raised", label: "Your privacy", line: "What is kept, why and for how long")
                    }
                    .accessibilityHint("Opens in Safari")
                }
                if account.signedIn {
                    Section {
                        Button { leaving = true } label: {
                            Row(icon: "rectangle.portrait.and.arrow.right", label: "Sign out", line: "Your badges stay on this phone")
                        }
                        .confirmationDialog("Sign out of the Hub on this iPhone?", isPresented: $leaving, titleVisibility: .visible) {
                            Button("Sign out", role: .destructive) { dismiss(); account.signOut() }
                        }
                        NavigationLink(value: Page.delete) {
                            Row(icon: "trash", label: "Delete my account", tint: .red)
                        }
                    } header: {
                        Text(account.player.map { "Signed in as \($0.name)" } ?? "Account").textCase(nil)
                    }
                }
            }
            // Held by the stack, not by the row: the goodbye stays when the account, and its row, are gone.
            .navigationDestination(for: Page.self) { _ in DeleteAccount(account: account, close: { dismiss() }) }
            .navigationTitle("Settings")
            .navigationBarTitleDisplayMode(.inline)
            .toolbar { ToolbarItem(placement: .confirmationAction) { Button("Done") { dismiss() } } }
        }
        .tint(green)
        .preferredColorScheme(.dark)
        .task { await news.renew(for: account) }
    }

    private var notifications: some View {
        Section {
            ForEach(Topic.allCases) { topic in
                Toggle(isOn: Binding(get: { news.topics.contains(topic) && !news.blocked }, set: { on in Task { await news.set(topic, on: on, for: account) } })) {
                    Text(topic.label)
                    Text(topic.line)
                }
                .disabled(news.busy || news.blocked)
            }
            if news.blocked {
                Button("Allow notifications in iPhone Settings") {
                    UIApplication.shared.open(URL(string: UIApplication.openNotificationSettingsURLString)!)
                }
            }
        } header: {
            Text("Notifications")
        } footer: {
            if let trouble = news.trouble { Text(trouble).foregroundStyle(.red) } else if news.blocked { Text("They are turned off for Chromes on this iPhone.") }
        }
    }
}

private struct Row: View {
    let icon: String
    let label: String
    var line: String?
    var tint: Color = .primary

    var body: some View {
        Label {
            VStack(alignment: .leading, spacing: 2) {
                Text(label).foregroundStyle(tint)
                if let line { Text(line).font(.subheadline).foregroundStyle(Color.secondary) }
            }
        } icon: {
            Image(systemName: icon).foregroundStyle(tint == .primary ? green : tint)
        }
        .contentShape(Rectangle())
    }
}

/// Says what goes and what stays, then deletes for good.
private struct DeleteAccount: View {
    @ObservedObject var account: HubAccount
    let close: () -> Void
    @State private var facts: HubAccount.BeforeDeleting?
    @State private var walletSaved = false
    @State private var asking = false
    @State private var busy = false
    @State private var trouble: String?
    /// The order left, and no answer came back: the account may be gone already.
    @State private var unsure = false
    /// Deleted; true when Apple's side is still for the player to cut.
    @State private var gone: Bool?

    var body: some View {
        Form {
            if let gone { goodbye(appleByHand: gone) } else { ask }
        }
        .navigationTitle(gone == nil ? "Delete my account" : "Account deleted")
        .navigationBarTitleDisplayMode(.inline)
        .navigationBarBackButtonHidden(busy || gone != nil)
        .interactiveDismissDisabled(busy)
        .task { await look() }
    }

    @ViewBuilder private var ask: some View {
        Section("Deleted now, for good") {
            Text("Your sign-in, here and on chromes.io")
            Text("Your name, runs, mark and equipment")
            Text("A Ring you earned in the Hub and have not received in your wallet")
            Text("Your Discord link, quest points and reviews")
            if account.player?.ring == true { Text("The link with your real Ring. Its code makes it yours again, or someone else's") }
        }
        Section {
            Text("The Chromes in your wallet")
            Text("The badges on this phone")
            Text("Bids, purchases and votes made with a wallet")
        } header: {
            Text("Not deleted")
        } footer: {
            Text("You remove a badge from the Badges tab.")
        }
        if facts?.walletKey == true {
            Section {
                Toggle("I have saved my wallet key", isOn: $walletSaved)
            } header: {
                Text("Save your wallet first")
            } footer: {
                Text("Your fingerprint opens a Solana wallet. Once the account is deleted, only its key can open it. In the Hub, open your profile, then Your sign-in, then Show my wallet key.")
            }
        }
        Section {
            if facts == nil, trouble != nil {
                Button("Try again") { Task { await look() } }
            } else {
                Button(role: .destructive) { asking = true } label: {
                    HStack {
                        Text("Delete my account")
                        Spacer()
                        if busy || facts == nil { ProgressView() }
                    }
                }
                .disabled(busy || facts == nil || (facts?.walletKey == true && !walletSaved))
                .confirmationDialog("Delete your account for good?", isPresented: $asking, titleVisibility: .visible) {
                    Button("Delete my account", role: .destructive) { Task { await delete() } }
                } message: {
                    Text("This cannot be undone.")
                }
            }
        } footer: {
            if let trouble { Text(trouble).foregroundStyle(.red) }
        }
    }

    @ViewBuilder private func goodbye(appleByHand: Bool) -> some View {
        Section {
            Text("Your account and everything listed with it are deleted.")
            if appleByHand {
                Text("One thing is left to you. In iPhone Settings, touch your name, then Sign in with Apple, and remove Chromes.")
            }
        }
        Section { Button("Done", action: close) }
    }

    private func look() async {
        guard facts == nil, gone == nil else { return }
        trouble = nil
        do { facts = try await account.beforeDeleting() } catch { trouble = account.words(error) }
    }

    private func delete() async {
        busy = true
        trouble = nil
        defer { busy = false }
        do {
            gone = try await account.delete(walletSaved: walletSaved)
        } catch HubAccount.Trouble.signedOut where unsure {
            gone = facts?.apple ?? false
        } catch {
            if error is URLError { unsure = true }
            trouble = account.words(error)
        }
    }
}
