import Combine
import CoreBluetooth
import Foundation
import OSLog

enum OnboardingPhase: Equatable {
    case initializing
    case ready
    case scanning
    case connecting
    case validatingAccessory
    case waitingForANCSAuthorization
    case completed
    case cancelled
    case bluetoothUnavailable(String)
    case failed(String)
    case disconnected(String)

    var title: String {
        switch self {
        case .initializing: L10n.text("initializing")
        case .ready: L10n.text("ready")
        case .scanning: L10n.text("scanning")
        case .connecting: L10n.text("connecting")
        case .validatingAccessory: L10n.text("validating")
        case .waitingForANCSAuthorization: L10n.text("waiting_authorization")
        case .completed: L10n.text("complete")
        case .cancelled: L10n.text("cancelled")
        case .bluetoothUnavailable: L10n.text("unavailable")
        case .failed: L10n.text("failed")
        case .disconnected: L10n.text("disconnected")
        }
    }

    var detail: String {
        switch self {
        case .initializing:
            L10n.text("allow_bluetooth")
        case .ready:
            L10n.text("ready_detail")
        case .scanning:
            L10n.text("scanning_detail")
        case .connecting:
            L10n.text("connecting_detail")
        case .validatingAccessory:
            L10n.text("validating_detail")
        case .waitingForANCSAuthorization:
            L10n.text("authorization_detail")
        case .completed:
            L10n.text("complete_detail")
        case .cancelled:
            L10n.text("cancelled_detail")
        case let .bluetoothUnavailable(reason), let .failed(reason), let .disconnected(reason):
            reason
        }
    }

    var isRunning: Bool {
        switch self {
        case .scanning, .connecting, .validatingAccessory, .waitingForANCSAuthorization:
            true
        default:
            false
        }
    }
}

final class BluetoothOnboardingManager: NSObject, ObservableObject {
    @Published private(set) var phase: OnboardingPhase = .initializing
    @Published private(set) var bluetoothState = L10n.text("initializing")
    @Published private(set) var discoveredName: String?
    @Published private(set) var identityValidated = false
    @Published private(set) var pairingCommandAccepted = false
    @Published private(set) var ancsAuthorized = false
    @Published private(set) var logs: [String] = []

    var canStart: Bool {
        central.state == .poweredOn && !phase.isRunning
    }

    private var central: CBCentralManager!
    private var target: CBPeripheral?
    private var pairingCommandCharacteristic: CBCharacteristic?
    private var timeoutWorkItem: DispatchWorkItem?

    override init() {
        super.init()
        central = CBCentralManager(delegate: self, queue: .main)
        log("WristRelay Setup initialized")
    }

    func startOnboarding() {
        guard central.state == .poweredOn else {
            phase = .bluetoothUnavailable(L10n.text("enable_bluetooth"))
            return
        }

        stopCurrentAttempt(disconnect: true)
        identityValidated = false
        pairingCommandAccepted = false
        ancsAuthorized = false
        discoveredName = nil
        phase = .scanning
        log("Scanning exact onboarding service \(WristRelayProtocol.onboardingService.uuidString)")
        central.scanForPeripherals(
            withServices: [WristRelayProtocol.onboardingService],
            options: [CBCentralManagerScanOptionAllowDuplicatesKey: false]
        )
        scheduleTimeout()
    }

    func cancel() {
        stopCurrentAttempt(disconnect: true)
        phase = .cancelled
        log("User cancelled onboarding")
    }

    private func scheduleTimeout() {
        timeoutWorkItem?.cancel()
        let workItem = DispatchWorkItem { [weak self] in
            guard let self, self.phase.isRunning else { return }
            self.fail(L10n.text("timeout"))
        }
        timeoutWorkItem = workItem
        DispatchQueue.main.asyncAfter(deadline: .now() + 90, execute: workItem)
    }

    private func stopCurrentAttempt(disconnect: Bool) {
        central.stopScan()
        timeoutWorkItem?.cancel()
        timeoutWorkItem = nil
        let oldTarget = target
        target = nil
        pairingCommandCharacteristic = nil
        if disconnect, let oldTarget, oldTarget.state != .disconnected {
            central.cancelPeripheralConnection(oldTarget)
        }
    }

    private func fail(_ message: String) {
        log("FAILED: \(message)")
        stopCurrentAttempt(disconnect: true)
        phase = .failed(message)
    }

    private func evaluateCompletion() {
        guard identityValidated, pairingCommandAccepted else { return }
        guard ancsAuthorized else {
            phase = .waitingForANCSAuthorization
            log("Identity valid; waiting for iOS ANCS authorization")
            return
        }
        timeoutWorkItem?.cancel()
        timeoutWorkItem = nil
        phase = .completed
        log("Onboarding complete: identity valid and ANCS authorized")
    }

    private func log(_ message: String) {
        let stamp = Self.logFormatter.string(from: Date())
        logs.append("\(stamp) \(message)")
        Self.logger.notice("\(message, privacy: .public)")
        print("[WristRelaySetup] \(stamp) \(message)")
        if logs.count > 80 {
            logs.removeFirst(logs.count - 80)
        }
    }

    private static let logger = Logger(
        subsystem: "io.github.wristrelay.setup",
        category: "BluetoothOnboarding"
    )

    private static let logFormatter: DateFormatter = {
        let formatter = DateFormatter()
        formatter.locale = Locale(identifier: "en_US_POSIX")
        formatter.dateFormat = "HH:mm:ss.SSS"
        return formatter
    }()
}

extension BluetoothOnboardingManager: CBCentralManagerDelegate {
    func centralManagerDidUpdateState(_ central: CBCentralManager) {
        bluetoothState = switch central.state {
        case .unknown: L10n.text("bluetooth_unknown")
        case .resetting: L10n.text("bluetooth_resetting")
        case .unsupported: L10n.text("bluetooth_unsupported")
        case .unauthorized: L10n.text("bluetooth_unauthorized")
        case .poweredOff: L10n.text("bluetooth_off")
        case .poweredOn: L10n.text("bluetooth_on")
        @unknown default: L10n.text("bluetooth_unknown_state")
        }
        log("Central state changed: \(bluetoothState)")

        if central.state == .poweredOn {
            if !phase.isRunning && phase != .completed {
                phase = .ready
            }
        } else {
            stopCurrentAttempt(disconnect: false)
            let guidance = central.state == .unauthorized
                ? L10n.text("bluetooth_permission_help")
                : L10n.text("bluetooth_power_help")
            phase = .bluetoothUnavailable(guidance)
        }
    }

    func centralManager(
        _ central: CBCentralManager,
        didDiscover peripheral: CBPeripheral,
        advertisementData: [String: Any],
        rssi RSSI: NSNumber
    ) {
        guard phase == .scanning, target == nil else { return }
        target = peripheral
        peripheral.delegate = self
        discoveredName = (advertisementData[CBAdvertisementDataLocalNameKey] as? String)
            ?? peripheral.name
            ?? "WristRelay"
        central.stopScan()
        phase = .connecting
        log("Discovered exact WristRelay service name=\(discoveredName ?? "unknown") rssi=\(RSSI)")
        log("Connecting with CBConnectPeripheralOptionRequiresANCS=true")
        central.connect(
            peripheral,
            options: [CBConnectPeripheralOptionRequiresANCS: true]
        )
    }

    func centralManager(_ central: CBCentralManager, didConnect peripheral: CBPeripheral) {
        guard peripheral === target else { return }
        ancsAuthorized = peripheral.ancsAuthorized
        phase = .validatingAccessory
        log("Connected; initial ancsAuthorized=\(ancsAuthorized)")
        peripheral.discoverServices([WristRelayProtocol.onboardingService])
    }

    func centralManager(
        _ central: CBCentralManager,
        didFailToConnect peripheral: CBPeripheral,
        error: Error?
    ) {
        guard peripheral === target else { return }
        fail(L10n.format("connect_error", error?.localizedDescription ?? L10n.text("unknown_error")))
    }

    func centralManager(
        _ central: CBCentralManager,
        didDisconnectPeripheral peripheral: CBPeripheral,
        error: Error?
    ) {
        guard peripheral === target else { return }
        let reason = error?.localizedDescription ?? L10n.text("watch_disconnected")
        log("Disconnected: \(reason)")
        stopCurrentAttempt(disconnect: false)
        phase = .disconnected(reason)
    }

    #if os(iOS)
    func centralManager(_ central: CBCentralManager, didUpdateANCSAuthorizationFor peripheral: CBPeripheral) {
        guard peripheral === target else { return }
        ancsAuthorized = peripheral.ancsAuthorized
        log("ANCS authorization updated: \(ancsAuthorized)")
        evaluateCompletion()
    }
    #endif
}

extension BluetoothOnboardingManager: CBPeripheralDelegate {
    func peripheral(_ peripheral: CBPeripheral, didDiscoverServices error: Error?) {
        guard peripheral === target else { return }
        if let error {
            fail(L10n.format("service_error", error.localizedDescription))
            return
        }
        guard let service = peripheral.services?.first(where: {
            $0.uuid == WristRelayProtocol.onboardingService
        }) else {
            fail(L10n.text("missing_service"))
            return
        }
        log("Onboarding service discovered")
        peripheral.discoverCharacteristics(
            [
                WristRelayProtocol.identityCharacteristic,
                WristRelayProtocol.pairingCommandCharacteristic,
            ],
            for: service
        )
    }

    func peripheral(
        _ peripheral: CBPeripheral,
        didDiscoverCharacteristicsFor service: CBService,
        error: Error?
    ) {
        guard peripheral === target else { return }
        if let error {
            fail(L10n.format("characteristic_error", error.localizedDescription))
            return
        }
        guard let identity = service.characteristics?.first(where: {
            $0.uuid == WristRelayProtocol.identityCharacteristic
        }) else {
            fail(L10n.text("missing_identity"))
            return
        }
        guard let pairingCommand = service.characteristics?.first(where: {
            $0.uuid == WristRelayProtocol.pairingCommandCharacteristic
        }) else {
            fail(L10n.text("missing_pairing_command"))
            return
        }
        pairingCommandCharacteristic = pairingCommand
        log("Reading WristRelay identity characteristic")
        peripheral.readValue(for: identity)
    }

    func peripheral(
        _ peripheral: CBPeripheral,
        didUpdateValueFor characteristic: CBCharacteristic,
        error: Error?
    ) {
        guard peripheral === target,
              characteristic.uuid == WristRelayProtocol.identityCharacteristic else { return }
        if let error {
            fail(L10n.format("identity_error", error.localizedDescription))
            return
        }
        guard WristRelayProtocol.hasValidIdentity(characteristic.value) else {
            fail(L10n.text("identity_mismatch"))
            return
        }
        identityValidated = true
        log("WristRelay identity validated")
        guard let pairingCommandCharacteristic else {
            fail(L10n.text("pairing_command_lost"))
            return
        }
        log("Sending validated WristRelay pairing handshake")
        peripheral.writeValue(
            WristRelayProtocol.pairingCommand,
            for: pairingCommandCharacteristic,
            type: .withResponse
        )
    }

    func peripheral(
        _ peripheral: CBPeripheral,
        didWriteValueFor characteristic: CBCharacteristic,
        error: Error?
    ) {
        guard peripheral === target,
              characteristic.uuid == WristRelayProtocol.pairingCommandCharacteristic else { return }
        if let error {
            fail(L10n.format("handshake_rejected", error.localizedDescription))
            return
        }
        pairingCommandAccepted = true
        ancsAuthorized = peripheral.ancsAuthorized
        log("Pairing handshake accepted; current ancsAuthorized=\(ancsAuthorized)")
        evaluateCompletion()
    }
}
