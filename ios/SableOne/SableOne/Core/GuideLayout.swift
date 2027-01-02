import CoreGraphics
import Foundation

enum GuideLayout {
    static let channelWidth: CGFloat = 108
    static let rowHeight: CGFloat = 74
    static let headerHeight: CGFloat = 30
    static let pointsPerMinute: CGFloat = 3.4
    static let windowHours = 8

    static func windowStart(now: Date = Date()) -> Date {
        GuideTime.floorToHalfHour(now)
    }

    static func windowEnd(now: Date = Date()) -> Date {
        windowStart(now: now).addingTimeInterval(TimeInterval(windowHours * 3600))
    }

    static func x(_ date: Date, windowStart: Date) -> CGFloat {
        CGFloat(date.timeIntervalSince(windowStart) / 60) * pointsPerMinute
    }

    static func width(from start: Date, to end: Date) -> CGFloat {
        max(0, CGFloat(end.timeIntervalSince(start) / 60) * pointsPerMinute)
    }

    static func contentWidth(now: Date = Date()) -> CGFloat {
        width(from: windowStart(now: now), to: windowEnd(now: now))
    }

    static func maxScroll(viewport: CGFloat, now: Date = Date()) -> CGFloat {
        max(0, contentWidth(now: now) - viewport)
    }
}
