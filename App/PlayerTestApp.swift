// Playback test for AetherEngine on iPhone. One screen: two typed addresses, a film/live switch,
// the picture, and a readout. Addresses are kept in memory only and never shown in the report.
// Based on AetherEngine's MinimalPlayer and LiveHost samples.

import SwiftUI
import AetherEngine

@main
struct PlayerTestApp: App {
    var body: some Scene {
        WindowGroup { RootView() }
    }
}

struct RootView: View {
    @State private var engine: AetherEngine?
    @State private var failure: String?

    var body: some View {
        Group {
            if let engine {
                PlayerScreen(engine: engine)
            } else {
                Text(failure ?? "Starting")
            }
        }
        .task {
            guard engine == nil else { return }
            do {
                let made = try AetherEngine()
                made.nativeAudioSessionActivationEnabled = true
                engine = made
            } catch {
                failure = "Engine did not start: \(error)"
            }
        }
    }
}

struct PlayerScreen: View {
    let engine: AetherEngine
    @StateObject private var model: PlayerModel

    init(engine: AetherEngine) {
        self.engine = engine
        _model = StateObject(wrappedValue: PlayerModel(engine: engine))
    }

    var body: some View {
        ScrollView {
            VStack(alignment: .leading, spacing: 14) {
                AetherPlayerSurface(engine: engine)
                    .aspectRatio(16 / 9, contentMode: .fit)
                    .background(Color.black)

                Picker("Type", selection: $model.isLive) {
                    Text("Film").tag(false)
                    Text("Live channel").tag(true)
                }
                .pickerStyle(.segmented)

                address("Address A", text: $model.addressA)
                address("Address B (second channel)", text: $model.addressB)

                HStack {
                    Button("Play A") { model.start(model.addressA) }
                    Button("Play B") { model.start(model.addressB) }
                    Button("Stop") { model.stop() }
                }
                HStack {
                    Button("Back 10 s") { model.skip(-10) }
                    Button("Pause / Play") { model.togglePause() }
                    Button("Forward 60 s") { model.skip(60) }
                }

                Text(model.report)
                    .font(.system(.footnote, design: .monospaced))
                Button("Copy report") { UIPasteboard.general.string = model.report }
            }
            .buttonStyle(.bordered)
            .padding()
        }
        .scrollDismissesKeyboard(.immediately)
    }

    private func address(_ title: String, text: Binding<String>) -> some View {
        TextField(title, text: text)
            .textFieldStyle(.roundedBorder)
            .keyboardType(.URL)
            .textInputAutocapitalization(.never)
            .autocorrectionDisabled()
    }
}
