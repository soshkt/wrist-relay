import Foundation
import XCTest
@testable import WristRelaySetup

final class WristRelayProtocolTests: XCTestCase {
    func testExpectedIdentityIsAccepted() {
        XCTAssertTrue(WristRelayProtocol.hasValidIdentity(Data("WristRelay/1".utf8)))
        XCTAssertEqual(WristRelayProtocol.pairingCommand, Data("PAIR/1".utf8))
    }

    func testUnknownAndMissingIdentitiesAreRejected() {
        XCTAssertFalse(WristRelayProtocol.hasValidIdentity(Data("Other/1".utf8)))
        XCTAssertFalse(WristRelayProtocol.hasValidIdentity(nil))
    }

    func testPairingCommandRequiresExactValue() {
        XCTAssertTrue(WristRelayProtocol.hasValidPairingCommand(Data("PAIR/1".utf8)))
        XCTAssertFalse(WristRelayProtocol.hasValidPairingCommand(Data("PAIR/2".utf8)))
        XCTAssertFalse(WristRelayProtocol.hasValidPairingCommand(nil))
    }
}
