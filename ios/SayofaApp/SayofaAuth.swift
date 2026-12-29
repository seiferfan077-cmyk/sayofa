// Adapted for Sayofa from PallavAg/mobile-dive & JuanQuenga/sayofa-ios (Apache-2.0).
import AuthenticationServices
import CryptoKit
import Foundation
import Network
import UIKit

struct SayofaAuthError: LocalizedError, Sendable {
    let message: String
    let accountIssue: Bool
    let trouble: SayofaTrouble?

    init(_ message: String, accountIssue: Bool = false, trouble: SayofaTrouble? = nil) {
        self.message = message
        self.accountIssue = accountIssue
        self.trouble = trouble
    }

    var errorDescription: String? { message }
}

/// ChatGPT OAuth PKCE sign-in and WebRTC SDP signaling for OpenAI Sayofa (`https://chatgpt.com/realtime/sd`),
/// matching `PallavAg/mobile-dive`'s `GlideAccount` + `BrowserLogin`.
@MainActor
final class SayofaAuth: NSObject, ASWebAuthenticationPresentationContextProviding {
    private let prefs: SayofaPrefs
    private let http = URLSession(configuration: .ephemeral)
    private var activeSession: ASWebAuthenticationSession?
    private(set) var busy = false

    private static let issuer = "https://auth.openai.com"
    private static let clientID = "app_EMoamEEZ73f0CkXaXp7hrann"
    private static let redirectURI = "http://127.0.0.1:1455/auth/callback"
    private static let redirectPort: UInt16 = 1455
    private static let callbackPath = "/auth/callback"
    private static let realtimeEndpoint = URL(string: "https://chatgpt.com/realtime/sd")!

    init(prefs: SayofaPrefs) {
        self.prefs = prefs
    }

    var signedIn: Bool { prefs.sayofaSignedIn }

    func presentationAnchor(for session: ASWebAuthenticationSession) -> ASPresentationAnchor {
        UIApplication.shared.connectedScenes
            .compactMap { $0 as? UIWindowScene }
            .flatMap(\.windows)
            .first(where: \.isKeyWindow) ?? ASPresentationAnchor()
    }

    func signIn(newAccount: Bool = false) async throws {
        guard !busy else { return }
        busy = true
        defer { busy = false }

        let state = UUID().uuidString
        let verifier = UUID().uuidString + UUID().uuidString
        let challenge = Data(SHA256.hash(data: Data(verifier.utf8)))
            .base64EncodedString()
            .replacingOccurrences(of: "+", with: "-")
            .replacingOccurrences(of: "/", with: "_")
            .replacingOccurrences(of: "=", with: "")

        var comps = URLComponents(string: "\(Self.issuer)/oauth/authorize")!
        comps.queryItems = [
            .init(name: "response_type", value: "code"),
            .init(name: "client_id", value: Self.clientID),
            .init(name: "redirect_uri", value: Self.redirectURI),
            .init(name: "scope", value: "openid profile email offline_access"),
            .init(name: "state", value: state),
            .init(name: "code_challenge", value: challenge),
            .init(name: "code_challenge_method", value: "S256"),
            .init(name: "id_token_add_organizations", value: "true"),
            .init(name: "codex_cli_simplified_flow", value: "true"),
            .init(name: "originator", value: "sayofa"),
        ]
        guard let url = comps.url else {
            throw SayofaAuthError("Could not build the Sayofa sign-in URL.", accountIssue: true)
        }

        defer {
            activeSession?.cancel()
            activeSession = nil
        }
        let listener = try SayofaCallbackListener(port: Self.redirectPort, path: Self.callbackPath, expectedState: state)
        let code = try await listener.wait { [weak self] in
            guard let self else { return }
            // The page never opens the callback scheme, so this runs only when the owner closes the page or it
            // cannot open. After a sign-in, the code is already here and `cancel` does nothing.
            let auth = ASWebAuthenticationSession(url: url, callbackURLScheme: "sayofa") { [weak listener] _, error in
                let closed = (error as? ASWebAuthenticationSessionError)?.code == .canceledLogin
                Task { @MainActor in listener?.cancel(closed: closed) }
            }
            auth.presentationContextProvider = self
            auth.prefersEphemeralWebBrowserSession = newAccount
            self.activeSession = auth
            if !auth.start() { listener.cancel(closed: false) }
        }
        activeSession?.cancel()
        try await exchange(code: code, verifier: verifier)
    }

    func signOut() {
        prefs.clearSayofaTokens()
    }

    private func postAuth(_ path: String, _ values: [String: String], form: Bool = false) async throws -> [String: Any] {
        var request = URLRequest(url: URL(string: Self.issuer + path)!, timeoutInterval: 18)
        request.httpMethod = "POST"
        if form {
            var parts = URLComponents()
            parts.queryItems = values.map { URLQueryItem(name: $0.key, value: $0.value) }
            request.httpBody = parts.percentEncodedQuery?.replacingOccurrences(of: "+", with: "%2B").data(using: .utf8)
            request.setValue("application/x-www-form-urlencoded", forHTTPHeaderField: "Content-Type")
        } else {
            request.httpBody = try JSONEncoder().encode(values)
            request.setValue("application/json", forHTTPHeaderField: "Content-Type")
        }
        let (data, response) = try await http.data(for: request)
        try Task.checkCancellation()
        let status = (response as? HTTPURLResponse)?.statusCode ?? 0
        if values["grant_type"] == "refresh_token", [400, 401].contains(status) {
            signOut()
            throw SayofaAuthError("Your Sayofa sign-in expired. Connect ChatGPT again.", accountIssue: true)
        }
        guard status == 200, let json = try JSONSerialization.jsonObject(with: data) as? [String: Any] else {
            throw SayofaAuthError("Sayofa sign-in failed (HTTP \(status)). Try signing in again.", accountIssue: true)
        }
        return json
    }

    private func exchange(code: String, verifier: String) async throws {
        let result = try await postAuth("/oauth/token", [
            "grant_type": "authorization_code",
            "code": code,
            "redirect_uri": Self.redirectURI,
            "client_id": Self.clientID,
            "code_verifier": verifier,
        ], form: true)
        guard let access = result["access_token"] as? String, !access.isEmpty else {
            throw SayofaAuthError("OpenAI did not complete Sayofa sign-in.", accountIssue: true)
        }
        var accountID: String?
        if let token = result["id_token"] as? String {
            let parts = token.split(separator: ".")
            if parts.count == 3 {
                var payload = parts[1].replacingOccurrences(of: "-", with: "+").replacingOccurrences(of: "_", with: "/")
                while payload.count % 4 != 0 { payload += "=" }
                if let bytes = Data(base64Encoded: payload),
                   let fields = try? JSONSerialization.jsonObject(with: bytes) as? [String: Any] {
                    accountID = (fields["https://api.openai.com/auth"] as? [String: Any])?["chatgpt_account_id"] as? String
                }
            }
        }
        save(result: result, access: access, accountID: accountID, preserveExistingRefresh: false)
    }

    private func save(result: [String: Any], access: String, accountID: String?, preserveExistingRefresh: Bool) {
        prefs.sayofaAccessToken = access
        if let rt = result["refresh_token"] as? String, !rt.isEmpty {
            prefs.sayofaRefreshToken = rt
        } else if !preserveExistingRefresh {
            prefs.sayofaRefreshToken = nil
        }
        if let accountID, !accountID.isEmpty {
            prefs.sayofaAccountId = accountID
        }
        let exp = (result["expires_in"] as? Double) ?? Double(result["expires_in"] as? Int ?? 3600)
        prefs.sayofaExpiresAt = Date().timeIntervalSince1970 + max(60, exp)
    }

    private func renew() async throws {
        guard let refresh = prefs.sayofaRefreshToken, !refresh.isEmpty else {
            signOut()
            throw SayofaAuthError("Your Sayofa sign-in expired. Connect ChatGPT again.", accountIssue: true)
        }
        let priorAccess = prefs.sayofaAccessToken
        let result = try await postAuth("/oauth/token", [
            "grant_type": "refresh_token",
            "client_id": Self.clientID,
            "refresh_token": refresh,
        ], form: false)
        guard let access = result["access_token"] as? String, !access.isEmpty,
              prefs.sayofaAccessToken == priorAccess else {
            throw SayofaAuthError("Couldn't renew your Sayofa sign-in. Try again.", accountIssue: true)
        }
        save(result: result, access: access, accountID: prefs.sayofaAccountId, preserveExistingRefresh: true)
    }

    /// Posts the local WebRTC SDP offer to OpenAI Sayofa and returns the remote SDP answer.
    func answer(
        sdp: String,
        width: Int,
        height: Int,
        earlier: String? = nil,
        aloud: Bool = false,
        languageMode: String = "en"
    ) async throws -> String {
        if prefs.sayofaExpiresAt > 0, prefs.sayofaExpiresAt - Date().timeIntervalSince1970 < 90 {
            try await renew()
        }
        guard let currentAccess = prefs.sayofaAccessToken, !currentAccess.isEmpty else {
            throw SayofaAuthError("Sign in to Sayofa in Settings first.", accountIssue: true)
        }

        var request = URLRequest(url: Self.realtimeEndpoint, timeoutInterval: 24)
        request.httpMethod = "POST"
        request.setValue("Bearer " + currentAccess, forHTTPHeaderField: "Authorization")
        if let accountID = prefs.sayofaAccountId, !accountID.isEmpty {
            request.setValue(accountID, forHTTPHeaderField: "ChatGPT-Account-Id")
        }
        request.setValue("application/json", forHTTPHeaderField: "Content-Type")
        request.setValue("Sayofa/1.0 (iOS) SayofaEvents/1", forHTTPHeaderField: "User-Agent")
        request.setValue("sayofa", forHTTPHeaderField: "originator")

        let computer: [String: Any] = [
            "platform": "macos",
            "reasoning_effort": "low",
            "command_extensions": ["hangup"],
            "drawing": ["supported": ["ink", "annotations.clear"]],
            "previews": ["label_text"],
            "timing": [
                "sleep_mode": "relative",
                "client_monotonic": true,
                "client_action_freshness": true,
            ],
        ]
        let instructions = SayofaInstructions(
            width: width,
            height: height,
            deviceLabel: "iPhone",
            earlier: earlier,
            aloud: aloud,
            languageMode: languageMode,
            typingLayout: TypingLayout.selected(prefs.keyboardLayoutID)
        )
        let sessionObj: [String: Any] = [
            "type": "sayofa",
            "computer": computer,
            "context": instructions.text,
        ]
        let body: [String: Any] = [
            "session": sessionObj,
            "transport": ["type": "webrtc", "dcid": 0, "sdp": sdp],
        ]
        request.httpBody = try JSONSerialization.data(withJSONObject: body)

        var (data, response) = try await http.data(for: request)
        try Task.checkCancellation()
        if (response as? HTTPURLResponse)?.statusCode == 401 {
            try await renew()
            guard let renewed = prefs.sayofaAccessToken, !renewed.isEmpty else {
                throw SayofaAuthError("Sign in to Sayofa again.", accountIssue: true)
            }
            request.setValue("Bearer " + renewed, forHTTPHeaderField: "Authorization")
            (data, response) = try await http.data(for: request)
            try Task.checkCancellation()
        }

        let status = (response as? HTTPURLResponse)?.statusCode ?? 0
        guard status == 200 || status == 201,
              let json = try? JSONSerialization.jsonObject(with: data) as? [String: Any],
              let transport = json["transport"] as? [String: Any],
              let answerSDP = transport["sdp"] as? String, !answerSDP.isEmpty else {
            if (500...599).contains(status) {
                throw SayofaAuthError("Sayofa isn't available right now (HTTP \(status)). Try again.")
            }
            let event = (try? JSONSerialization.jsonObject(with: data)) as? [String: Any] ?? [:]
            let trouble = SayofaTrouble(event, status: status)
            throw SayofaAuthError(trouble.userMessage, accountIssue: trouble.kind == .access, trouble: trouble)
        }
        return answerSDP
    }
}

/// Short-lived loopback HTTP listener on `127.0.0.1:1455/auth/callback` matching `mobile-dive`'s `BrowserLogin`.
@MainActor
private final class SayofaCallbackListener {
    private let path: String
    private let expectedState: String
    private let listener: NWListener
    private var clients: [NWConnection] = []
    private let events = AsyncThrowingStream<String, Error>.makeStream()
    private var finished = false

    init(port: UInt16, path: String, expectedState: String) throws {
        self.path = path
        self.expectedState = expectedState
        let params = NWParameters.tcp
        params.requiredLocalEndpoint = .hostPort(host: "127.0.0.1", port: NWEndpoint.Port(rawValue: port)!)
        self.listener = try NWListener(using: params)
    }

    /// Ends the wait at once. `closed` means the owner closed the page, which is not an error to show.
    func cancel(closed: Bool) {
        guard !finished else { return }
        events.continuation.finish(throwing: closed ? CancellationError()
            : SayofaAuthError("The sign-in page couldn't open. Try again.", accountIssue: true))
    }

    func wait(onReady: @escaping @MainActor () -> Void) async throws -> String {
        let timeout = Task {
            try await Task.sleep(for: .seconds(300))
            events.continuation.finish(throwing: SayofaAuthError("Sayofa sign-in timed out. Try again.", accountIssue: true))
        }
        defer {
            finished = true
            timeout.cancel()
            listener.cancel()
            clients.forEach { $0.cancel() }
            clients.removeAll()
            events.continuation.finish()
        }
        listener.stateUpdateHandler = { [weak self] status in
            Task { @MainActor in
                guard let self, !self.finished else { return }
                switch status {
                case .ready:
                    onReady()
                case .failed, .waiting:
                    self.events.continuation.finish(throwing: SayofaAuthError(
                        "Sign-in port 1455 isn't available. Close any other sign-in window and retry.",
                        accountIssue: true
                    ))
                default:
                    break
                }
            }
        }
        listener.newConnectionHandler = { [weak self] connection in
            Task { @MainActor in
                guard let self, !self.finished, self.clients.count < 8 else { connection.cancel(); return }
                self.clients.append(connection)
                connection.start(queue: .main)
                self.read(connection, Data())
            }
        }
        listener.start(queue: .main)
        for try await code in events.stream {
            try Task.checkCancellation()
            return code
        }
        throw CancellationError()
    }

    private func read(_ connection: NWConnection, _ previous: Data) {
        connection.receive(minimumIncompleteLength: 1, maximumLength: 8192) { [weak self] bytes, _, complete, error in
            Task { @MainActor in
                guard let self, !self.finished else { connection.cancel(); return }
                let data = previous + (bytes ?? Data())
                guard data.count <= 16384, error == nil else { self.close(connection); return }
                guard let end = data.range(of: Data("\r\n\r\n".utf8)) else {
                    if complete { self.close(connection) } else { self.read(connection, data) }
                    return
                }
                let lines = String(decoding: data[..<end.lowerBound], as: UTF8.self).components(separatedBy: "\r\n")
                let parts = lines[0].split(separator: " ")
                guard parts.count == 3, parts[0] == "GET",
                      lines.contains(where: { $0.lowercased() == "host: 127.0.0.1:1455" }),
                      let url = URLComponents(string: String(parts[1])), url.path == self.path,
                      let fields = url.queryItems,
                      fields.filter({ $0.name == "state" }).map(\.value) == [self.expectedState] else {
                    self.close(connection)
                    return
                }
                let code = fields.first(where: { $0.name == "code" })?.value
                let html = "<html><body style='background:#090C12;color:#fff;font-family:-apple-system,sans-serif;text-align:center;padding:60px'><h2>You can return to Sayofa now.</h2></body></html>"
                let response = "HTTP/1.1 200 OK\r\nCache-Control: no-store\r\nReferrer-Policy: no-referrer\r\nContent-Type: text/html; charset=utf-8\r\nConnection: close\r\nContent-Length: \(html.utf8.count)\r\n\r\n\(html)"
                connection.send(content: Data(response.utf8), completion: .contentProcessed { _ in connection.cancel() })
                if let code, !code.isEmpty {
                    self.events.continuation.yield(code)
                } else {
                    self.events.continuation.finish(throwing: SayofaAuthError("Sayofa sign-in wasn't approved.", accountIssue: true))
                }
            }
        }
    }

    private func close(_ connection: NWConnection) {
        connection.cancel()
        clients.removeAll { $0 === connection }
    }
}
