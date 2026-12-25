import Foundation
import simd

enum LenUnit: String, CaseIterable, Codable {
    case mm, cm, m, inch = "in", ft

    var label: String { rawValue }
    var imperial: Bool { self == .inch || self == .ft }

    func len(_ m: Float) -> String {
        switch self {
        case .mm: return "\(Int((m * 1000).rounded())) mm"
        case .cm: return String(format: "%.1f cm", m * 100)
        case .m: return String(format: "%.3f m", m)
        case .inch: return String(format: "%.2f in", m / 0.0254)
        case .ft:
            let fr = ["", "⅛", "¼", "⅜", "½", "⅝", "¾", "⅞"]
            let t = (m / 0.0254 * 8).rounded() / 8
            var f = Int(floor(t / 12)); let i = t - Float(f) * 12
            var w = Int(floor(i)); var r = Int(((i - Float(w)) * 8).rounded())
            if r == 8 { w += 1; r = 0 }
            if w == 12 { f += 1; w = 0 }
            return "\(f)′ \(w)\(fr[r])″"
        }
    }

    func area(_ a: Float) -> String {
        if imperial { return String(format: "%.2f ft²", a / 0.09290304) }
        if (self == .mm || self == .cm) && a < 0.1 { return "\(Int((a * 1e4).rounded())) cm²" }
        return String(format: "%.2f m²", a)
    }

    var next: LenUnit {
        let all = LenUnit.allCases
        return all[(all.firstIndex(of: self)! + 1) % all.count]
    }
}

enum Geo {
    static func polyArea(_ p: [SIMD3<Float>]) -> Float {
        guard p.count > 2 else { return 0 }
        var n = SIMD3<Float>(repeating: 0)
        for i in p.indices { n += simd_cross(p[i], p[(i + 1) % p.count]) }
        return simd_length(n) / 2
    }

    static func pathLen(_ p: [SIMD3<Float>], closed: Bool) -> Float {
        var s: Float = 0
        for i in 1..<max(p.count, 1) { s += simd_distance(p[i - 1], p[i]) }
        if closed && p.count > 2 { s += simd_distance(p.last!, p[0]) }
        return s
    }

    static func angle(_ a: SIMD3<Float>, _ b: SIMD3<Float>, _ c: SIMD3<Float>) -> Float {
        let u = a - b, v = c - b
        let d = simd_length(u) * simd_length(v)
        guard d > 0 else { return 0 }
        return acos(max(-1, min(1, simd_dot(u, v) / d))) * 180 / .pi
    }

    /// Height above [base] where the camera ray passes closest to the vertical line through it.
    static func rayHeight(base b: SIMD3<Float>, origin c: SIMD3<Float>, dir d: SIMD3<Float>) -> Float? {
        let up = SIMD3<Float>(0, 1, 0), w = b - c
        let aa = simd_dot(up, up), bb = simd_dot(up, d), cc = simd_dot(d, d), dd = simd_dot(up, w), ee = simd_dot(d, w)
        let den = aa * cc - bb * bb
        guard abs(den) > 1e-6 else { return nil }
        let t = (bb * ee - cc * dd) / den
        let s = (aa * ee - bb * dd) / den
        return s > 0 ? t : nil
    }

    static func median(_ v: [Float]) -> Float {
        let s = v.sorted(), n = s.count
        return n % 2 == 1 ? s[n / 2] : (s[n / 2 - 1] + s[n / 2]) / 2
    }
}

struct Part: Codable, Hashable { var k: String; var v: Float }

struct SavedItem: Codable, Identifiable, Hashable {
    var id = UUID()
    var label: String
    var date: Date
    var parts: [Part]

    func describe(_ u: LenUnit) -> String {
        let names = ["len": "Length", "area": "Area", "per": "Perimeter", "h": "Height", "w": "Width",
                     "ht": "Height", "diag": "Diagonal", "floor": "Floor", "wall": "Walls", "vol": "Volume"]
        return parts.map { p in
            let v: String
            switch p.k {
            case "area", "floor", "wall": v = u.area(p.v)
            case "vol": v = String(format: "%.2f m³", p.v)
            default: v = u.len(p.v)
            }
            return "\(names[p.k] ?? p.k): \(v)"
        }.joined(separator: "\n")
    }
}

final class SavedStore: ObservableObject {
    @Published var items: [SavedItem] = [] { didSet { persist() } }
    @Published var unit: LenUnit = .cm { didSet { UserDefaults.standard.set(unit.rawValue, forKey: "unit") } }

    init() {
        if let d = UserDefaults.standard.data(forKey: "saved"),
           let v = try? JSONDecoder().decode([SavedItem].self, from: d) { items = v }
        if let u = UserDefaults.standard.string(forKey: "unit"), let v = LenUnit(rawValue: u) { unit = v }
    }

    private func persist() {
        if let d = try? JSONEncoder().encode(items) { UserDefaults.standard.set(d, forKey: "saved") }
    }
}
