import XCTest
@testable import FrostCore

/// Answers from a list, in order.
@MainActor
private final class ScriptedLink: FrostLink {
    var isConnected = true
    var sent: [String] = []
    var replies: [String]
    init(_ replies: [String]) { self.replies = replies }
    func write(_ text: String) async throws { sent.append(text) }
    func read() async throws -> String { replies.removeFirst() }
}

/// One reply slot, refuses changes until paired and applies habits in the background, like the Frost_Spiritual firmware.
@MainActor
private final class PairingLink: FrostLink {
    var isConnected = true
    var sent: [String] = []
    private var slot = ""
    private var encrypted = false
    private var readsUntilPaired: Int?
    private var readsUntilApplied: Int?
    private let accepts: Bool
    private let dropsWhilePairing: Bool

    init(accepts: Bool = true, dropsWhilePairing: Bool = false) {
        self.accepts = accepts
        self.dropsWhilePairing = dropsWhilePairing
    }

    func write(_ text: String) async throws {
        sent.append(text)
        if text == "MAC:GET" { slot = "DEVICE_MAC:AA"; return }
        if text.hasPrefix("JSON_CHUNK:") { return }
        guard encrypted else {
            slot = "ERROR:NOT_ENCRYPTED"
            if readsUntilPaired == nil { readsUntilPaired = 3 }
            return
        }
        switch text {
        case "JSON_BEGIN": slot = "OK:JSON_BEGIN"
        case "JSON_END": slot = "OK:JSON_QUEUED"; readsUntilApplied = 3
        default: slot = "OK"
        }
    }

    func read() async throws -> String {
        if let left = readsUntilPaired, !encrypted {
            readsUntilPaired = left - 1
            if left == 1 {
                if dropsWhilePairing { isConnected = false; throw URLError(.networkConnectionLost) }
                if accepts { encrypted = true; slot = "OK:ENCRYPTED"; throw URLError(.timedOut) }
            }
        }
        if let left = readsUntilApplied {
            readsUntilApplied = left - 1
            if left == 1 { slot = "OK:JSON_APPLIED"; readsUntilApplied = nil }
        }
        return slot
    }
}

@MainActor
final class FrostCoreTests: XCTestCase {
    private func session(_ link: FrostLink) -> FrostSession { FrostSession(link: link, sleep: { _ in await Task.yield() }) }

    private func failure(_ body: () async throws -> Void) async -> String? {
        do { try await body(); return nil } catch { return error.localizedDescription }
    }

    // MARK: Pairing and sending

    func testReadingWorksUnpairedAndTheFirstChangePairsOnce() async throws {
        let link = PairingLink()
        let session = session(link)
        var pairings = 0
        session.onPairing = { pairings += 1 }
        let mac = try await session.readMac()
        XCTAssertEqual(mac, "AA")
        XCTAssertEqual(pairings, 0)
        try await session.syncTime()
        try await session.cancelBottleSetup()
        XCTAssertEqual(pairings, 1)
        XCTAssertEqual(link.sent.last, "BOTTLE:LEARN_CANCEL")
    }

    func testRefusedPairingEndsWithAPlainMessage() async {
        let message = await failure { try await session(PairingLink(accepts: false)).syncTime() }
        XCTAssertEqual(message, DeviceMessages.pairingFailed)
    }

    func testLosingTheLinkWhilePairingStopsAtOnce() async {
        let link = PairingLink(dropsWhilePairing: true)
        let message = await failure { try await session(link).syncTime() }
        XCTAssertNotNil(message)
        XCTAssertEqual(link.sent.count, 1)
    }

    func testHabitsArriveWholeAndCountOnlyWhenApplied() async throws {
        let link = PairingLink()
        let json = "{\"name\":\"" + String(repeating: "é👍", count: 60) + "\"}"
        try await session(link).sendConfiguration(json: json)
        let chunks = link.sent.filter { $0.hasPrefix("JSON_CHUNK:") }.map { String($0.dropFirst(11)) }
        XCTAssertEqual(chunks.joined(), json)
        // iPhones offer at least 182 bytes for one write to Aura.
        XCTAssertTrue(chunks.allSatisfy { $0.unicodeScalars.count <= 40 && $0.utf8.count + 11 <= 182 })
        XCTAssertEqual(link.sent.last, "JSON_END")
    }

    func testHabitsThatAreNeverAppliedOrAreRejectedFail() async {
        let stuck = ScriptedLink(["OK:JSON_BEGIN"] + Array(repeating: "OK:JSON_QUEUED", count: 100))
        let timeout = await failure { try await session(stuck).sendConfiguration(json: "{}") }
        XCTAssertEqual(timeout, DeviceMessages.noAnswer)
        let rejected = await failure { try await session(ScriptedLink(["OK:JSON_BEGIN", "OK:JSON_QUEUED", "ERROR:JSON_PARSE_FAILED"])).sendConfiguration(json: "{}") }
        XCTAssertEqual(rejected, "Aura couldn't use these habits. Check your habits and sync again.")
    }

    func testBusyAuraIsAskedAgain() async throws {
        let link = ScriptedLink(["ERROR:BUSY", "ERROR:BUSY", "OK"])
        try await session(link).syncTime()
        XCTAssertEqual(link.sent.count, 3)
    }

    func testOverlappingCommandsDoNotMixReplies() async throws {
        let link = ScriptedLink(["DEVICE_MAC:AA", "OTA_INFO:version=1.2,busy=no"])
        let session = session(link)
        async let mac = session.readMac()
        await Task.yield()
        async let version = session.readVersion()
        let result = try await (mac, version)
        XCTAssertEqual(result.0, "AA")
        XCTAssertEqual(result.1, "1.2.0")
    }

    // MARK: Bottle setup

    private func bottle(_ state: Int, _ values: String = "capacity=0", saved: Int = 0) -> String { "BOTTLE:state=\(state),valid=\(saved),\(values)" }

    func testBottleIsSavedOnlyWhenSetupHasFinished() async throws {
        var steps: [String] = []
        try await session(ScriptedLink([bottle(0), "OK", bottle(0), bottle(1), bottle(3), bottle(8)])).setUpBottle { steps.append($0) }
        XCTAssertEqual(steps, ["Take your bottle off Aura.", "Put your empty bottle on Aura."])

        let old = bottle(0, "capacity=500", saved: 1)
        try await session(ScriptedLink([old, "OK", bottle(7), bottle(0, "capacity=750", saved: 1)])).setUpBottle { _ in }
        let unchanged = await failure { try await session(ScriptedLink([old, "OK", bottle(7), old])).setUpBottle { _ in } }
        XCTAssertNotNil(unchanged)
        let cancelled = await failure { try await session(ScriptedLink([bottle(0), "OK", bottle(1), bottle(9)])).setUpBottle { _ in } }
        XCTAssertEqual(cancelled, "Bottle setup was cancelled. Your bottle was not changed.")
    }

    // MARK: Texts and formats

    func testNoDeviceCodeReachesTheUser() {
        for code in ["ERROR:NOT_ENCRYPTED", "ERROR:JSON_BEGIN_REQUIRED", "ERROR:NEW_THING", "ERROR:SET time failed", "nonsense=1"] {
            XCTAssertNil(DeviceMessages.error(code).firstMatch(of: /ERROR|_|=|JSON|BLE/), code)
        }
    }

    func testAttentionNamesTheMostImportantLastingProblemOnly() {
        XCTAssertEqual(DeviceMessages.activeProblems("OK:ERRORS:active=03,30;log=03@17"), [3, 30])
        XCTAssertEqual(DeviceMessages.activeProblems("OK:ERRORS:active=;log="), [])
        XCTAssertEqual(DeviceMessages.attention([8, 3])?.hasPrefix("The speaker"), true)
        XCTAssertNil(DeviceMessages.attention([30, 36, 40]))
    }

    func testFormats() throws {
        XCTAssertEqual(FrostProtocol.setTime(Date(timeIntervalSince1970: 0), timeZone: .gmt), "SET 1970-01-01 00:00:00")
        XCTAssertEqual(BottleReply("BOTTLE:state=0,valid=1,empty=210.0,full=710.0,capacity=500")?.capacityMl, 500)
        XCTAssertNil(BottleReply("OK"))
        XCTAssertTrue(FrostProtocol.isFrostName("FROST-AURA-0002"))
        XCTAssertFalse(FrostProtocol.isFrostName("Headphones"))
        XCTAssertThrowsError(try FrostProtocol.parseMac("OK"))
    }
}
