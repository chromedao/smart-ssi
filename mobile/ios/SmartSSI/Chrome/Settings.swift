import SwiftUI

private let green = Color(red: 0, green: 1, blue: 0.255)

/// What the rows of the Me tab open.
enum MePage: String, Identifiable {
    case news, privacy, phone, delete
    #if PROOFS
    case key
    #endif
    var id: String { rawValue }
}

struct MeSheet: View {
    let page: MePage
    @ObservedObject var account: HubAccount
    let model: BadgeModel
    @Environment(\.dismiss) private var dismiss

    var body: some View {
        NavigationStack {
            switch page {
            case .news: NewsPage(account: account).modifier(Titled(title: "Notifications", close: { dismiss() }))
            #if PROOFS
            case .privacy: words("Privacy", [
                ("When you prove a skill", "Chrome DAO receives only the facts you agree to share on the last screen. Never the passwords, the e-mail or the private data of the account you prove."),
                ("How it knows they are true", "Your phone proves them itself, with a notary that co-signs without seeing the content."),
            ]) { Section { Link("Read the whole policy", destination: privacyURL) } footer: { Text("What is kept, why and for how long. Opens in Safari.") } }
            case .key: words("Your key", [
                ("It is only yours", "It was made on this phone when you first opened the app, and it signs your skills. It is kept in your iCloud Keychain, encrypted end to end: there is nothing to write down."),
                ("Still a test", "Skills are recorded on Solana's test network for now. They move to the main one before the public release."),
            ]) {
                Section { Text(model.did).font(.footnote.monospaced()).textSelection(.enabled) } header: { Text("Your identity") } footer: {
                    Text("Your skills are written for this name, made from your key. It belongs to no company, and anyone can check it on Solana.")
                }
            }
            case .phone: words("A new iPhone?", [
                ("With the same Apple account", "Install Chromes and open it: your key comes back by itself, and your skills with it."),
                ("Without it", "Install Chromes and verify your account again: the skill moves to the new phone, and the old one stops working."),
                ("Your Chromes", "Sign in as you do here. The Chromes you built stay on this phone."),
            ]) { EmptyView() }
            #else
            case .privacy: words("Privacy", [
                ("What the app reads", "Your player in the Hub: its name, its Chromes, its Ring, and what it found and learned in the game."),
                ("What stays on this phone", "The Chromes you build, and the video of your card until you share it."),
                ("What we never do", "No ads, no tracking. Notifications stay off until you turn one on."),
            ]) { Section { Link("Read the whole policy", destination: privacyURL) } footer: { Text("What is kept, why and for how long. Opens in Safari.") } }
            case .phone: words("A new iPhone?", [
                ("Sign in again", "Install Chromes and sign in as you do here: your Chromes, your skills and your Ring are there."),
                ("What does not follow", "The Chromes you built stay on this phone."),
            ]) { EmptyView() }
            #endif
            case .delete: DeleteAccount(account: account, close: { dismiss() })
            }
        }
        .tint(green)
        .preferredColorScheme(.dark)
    }

    private func words(_ title: String, _ blocks: [(String, String)], @ViewBuilder more: () -> some View) -> some View {
        Form {
            ForEach(blocks, id: \.0) { block in Section(block.0) { Text(block.1).font(.callout) } }
            more()
        }
        .modifier(Titled(title: title, close: { dismiss() }))
    }
}

private struct Titled: ViewModifier {
    let title: String, close: () -> Void

    func body(content: Content) -> some View {
        content.navigationTitle(title).navigationBarTitleDisplayMode(.inline)
            .toolbar { ToolbarItem(placement: .confirmationAction) { Button("Done", action: close) } }
    }
}

private struct NewsPage: View {
    @ObservedObject var account: HubAccount
    @ObservedObject private var news = News.shared

    var body: some View {
        Form {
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
        } footer: {
            if let trouble = news.trouble { Text(trouble).foregroundStyle(.red) } else if news.blocked { Text("They are turned off for Chromes on this iPhone.") }
        }
    }
        .task { await news.renew(for: account) }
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
        .toolbar { if gone == nil { ToolbarItem(placement: .cancellationAction) { Button("Cancel", action: close).disabled(busy) } } }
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
            Text("The skills on this phone")
            Text("Bids, purchases and votes made with a wallet")
        } header: {
            Text("Not deleted")
        } footer: {
            Text("You remove a skill from My Skills.")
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
