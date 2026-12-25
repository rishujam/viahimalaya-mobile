import SwiftUI
import UIKit

/// The Android app's colours (ui/MyApplicationTheme.kt), light and dark.
enum Theme {
    static let background = dynamic(light: 0xF5F4EE, dark: 0x1A1F1A)
    static let onBackground = dynamic(light: 0x1A1F1A, dark: 0xF5F4EE)
    static let surface = dynamic(light: 0xFFFFFF, dark: 0x2A2F2A)
    static let onSurface = dynamic(light: 0x1A1F1A, dark: 0xF5F4EE)
    static let onSurfaceVariant = dynamic(light: 0x7A7A6E, dark: 0xAAA89E)
    static let outline = dynamic(light: 0xEBE9E2, dark: 0x7A7A6E)
    static let primary = Color(hex: 0x466638)

    private static func dynamic(light: UInt32, dark: UInt32) -> Color {
        Color(UIColor { $0.userInterfaceStyle == .dark ? UIColor(hex: dark) : UIColor(hex: light) })
    }
}

extension UIColor {
    convenience init(hex: UInt32) {
        self.init(red: CGFloat((hex >> 16) & 0xFF) / 255, green: CGFloat((hex >> 8) & 0xFF) / 255,
                  blue: CGFloat(hex & 0xFF) / 255, alpha: 1)
    }
}

extension Color {
    init(hex: UInt32) { self.init(UIColor(hex: hex)) }
}
