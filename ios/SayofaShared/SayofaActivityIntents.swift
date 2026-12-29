import AppIntents
import Foundation

/// Receives Live Activity and Control Center buttons inside the app process.
@MainActor
public enum SayofaActivityActions {
    public static var handler: (@MainActor (String) -> Void)?
    private static var pendingAction: String?

    public static func dispatch(_ action: String) {
        if let handler {
            handler(action)
        } else {
            pendingAction = action
        }
    }

    public static func consumePending() -> String? {
        defer { pendingAction = nil }
        return pendingAction
    }
}

/// Control Center & Lock Screen 1-tap button that opens Sayofa and starts listening immediately.
public struct StartSayofaControlIntent: AudioRecordingIntent, AudioPlaybackIntent, LiveActivityIntent {
    public static let title = LocalizedStringResource("intent.start.title", defaultValue: "Start Sayofa")
    public static let description = IntentDescription(
        LocalizedStringResource("intent.control.description", defaultValue: "Open Sayofa and start voice control.")
    )
    public static var supportedModes: IntentModes { [.background, .foreground(.dynamic)] }
    public static var allowedExecutionTargets: IntentExecutionTargets { .main }
    public static let authenticationPolicy: IntentAuthenticationPolicy = .requiresAuthentication

    public init() {}

    @MainActor
    public func perform() async throws -> some IntentResult {
        #if !PHONE_WIDGET
        let done = await SayofaAgent.shared.toggleFromCurrentApp()
        if !done {
            if systemContext.currentMode.canContinueInForeground { try await continueInForeground(alwaysConfirm: false) }
            SayofaActivityActions.dispatch("start")
        }
        await SayofaAgent.shared.settleRecordingIntent(willStart: !done)
        #endif
        return .result()
    }
}

/// A Live Activity button that acts without opening Sayofa, so the user stays in the current app.
/// The action is one of: listen, stop, confirm-yes, confirm-no.
public struct SayofaActivityButtonIntent: LiveActivityIntent {
    public static let title = LocalizedStringResource("intent.island_button.title", defaultValue: "Sayofa Island Button")
    public static let isDiscoverable = false

    @Parameter(title: "Action")
    public var action: String

    public init() {}

    public init(action: String) {
        self.action = action
    }

    @MainActor
    public func perform() async throws -> some IntentResult {
        SayofaActivityActions.dispatch(action)
        return .result()
    }
}

/// The island Talk button. iOS lets an app start the microphone from the background only
/// through an `AudioRecordingIntent` while its Live Activity shows.
public struct SayofaListenIntent: AudioRecordingIntent, LiveActivityIntent {
    public static let title = LocalizedStringResource("intent.talk.title", defaultValue: "Talk to Sayofa")
    public static let isDiscoverable = false

    public init() {}

    @MainActor
    public func perform() async throws -> some IntentResult {
        SayofaActivityActions.dispatch("listen")
        #if !PHONE_WIDGET
        await SayofaAgent.shared.settleRecordingIntent(willStart: true)
        #endif
        return .result()
    }
}
