import CoreBluetooth
import Foundation

enum WristRelayProtocol {
    static let onboardingService = CBUUID(string: "65D0F568-8DF2-4C67-B1A6-0F9E4A5C7D20")
    static let identityCharacteristic = CBUUID(string: "65D0F569-8DF2-4C67-B1A6-0F9E4A5C7D20")
    static let pairingCommandCharacteristic = CBUUID(string: "65D0F56A-8DF2-4C67-B1A6-0F9E4A5C7D20")
    static let expectedIdentity = Data("WristRelay/1".utf8)
    static let pairingCommand = Data("PAIR/1".utf8)

    static func hasValidIdentity(_ data: Data?) -> Bool {
        data == expectedIdentity
    }

    static func hasValidPairingCommand(_ data: Data?) -> Bool {
        data == pairingCommand
    }
}
