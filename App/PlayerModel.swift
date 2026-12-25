import AetherEngine
import Combine
import UIKit

@MainActor
final class PlayerModel: ObservableObject {
    @Published var isLive = false
    @Published var addressA = ""
    @Published var addressB = ""
    @Published private(set) var report = "Not started"

    private let engine: AetherEngine
    private var cancellables: Set<AnyCancellable> = []
    private var currentURL: URL?
    private var currentIsLive = false
    private var loadTask: Task<Void, Never>?
    private var loadNumber = 0

    private var message = "none"
    private var starts = 0
    private var playedSeconds = 0
    private var stalls = 0
    private var retunes = 0
    private var lastRetune: Date?
    private var wasBuffering = false

    private static let retuneLimit = 5
    private static let retuneSpacing: TimeInterval = 10

    init(engine: AetherEngine) {
        self.engine = engine

        // The engine asks for a fresh load when it cannot revive a live source itself.
        engine.liveSourceReset
            .receive(on: DispatchQueue.main)
            .sink { [weak self] in self?.retune() }
            .store(in: &cancellables)

        engine.$errorInfo
            .receive(on: DispatchQueue.main)
            .sink { [weak self] info in
                guard let self, let info else { return }
                // Kind and code only: the full text can contain the address.
                self.message = "\(info.kind.rawValue) \(info.underlyingDomain ?? "") \(info.underlyingCode.map(String.init) ?? "")"
            }
            .store(in: &cancellables)

        Timer.publish(every: 1, on: .main, in: .common)
            .autoconnect()
            .sink { [weak self] _ in self?.tick() }
            .store(in: &cancellables)
    }

    func start(_ text: String) {
        guard let url = URL(string: text.trimmingCharacters(in: .whitespacesAndNewlines)),
              let scheme = url.scheme?.lowercased(), ["http", "https"].contains(scheme), url.host != nil else {
            message = "The address must start with http:// or https://"
            return
        }
        currentURL = url
        currentIsLive = isLive
        starts += 1
        playedSeconds = 0
        stalls = 0
        retunes = 0
        lastRetune = nil
        load(url)
    }

    func stop() {
        loadTask?.cancel()
        loadNumber += 1
        currentURL = nil
        engine.stop()
    }

    func togglePause() {
        engine.state == .playing ? engine.pause() : engine.play()
    }

    func skip(_ seconds: Double) {
        guard currentURL != nil, !currentIsLive else { return }
        let target = max(0, min(engine.currentTime + seconds, engine.duration))
        Task { await engine.seek(to: target) }
    }

    private func load(_ url: URL) {
        loadTask?.cancel()
        loadNumber += 1
        let number = loadNumber
        message = "none"
        let options = currentIsLive
            ? LoadOptions(isLive: true, liveJoinProfile: .fastZap, maxConcurrentSourceRequests: 1, heldSourceConnection: true)
            : LoadOptions()
        loadTask = Task { [weak self, engine] in
            do {
                _ = try await engine.load(url: url, options: options)
                guard let self, self.loadNumber == number, !Task.isCancelled else { return }
                engine.play()
            } catch is CancellationError {
                return
            } catch {
                guard let self, self.loadNumber == number else { return }
                let e = error as NSError
                self.message = "Load failed: \(e.domain) \(e.code)"
            }
        }
    }

    private func retune() {
        guard currentIsLive, let url = currentURL else { return }
        let wait = lastRetune.map { max(0, Self.retuneSpacing - Date().timeIntervalSince($0)) } ?? 0
        guard retunes < Self.retuneLimit else {
            message = "Live recovery gave up after \(retunes) attempts"
            return
        }
        retunes += 1
        let number = loadNumber
        lastRetune = Date().addingTimeInterval(wait)
        Task { [weak self] in
            try? await Task.sleep(for: .seconds(wait))
            guard let self, self.loadNumber == number, self.currentURL == url else { return }
            self.load(url)
        }
    }

    private func tick() {
        let playing = engine.state == .playing
        if playing && engine.hasFirstFrameReadyForDisplay && !engine.isBuffering { playedSeconds += 1 }
        if engine.isBuffering && !wasBuffering && playedSeconds > 0 { stalls += 1 }
        wasBuffering = engine.isBuffering
        UIApplication.shared.isIdleTimerDisabled = currentURL != nil

        let state: String
        if case .error = engine.state { state = "error" } else { state = "\(engine.state)" }
        report = """
        Build:        \(Bundle.main.object(forInfoDictionaryKey: "CFBundleVersion") as? String ?? "?")
        Type:         \(currentIsLive ? "live" : "film")
        State:        \(state)\(engine.isBuffering ? " (buffering)" : "")
        Played:       \(clock(Double(playedSeconds)))
        Position:     \(clock(engine.currentTime)) / \(clock(engine.duration))
        Picture:      \(engine.sourceVideoCodecName ?? "-") \(engine.videoFormat) \(engine.sourceVideoFrameRate.map { String(format: "%.2f fps", $0) } ?? "")
        Video decode: \(engine.activeVideoDecoder ?? "-")
        Audio decode: \(engine.activeAudioDecoder ?? "-")
        Starts:       \(starts)
        Stalls:       \(stalls)
        Recoveries:   \(retunes)
        Last error:   \(message)
        """
    }

    private func clock(_ seconds: Double) -> String {
        guard seconds.isFinite, seconds >= 0 else { return "--:--" }
        let s = Int(seconds)
        return String(format: "%d:%02d:%02d", s / 3600, (s / 60) % 60, s % 60)
    }
}
