import Foundation

/// A website Smart-SSI can prove facts from. Icons come from the website itself (see SourceIcon).
struct Source: Identifiable {
    enum Status { case available, proposed }

    let id: String
    /// The issuer's badge family for this source (SAS schema name); nil while proposed.
    var family: String? = nil
    let name: String
    let domain: String
    /// The skill it proves, in a word or two.
    let skill: String
    /// What the proof shares, and nothing else.
    let shares: [String]
    let status: Status
}

/// The catalog. GitHub and Apple Music are live; the others are candidates for phase 2 (5 to 10 sources,
/// chromedao/smart-ssi#23): the DAO votes on which come next.
let sources: [Source] = [
    Source(id: "github", family: Family.github, name: "GitHub", domain: "github.com", skill: "Developer",
           shares: ["Username", "Coding since", "Contributions over 12 months", "Projects contributed to", "Languages of your public work"], status: .available),
    Source(id: "apple_music", family: Family.appleMusic, name: "Apple Music", domain: "music.apple.com", skill: "Listener",
           shares: ["The genres in your library (a 100-song sample)", "How many songs your library holds"], status: .available),
    Source(id: "passport", name: "Passport or ID card", domain: "ants.gouv.fr", skill: "Over 18",
           shares: ["Over 18", "Issuing country", "An anonymous id: one skill per document"], status: .proposed),
    Source(id: "discord", name: "Discord", domain: "discord.com", skill: "DAO member",
           shares: ["Member of the CHROMES DAO server", "Joined on", "Roles"], status: .proposed),
    Source(id: "strava", name: "Strava", domain: "strava.com", skill: "Athlete",
           shares: ["Activities per month", "Member since"], status: .proposed),
    Source(id: "steam", name: "Steam", domain: "steampowered.com", skill: "Gamer",
           shares: ["Hours played", "Account age"], status: .proposed),
    Source(id: "chess", name: "Chess.com", domain: "chess.com", skill: "Chess player",
           shares: ["Rating range", "Games played"], status: .proposed),
]

/// Where users suggest a source: the idea template of the public repository.
let suggestSourceURL = URL(string: "https://github.com/chromedao/smart-ssi/issues/new?template=idea.yml")!
let whitePaperURL = URL(string: "https://github.com/chromedao/smart-ssi-paper")!
let sourceCodeURL = URL(string: "https://github.com/chromedao/smart-ssi")!
let privacyURL = URL(string: "https://play.chromes.io/privacy")!
let discordURL = URL(string: "https://discord.gg/3yWKxcwp7Z")!
