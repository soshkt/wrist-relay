import SwiftUI

struct ContentView: View {
    @StateObject private var bluetooth = BluetoothOnboardingManager()

    var body: some View {
        NavigationStack {
            ScrollView {
                VStack(spacing: 20) {
                    statusCard
                    instructions
                    controls
                    diagnostics
                }
                .padding()
            }
            .navigationTitle("WristRelay Setup")
        }
    }

    private var statusCard: some View {
        VStack(spacing: 10) {
            if bluetooth.phase.isRunning {
                ProgressView()
            } else {
                Image(systemName: bluetooth.phase == .completed ? "checkmark.circle.fill" : "applewatch")
                    .font(.system(size: 38))
                    .foregroundStyle(bluetooth.phase == .completed ? Color.green : Color.accentColor)
            }
            Text(bluetooth.phase.title)
                .font(.title2.bold())
            Text(bluetooth.phase.detail)
                .font(.subheadline)
                .foregroundStyle(.secondary)
                .multilineTextAlignment(.center)
        }
        .frame(maxWidth: .infinity)
        .padding()
        .background(.thinMaterial, in: RoundedRectangle(cornerRadius: 18))
    }

    private var instructions: some View {
        VStack(alignment: .leading, spacing: 12) {
            Label(L10n.text("setup"), systemImage: "list.number")
                .font(.headline)
            instruction(1, L10n.text("setup_step_watch"))
            instruction(2, L10n.text("setup_step_phone"))
            instruction(3, L10n.text("setup_step_permissions"))
        }
        .frame(maxWidth: .infinity, alignment: .leading)
    }

    private var controls: some View {
        VStack(spacing: 12) {
            Button(action: bluetooth.startOnboarding) {
                Label(L10n.text("find_connect"), systemImage: "antenna.radiowaves.left.and.right")
                    .frame(maxWidth: .infinity)
            }
            .buttonStyle(.borderedProminent)
            .controlSize(.large)
            .disabled(!bluetooth.canStart)

            if bluetooth.phase.isRunning {
                Button(L10n.text("cancel"), role: .cancel, action: bluetooth.cancel)
            }
        }
    }

    private var diagnostics: some View {
        VStack(alignment: .leading, spacing: 8) {
            Label(L10n.text("diagnostics"), systemImage: "waveform.path.ecg")
                .font(.headline)
            diagnosticRow(L10n.text("iphone_bluetooth"), bluetooth.bluetoothState)
            diagnosticRow(L10n.text("discovered_device"), bluetooth.discoveredName ?? "—")
            diagnosticRow(L10n.text("device_identity"), bluetooth.identityValidated ? L10n.text("verified") : L10n.text("not_verified"))
            diagnosticRow(L10n.text("pairing_handshake"), bluetooth.pairingCommandAccepted ? L10n.text("accepted") : L10n.text("not_accepted"))
            diagnosticRow(L10n.text("ancs_authorization"), bluetooth.ancsAuthorized ? L10n.text("authorized") : L10n.text("not_authorized"))

            DisclosureGroup(L10n.format("session_logs", bluetooth.logs.count)) {
                Text(bluetooth.logs.joined(separator: "\n"))
                    .font(.system(.caption2, design: .monospaced))
                    .textSelection(.enabled)
                    .frame(maxWidth: .infinity, alignment: .leading)
                    .padding(.top, 8)
            }
            .padding(.top, 6)
        }
        .frame(maxWidth: .infinity, alignment: .leading)
        .padding()
        .background(Color.secondary.opacity(0.08), in: RoundedRectangle(cornerRadius: 14))
    }

    private func instruction(_ number: Int, _ text: String) -> some View {
        HStack(alignment: .top, spacing: 10) {
            Text("\(number)")
                .font(.caption.bold())
                .foregroundStyle(.white)
                .frame(width: 24, height: 24)
                .background(Color.accentColor, in: Circle())
            Text(text)
                .font(.subheadline)
        }
    }

    private func diagnosticRow(_ title: String, _ value: String) -> some View {
        HStack(alignment: .firstTextBaseline) {
            Text(title)
                .foregroundStyle(.secondary)
            Spacer()
            Text(value)
                .multilineTextAlignment(.trailing)
        }
        .font(.subheadline)
    }

}

#if DEBUG
struct ContentView_Previews: PreviewProvider {
    static var previews: some View {
        ContentView()
    }
}
#endif
