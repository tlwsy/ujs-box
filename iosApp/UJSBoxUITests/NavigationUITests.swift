import XCTest

@MainActor
final class NavigationUITests: XCTestCase {
    @discardableResult
    private func openTab(_ name: String, expecting target: (XCUIApplication) -> XCUIElement) -> XCUIApplication {
        continueAfterFailure = false
        let app = XCUIApplication()
        app.launchEnvironment["UJSBOX_UI_TEST"] = "1"
        app.launch()
        selectTab(name, in: app, expecting: target(app))
        return app
    }

    private func selectTab(_ name: String, in app: XCUIApplication, expecting target: XCUIElement) {
        let tab = app.tabBars.buttons[name]
        guard tab.waitForExistence(timeout: 60) else {
            XCTFail("未找到底部标签「\(name)」")
            return
        }

        // Cold launch can drop a tap while the first screen replaces its skeleton.
        let hittable = NSPredicate(format: "isHittable == true")
        for _ in 0..<3 {
            let ready = XCTNSPredicateExpectation(predicate: hittable, object: tab)
            guard XCTWaiter.wait(for: [ready], timeout: 5) == .completed else { continue }
            if target.exists { return }
            tab.tap()
            if target.waitForExistence(timeout: 5) { return }
        }
        XCTFail("切换到「\(name)」后未找到目标元素 \(target)")
    }

    func testToday() {
        openTab("今日") { $0.buttons["登录校内账号"] }
    }

    func testAcademicTimetableAndGrades() {
        let app = openTab("课表") { $0.segmentedControls.buttons["成绩"] }
        let picker = app.segmentedControls
        picker.buttons["成绩"].tap()
        XCTAssertTrue(app.staticTexts["成绩概览"].waitForExistence(timeout: 10))
        picker.buttons["课表"].tap()
        XCTAssertTrue(app.buttons["上一周"].waitForExistence(timeout: 10))
    }

    func testServicesAndLaundryReminder() {
        let app = openTab("服务") { $0.searchFields.firstMatch }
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
        selectTab("我的", in: app, expecting: app.buttons["今日首页自定义"])
        selectTab("服务", in: app, expecting: app.buttons["设置提醒"])
        app.segmentedControls.buttons["趣智饮水"].tap()
        XCTAssertTrue(app.buttons["扫码绑定饮水机"].waitForExistence(timeout: 10))
        app.segmentedControls.buttons["胖乖洗衣"].tap()
        XCTAssertTrue(app.buttons["设置提醒"].waitForExistence(timeout: 10))
    }

    func testMe() {
        openTab("我的") { $0.buttons["今日首页自定义"] }
    }
}
