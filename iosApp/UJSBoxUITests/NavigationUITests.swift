import XCTest

@MainActor
final class NavigationUITests: XCTestCase {
    private func openTab(_ name: String) -> XCUIApplication {
        continueAfterFailure = false
        let app = XCUIApplication()
        app.launchEnvironment["UJSBOX_UI_TEST"] = "1"
        app.launch()
        let tab = app.tabBars.buttons[name]
        XCTAssertTrue(tab.waitForExistence(timeout: 15))
        tab.tap()
        return app
    }

    func testToday() {
        let app = openTab("今日")
        XCTAssertTrue(app.buttons["登录校内账号"].waitForExistence(timeout: 10))
    }

    func testAcademicTimetableAndGrades() {
        let app = openTab("课表")
        let picker = app.segmentedControls
        XCTAssertTrue(picker.buttons["成绩"].waitForExistence(timeout: 10))
        picker.buttons["成绩"].tap()
        XCTAssertTrue(app.staticTexts["成绩概览"].waitForExistence(timeout: 10))
        picker.buttons["课表"].tap()
        XCTAssertTrue(app.buttons["上一周"].waitForExistence(timeout: 10))
    }

    func testServicesAndLaundryReminder() {
        let app = openTab("服务")
        XCTAssertTrue(app.searchFields.firstMatch.waitForExistence(timeout: 10))
        XCTAssertTrue(app.buttons["校园邮箱"].firstMatch.waitForExistence(timeout: 10))
        let laundry = app.buttons["胖乖洗衣"].firstMatch
        for _ in 0..<5 where !(laundry.exists && laundry.isHittable) {
            app.swipeUp()
        }
        XCTAssertTrue(laundry.waitForExistence(timeout: 10))
        laundry.tap()
        XCTAssertTrue(app.buttons["设置提醒"].waitForExistence(timeout: 10))
        app.buttons["设置提醒"].tap()
        XCTAssertTrue(app.navigationBars["设备提醒"].waitForExistence(timeout: 10))
        app.buttons["关闭"].tap()
        XCTAssertTrue(app.buttons["扫码添加"].waitForExistence(timeout: 10))

        // Switching tabs retains the service stack, including its current device page.
        app.tabBars.buttons["我的"].tap()
        XCTAssertTrue(app.buttons["今日首页自定义"].waitForExistence(timeout: 10))
        app.tabBars.buttons["服务"].tap()
        XCTAssertTrue(app.buttons["设置提醒"].waitForExistence(timeout: 10))
        app.segmentedControls.buttons["趣智饮水"].tap()
        XCTAssertTrue(app.buttons["扫码绑定饮水机"].waitForExistence(timeout: 10))
        app.segmentedControls.buttons["胖乖洗衣"].tap()
        XCTAssertTrue(app.buttons["设置提醒"].waitForExistence(timeout: 10))
    }

    func testMe() {
        let app = openTab("我的")
        XCTAssertTrue(app.buttons["今日首页自定义"].waitForExistence(timeout: 10))
    }
}
