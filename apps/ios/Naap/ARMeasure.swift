import ARKit
import SceneKit
import SwiftUI

enum Mode: String, CaseIterable, Identifiable {
    case length = "Length", area = "Area", height = "Height", board = "Board"
    var id: String { rawValue }
}

/// Everything the overlay draws, already in screen points.
struct Scene2D {
    var pts: [CGPoint?] = []
    var closed = false
    var labels: [(CGPoint, String)] = []
    var live: CGPoint?
    var rubber = false
    var reticle = 0            // 0 none, 1 searching, 2 found, 3 steady
    var heightLine: (CGPoint?, CGPoint?)?
    var big = ""
    var sub = ""
    var chip = ""
    var banner = ""
}

final class ARMeasure: NSObject, ObservableObject, ARSessionDelegate {
    @Published var scene = Scene2D()
    @Published var mode: Mode = .length { didSet { clear() } }
    @Published var hasLiDAR = false
    var unit: LenUnit = .cm

    let view = ARSCNView(frame: .zero)

    private var anchors: [ARAnchor] = []
    private var heightTop: Float?
    private var done = false
    private var samples: [(TimeInterval, SIMD3<Float>)] = []
    private var live: SIMD3<Float>?
    private var liveFull = false
    private var steady = false
    private var heldPlane: (SIMD3<Float>, SIMD3<Float>)?
    private var heldUntil: TimeInterval = 0
    private var lastHitAt: TimeInterval = 0
    private(set) var lastParts: [Part] = []

    override init() {
        super.init()
        view.session.delegate = self
        view.automaticallyUpdatesLighting = false
        view.rendersCameraGrain = false
    }

    func start() {
        guard ARWorldTrackingConfiguration.isSupported else {
            scene.banner = "This iPhone can't run AR."
            return
        }
        let c = ARWorldTrackingConfiguration()
        c.planeDetection = [.horizontal, .vertical]
        c.environmentTexturing = .none
        // LiDAR iPhones and iPads: a live 3D mesh makes points snap onto real surfaces.
        if ARWorldTrackingConfiguration.supportsSceneReconstruction(.mesh) {
            c.sceneReconstruction = .mesh
            hasLiDAR = true
        }
        if ARWorldTrackingConfiguration.supportsFrameSemantics(.sceneDepth) {
            c.frameSemantics.insert(.smoothedSceneDepth)
        }
        view.session.run(c, options: [.resetTracking, .removeExistingAnchors])
    }

    func pause() { view.session.pause() }

    // MARK: actions

    func add() {
        if done { clear() }
        guard let p = live, liveFull else {
            scene.banner = "Wait for the dot to settle on a surface."
            return
        }
        if mode == .height && anchors.count == 1 {
            if heightTop != nil { done = true }
            return
        }
        let a = ARAnchor(transform: simd_float4x4(translation: p))
        view.session.add(anchor: a)
        anchors.append(a)
        switch mode {
        case .length: if anchors.count == 2 { done = true }
        case .board: if anchors.count == 3 { done = true }
        case .area:
            let q = points()
            if q.count >= 3, simd_distance(q.first!, q.last!) < 0.03 {
                view.session.remove(anchor: anchors.removeLast())
                done = true
            }
        case .height: break
        }
        UIImpactFeedbackGenerator(style: .medium).impactOccurred()
    }

    func undo() {
        if mode == .height && done { done = false; return }
        done = false; heightTop = nil
        if let a = anchors.popLast() { view.session.remove(anchor: a) }
    }

    func clear() {
        anchors.forEach { view.session.remove(anchor: $0) }
        anchors.removeAll(); heightTop = nil; done = false; lastParts = []
    }

    /// Current anchor positions; ARKit nudges anchors as its map improves.
    private func points() -> [SIMD3<Float>] {
        let current = view.session.currentFrame?.anchors ?? []
        return anchors.map { a in
            (current.first { $0.identifier == a.identifier } ?? a).transform.translation
        }
    }

    // MARK: frame loop

    func session(_ session: ARSession, didUpdate frame: ARFrame) {
        let now = frame.timestamp
        let cam = frame.camera
        guard case .normal = cam.trackingState else {
            live = nil; samples.removeAll()
            var why = "Move the phone slowly to start."
            if case .limited(let r) = cam.trackingState {
                switch r {
                case .excessiveMotion: why = "Moving too fast. Slow down."
                case .insufficientFeatures: why = "Plain surface. Aim at something with texture."
                case .initializing, .relocalizing: why = "Move the phone slowly to start."
                @unknown default: break
                }
            }
            publish(frame, chip: "Starting AR", banner: why, reticle: 1)
            return
        }

        let center = CGPoint(x: view.bounds.midX, y: view.bounds.midY)
        var hit: SIMD3<Float>?
        var full = false
        var held = false

        // 1) mapped planes and the LiDAR mesh, 2) estimated surfaces
        for target in [ARRaycastQuery.Target.existingPlaneGeometry, .estimatedPlane] {
            guard let q = view.raycastQuery(from: center, allowing: target, alignment: .any),
                  let r = view.session.raycast(q).first else { continue }
            hit = r.worldTransform.translation
            full = true
            let n = SIMD3<Float>(r.worldTransform.columns.1.x, r.worldTransform.columns.1.y, r.worldTransform.columns.1.z)
            heldPlane = (hit!, simd_normalize(n)); heldUntil = now + 5; lastHitAt = now
            break
        }
        let camPos = cam.transform.translation
        let dir = -SIMD3<Float>(cam.transform.columns.2.x, cam.transform.columns.2.y, cam.transform.columns.2.z)
        if hit == nil, let hp = heldPlane, now < heldUntil {
            let den = simd_dot(hp.1, dir)
            if abs(den) > 0.64 {
                let t = simd_dot(hp.0 - camPos, hp.1) / den
                if t > 0.05 && t < 8 { hit = camPos + dir * t; full = true; held = true }
            }
        }

        if let h = hit, full {
            samples.append((now, h))
            samples.removeAll { now - $0.0 > 0.32 }
            let m = SIMD3<Float>(Geo.median(samples.map { $0.1.x }), Geo.median(samples.map { $0.1.y }), Geo.median(samples.map { $0.1.z }))
            let spread = samples.map { simd_distance($0.1, m) }.max() ?? 1
            steady = samples.count >= 5 && spread < 0.004
            live = m
        } else {
            samples.removeAll(); steady = false; live = hit
        }
        liveFull = full && hit != nil

        if mode == .height, !done, let base = points().first {
            heightTop = Geo.rayHeight(base: base, origin: camPos, dir: dir).flatMap { $0 > 0 ? $0 : nil }
        }

        let chip: String
        if live == nil { chip = "" }
        else if held { chip = "Held surface" }
        else if steady { chip = hasLiDAR ? "Steady · LiDAR" : "Steady" }
        else { chip = "Hold still…" }
        var banner = ""
        if !liveFull {
            banner = lastHitAt == 0 ? "Point at the floor and move the phone slowly." :
                (now - lastHitAt > 2.5 ? "Surface lost. Aim back at the floor or wall." : "")
        }
        publish(frame, chip: chip, banner: banner, reticle: live == nil ? 1 : (steady ? 3 : 2))
    }

    private func publish(_ frame: ARFrame, chip: String, banner: String, reticle: Int) {
        let u = unit
        func scr(_ p: SIMD3<Float>?) -> CGPoint? {
            guard let p else { return nil }
            let v = view.projectPoint(SCNVector3(p.x, p.y, p.z))
            if v.z < 0 || v.z > 1 { return nil }
            return CGPoint(x: CGFloat(v.x), y: CGFloat(v.y))
        }
        var p = points()
        var s = Scene2D()
        s.live = scr(live); s.reticle = reticle; s.chip = chip; s.banner = banner
        var parts: [Part] = []

        func labels(_ list: [SIMD3<Float>], close: Bool) {
            let n = list.count
            guard n >= 2 else { return }
            let e = (close && n > 2) ? n : n - 1
            for i in 0..<e {
                let a = list[i], b = list[(i + 1) % n]
                if let sa = scr(a), let sb = scr(b) { s.labels.append((beside(sa, sb, 18), u.len(simd_distance(a, b)))) }
            }
        }

        switch mode {
        case .length:
            s.rubber = !done && p.count == 1 && live != nil
            let q = (!done && liveFull && p.count == 1 && live != nil) ? p + [live!] : p
            if q.count == 2 {
                let d = simd_distance(q[0], q[1])
                s.big = u.len(d); parts = [Part(k: "len", v: d)]
                s.sub = done ? "Tap + to start again" : "Tap + to set the end"
                if done { labels(q, close: false) }
            } else { s.sub = p.isEmpty ? "Tap + to set the start" : "" }
        case .area:
            s.rubber = !done && !p.isEmpty && live != nil
            s.closed = done
            labels(p, close: done)
            let q = (!done && liveFull && p.count >= 2 && live != nil) ? p + [live!] : p
            if q.count >= 3 {
                let a = Geo.polyArea(q), per = Geo.pathLen(q, closed: true)
                s.big = u.area(a)
                s.sub = "Perimeter \(u.len(per))" + (done ? "" : " · tap the first point to close")
                parts = [Part(k: "area", v: a), Part(k: "per", v: per)]
            } else { s.sub = "Tap + on each corner" }
        case .height:
            if let base = p.first {
                if let h = heightTop {
                    let top = base + SIMD3<Float>(0, h, 0)
                    s.heightLine = (scr(base), scr(top))
                    s.big = u.len(h); parts = [Part(k: "h", v: h)]
                    if let st = scr(top) { s.labels.append((CGPoint(x: st.x + 60, y: st.y), u.len(h))) }
                }
                s.sub = done ? "Tap + to start again" : "Aim at the top, then tap +"
            } else { s.sub = "Tap + where it meets the floor" }
        case .board:
            if p.count == 3 { p.append(p[0] + (p[2] - p[1])); s.closed = true }
            else { s.rubber = !done && !p.isEmpty && live != nil }
            labels(p, close: s.closed)
            if p.count == 4 {
                let w = simd_distance(p[0], p[1]), h = simd_distance(p[1], p[2])
                let ang = Geo.angle(p[0], p[1], p[2])
                s.big = "\(u.len(w)) × \(u.len(h))"
                s.sub = String(format: "Area %@ · corner %.1f°%@", u.area(w * h), ang, abs(ang - 90) < 0.6 ? " (square)" : "")
                parts = [Part(k: "w", v: w), Part(k: "ht", v: h), Part(k: "area", v: w * h), Part(k: "diag", v: simd_distance(p[0], p[2]))]
            } else { s.sub = "Tap + on 3 corners: top left, top right, bottom right" }
        }
        s.pts = p.map { scr($0) }
        lastParts = parts
        DispatchQueue.main.async { self.scene = s }
    }

    private func beside(_ a: CGPoint, _ b: CGPoint, _ by: CGFloat) -> CGPoint {
        let ang = atan2(b.y - a.y, b.x - a.x)
        return CGPoint(x: (a.x + b.x) / 2 - sin(ang) * by, y: (a.y + b.y) / 2 + cos(ang) * by)
    }
}

extension simd_float4x4 {
    init(translation t: SIMD3<Float>) {
        self = matrix_identity_float4x4
        columns.3 = SIMD4<Float>(t.x, t.y, t.z, 1)
    }
    var translation: SIMD3<Float> { SIMD3<Float>(columns.3.x, columns.3.y, columns.3.z) }
}

struct ARContainer: UIViewRepresentable {
    let model: ARMeasure
    func makeUIView(context: Context) -> ARSCNView { model.view }
    func updateUIView(_ uiView: ARSCNView, context: Context) {}
}
