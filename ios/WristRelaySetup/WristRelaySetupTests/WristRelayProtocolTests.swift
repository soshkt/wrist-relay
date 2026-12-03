import CoreBluetooth
import Foundation
import XCTest
@testable import WristRelaySetup

final class WristRelayProtocolTests: XCTestCase {
    /// Must match WristRelayUuids on the watch (see WristRelayUuidsTest.kt).
    func testUuidsMatchWatchProtocol() {
        XCTAssertEqual(WristRelayProtocol.onboardingService, CBUUID(string: "65D0F568-8DF2-4C67-B1A6-0F9E4A5C7D20"))
        XCTAssertEqual(WristRelayProtocol.identityCharacteristic, CBUUID(string: "65D0F569-8DF2-4C67-B1A6-0F9E4A5C7D20"))
        XCTAssertEqual(
            WristRelayProtocol.pairingCommandCharacteristic,
            CBUUID(string: "65D0F56A-8DF2-4C67-B1A6-0F9E4A5C7D20")
        )
    }

    func testExpectedIdentityIsAccepted() {
        XCTAssertTrue(WristRelayProtocol.hasValidIdentity(Data("WristRelay/1".utf8)))
        XCTAssertEqual(WristRelayProtocol.pairingCommand, Data("PAIR/1".utf8))
    }

    func testUnknownAndMissingIdentitiesAreRejected() {
        for value in ["Other/1", "WristRelay/2", "wristrelay/1", "WristRelay/1\0", ""] {
            XCTAssertFalse(WristRelayProtocol.hasValidIdentity(Data(value.utf8)), value)
        }
        XCTAssertFalse(WristRelayProtocol.hasValidIdentity(nil))
    }

    func testPairingCommandRequiresExactValue() {
        XCTAssertTrue(WristRelayProtocol.hasValidPairingCommand(Data("PAIR/1".utf8)))
        for value in ["PAIR/2", "pair/1", "PAIR/1\0", ""] {
            XCTAssertFalse(WristRelayProtocol.hasValidPairingCommand(Data(value.utf8)), value)
        }
        XCTAssertFalse(WristRelayProtocol.hasValidPairingCommand(nil))
    }
}
