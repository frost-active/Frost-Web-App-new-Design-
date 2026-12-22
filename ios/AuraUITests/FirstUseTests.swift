import XCTest

/// Walks through first use against the simulated Aura and keeps a picture of each screen.
final class FirstUseTests: XCTestCase {
    @MainActor
    func testFirstUse() {
        continueAfterFailure = false
        let app = XCUIApplication()
        app.launchArguments = ["--simulated-aura", "-onboardingDone", "NO"]
        app.launch()

        XCTAssertTrue(app.staticTexts["Welcome to FROST Aura"].waitForExistence(timeout: 20))
        picture("1-welcome")
        app.buttons["Skip"].tap()
        XCTAssertTrue(app.staticTexts["Pair with your Aura"].waitForExistence(timeout: 5))
        // The launch argument pins the setting for this run, so start again with first use finished.
        app.terminate()
        app.launchArguments = ["--simulated-aura", "-onboardingDone", "YES"]
        app.launch()

        XCTAssertTrue(app.buttons["Find device"].waitForExistence(timeout: 20))
        picture("2-not-connected")
        app.buttons["Find device"].tap()
        let found = app.buttons.matching(NSPredicate(format: "label BEGINSWITH 'FROST Aura'")).firstMatch
        XCTAssertTrue(found.waitForExistence(timeout: 10))
        picture("3-found")
        found.tap()

        XCTAssertTrue(app.staticTexts.matching(NSPredicate(format: "label BEGINSWITH 'Pairing'")).firstMatch.waitForExistence(timeout: 10))
        picture("4-pairing")
        XCTAssertTrue(app.buttons["Disconnect"].waitForExistence(timeout: 20))
        picture("5-connected")

        app.buttons["Set up bottle"].tap()
        XCTAssertTrue(app.staticTexts["Put your empty bottle on Aura."].waitForExistence(timeout: 20))
        picture("6-bottle-setup")
        XCTAssertTrue(app.staticTexts["Your bottle is saved. It holds 500 ml."].waitForExistence(timeout: 40))
        picture("7-bottle-saved")

        app.buttons["Disconnect"].tap()
        XCTAssertTrue(app.buttons["Reconnect"].waitForExistence(timeout: 5))
    }

    @MainActor
    private func picture(_ name: String) {
        let attachment = XCTAttachment(screenshot: XCUIScreen.main.screenshot())
        attachment.name = name
        attachment.lifetime = .keepAlways
        add(attachment)
    }
}
