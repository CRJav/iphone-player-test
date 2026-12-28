import AVFoundation
import CallKit
import ComposeApp

/// Keeps normal playback eligible for Now Playing without taking audio away from calls.
final class PlayerAudioSessionController: NSObject, CXCallObserverDelegate {
    private let callObserver = CXCallObserver()
    private var isActive = false
    /// For the log: iOS told that an interruption began and not yet that it is over. Main thread only.
    private(set) var isInterrupted = false
    private var interruptionObserver: NSObjectProtocol?
    var onConfigurationChanged: (() -> Void)?

    func activate() {
        if !isActive {
            isActive = true
            // First of all: a trailer that plays ends here and has let go of the session when this returns.
            AutoTrailers_iosKt.iosPlayerTakesAudio()
            callObserver.setDelegate(self, queue: .main)
            interruptionObserver = NotificationCenter.default.addObserver(
                forName: AVAudioSession.interruptionNotification,
                object: AVAudioSession.sharedInstance(), queue: .main
            ) { [weak self] notification in
                guard let self, self.isActive,
                      let value = notification.userInfo?[AVAudioSessionInterruptionTypeKey] as? UInt else { return }
                let ended = AVAudioSession.InterruptionType(rawValue: value) == .ended
                self.isInterrupted = !ended
                guard ended else { return }
                // Restore the session, but leave the player's play/pause decision unchanged.
                self.configure()
            }
        }
        configure()
    }

    func deactivate() {
        let wasActive = isActive
        isActive = false
        isInterrupted = false
        callObserver.setDelegate(nil, queue: nil)
        if let interruptionObserver {
            NotificationCenter.default.removeObserver(interruptionObserver)
            self.interruptionObserver = nil
        }
        do {
            try AVAudioSession.sharedInstance().setActive(false, options: .notifyOthersOnDeactivation)
        } catch {
            print("[NowPlaying] Failed to deactivate audio session: \(error)")
        }
        // Last: from here on a trailer may have the session.
        if wasActive { AutoTrailers_iosKt.iosPlayerGaveAudioBack() }
    }

    func callObserver(_ callObserver: CXCallObserver, callChanged call: CXCall) {
        guard isActive else { return }
        // Include ringing, outgoing and held calls, and keep mixing until the last call ends.
        // Use the event for this call even if the observer's snapshot hasn't caught up yet.
        let hasCall = !call.hasEnded || callObserver.calls.contains {
            $0.uuid != call.uuid && !$0.hasEnded
        }
        configure(hasCall: hasCall)
    }

    private func configure(hasCall: Bool? = nil) {
        let session = AVAudioSession.sharedInstance()
        let mixing = hasCall ?? callObserver.calls.contains { !$0.hasEnded }
        let options: AVAudioSession.CategoryOptions = mixing ? [.mixWithOthers] : []
        // Declare video so iOS does not present playback as music; long-form policies cannot mix.
        let policy: AVAudioSession.RouteSharingPolicy = mixing ? .default : .longFormVideo
        do {
            if session.category != .playback || session.mode != .moviePlayback ||
                session.categoryOptions != options || session.routeSharingPolicy != policy {
                try session.setCategory(.playback, mode: .moviePlayback, policy: policy, options: options)
            }
            try session.setActive(true)
            onConfigurationChanged?()
        } catch {
            print("[NowPlaying] Failed to activate audio session (call mixing: \(mixing)): \(error)")
        }
    }

    deinit {
        if let interruptionObserver {
            NotificationCenter.default.removeObserver(interruptionObserver)
        }
        // A late event can activate a player that was already closed; without this no trailer would play again.
        guard isActive else { return }
        // The last reference can go on any thread, and Kotlin counts on the main one.
        if Thread.isMainThread {
            AutoTrailers_iosKt.iosPlayerGaveAudioBack()
        } else {
            DispatchQueue.main.async { AutoTrailers_iosKt.iosPlayerGaveAudioBack() }
        }
    }
}
