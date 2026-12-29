import AppIntents
import Foundation
import Observation

/// Bridges Siri, Apple Shortcuts, and the iPhone 16 Pro Max Action Button directly into Sayofa.
@MainActor
@Observable
final class SayofaIntentBridge {
    static let shared = SayofaIntentBridge()
    private(set) var pendingStartAt: Date?
    private(set) var pendingQuery: String?

    func requestStart() {
        pendingStartAt = Date()
    }

    func requestQuery(_ query: String) {
        pendingQuery = query
        pendingStartAt = Date()
    }

    func consumeStart() -> Bool {
        guard let t = pendingStartAt else { return false }
        pendingStartAt = nil
        return Date().timeIntervalSince(t) <= 10
    }

    func consumeQuery() -> String? {
        defer { pendingQuery = nil }
        return pendingQuery
    }
}

struct StartSayofaIntent: AudioRecordingIntent, AudioPlaybackIntent, LiveActivityIntent {
    static let title = LocalizedStringResource("intent.start.title", defaultValue: "Start Sayofa")
    static let description = IntentDescription(
        LocalizedStringResource("intent.start.description", defaultValue: "Open Sayofa and start voice control. Run again during a session to stop.")
    )
    static var supportedModes: IntentModes { [.background, .foreground(.dynamic)] }
    static var allowedExecutionTargets: IntentExecutionTargets { .main }
    static let authenticationPolicy: IntentAuthenticationPolicy = .requiresAuthentication

    @MainActor
    func perform() async throws -> some IntentResult {
        let done = await SayofaAgent.shared.toggleFromCurrentApp()
        if !done {
            if systemContext.currentMode.canContinueInForeground { try await continueInForeground(alwaysConfirm: false) }
            SayofaIntentBridge.shared.requestStart()
        }
        await SayofaAgent.shared.settleRecordingIntent(willStart: !done)
        return .result()
    }
}

struct AskSayofaIntent: AppIntent {
    static let title = LocalizedStringResource("intent.ask.title", defaultValue: "Ask Sayofa")
    static let description = IntentDescription(
        LocalizedStringResource("intent.ask.description", defaultValue: "Send a command or question directly to Sayofa.")
    )
    static var supportedModes: IntentModes { .foreground }
    static let authenticationPolicy: IntentAuthenticationPolicy = .requiresAuthentication

    @Parameter(title: LocalizedStringResource("intent.ask.param", defaultValue: "Command or Question"))
    var command: String

    @MainActor
    func perform() async throws -> some IntentResult {
        SayofaIntentBridge.shared.requestQuery(command)
        return .result()
    }
}

struct SayofaAppShortcuts: AppShortcutsProvider {
    static var appShortcuts: [AppShortcut] {
        AppShortcut(
            intent: StartSayofaIntent(),
            phrases: [
                "Start \(.applicationName)",
                "Dive in with \(.applicationName)",
                "Listen with \(.applicationName)"
            ],
            shortTitle: LocalizedStringResource("intent.start.short", defaultValue: "Start Sayofa"),
            systemImageName: "waveform.circle.fill"
        )
        AppShortcut(
            intent: AskSayofaIntent(),
            phrases: [
                "Ask \(.applicationName)",
                "Run command in \(.applicationName)"
            ],
            shortTitle: LocalizedStringResource("intent.ask.short", defaultValue: "Ask Sayofa"),
            systemImageName: "bolt.circle.fill"
        )
    }
}
