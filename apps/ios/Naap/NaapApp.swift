import SwiftUI

@main
struct NaapApp: App {
    @StateObject private var store = SavedStore()
    var body: some Scene {
        WindowGroup {
            MeasureView()
                .environmentObject(store)
                .preferredColorScheme(.dark)
        }
    }
}

extension Color {
    static let gold = Color(red: 1, green: 0.824, blue: 0.247)
    static let goldLight = Color(red: 1, green: 0.945, blue: 0.722)
    static let ink = Color(red: 0.957, green: 0.949, blue: 0.925)
}

struct MeasureView: View {
    @EnvironmentObject var store: SavedStore
    @StateObject private var ar = ARMeasure()
    @State private var showSaved = false
    @State private var showRoom = false
    @State private var saveName = ""
    @State private var askSave = false

    var body: some View {
        ZStack {
            ARContainer(model: ar).ignoresSafeArea()
            Overlay(scene: ar.scene).ignoresSafeArea().allowsHitTesting(false)

            VStack(spacing: 0) {
                HStack(spacing: 8) {
                    glassButton("list.bullet") { showSaved = true }
                    Picker("Mode", selection: $ar.mode) {
                        ForEach(Mode.allCases) { Text($0.rawValue).tag($0) }
                    }
                    .pickerStyle(.segmented)
                    Button(store.unit.label) { store.unit = store.unit.next; ar.unit = store.unit }
                        .font(.system(size: 14, weight: .bold))
                        .frame(width: 48, height: 40)
                        .background(.ultraThinMaterial, in: RoundedRectangle(cornerRadius: 14))
                        .foregroundStyle(Color.ink)
                }
                .padding(.horizontal, 12)
                .padding(.top, 6)

                if RoomScan.supported {
                    Button { showRoom = true } label: {
                        Label("Scan the whole room (LiDAR)", systemImage: "cube.transparent")
                            .font(.system(size: 13, weight: .semibold))
                            .padding(.horizontal, 14).padding(.vertical, 8)
                            .background(.ultraThinMaterial, in: Capsule())
                    }
                    .foregroundStyle(Color.gold)
                    .padding(.top, 8)
                }
                Spacer()

                HStack {
                    glassButton("arrow.uturn.backward", size: 60) { ar.undo() }
                        .simultaneousGesture(LongPressGesture().onEnded { _ in ar.clear() })
                    Spacer()
                    Button { ar.add() } label: {
                        Image(systemName: "plus")
                            .font(.system(size: 34, weight: .semibold))
                            .foregroundStyle(.black)
                            .frame(width: 84, height: 84)
                            .background(Circle().fill(ar.scene.reticle == 3 ? Color.gold : .white))
                            .overlay(Circle().stroke(.white.opacity(0.3), lineWidth: 5).padding(-5))
                    }
                    Spacer()
                    glassButton("checkmark", size: 60) {
                        guard !ar.lastParts.isEmpty else { return }
                        saveName = ""; askSave = true
                    }
                }
                .padding(.horizontal, 28)
                .padding(.bottom, 24)
            }
        }
        .onAppear { ar.unit = store.unit; ar.start() }
        .onDisappear { ar.pause() }
        .sheet(isPresented: $showSaved) { SavedList().environmentObject(store) }
        .fullScreenCover(isPresented: $showRoom) {
            RoomScan { parts in
                store.items.insert(SavedItem(label: "Room scan", date: .now, parts: parts), at: 0)
            }
        }
        .alert("Save measurement", isPresented: $askSave) {
            TextField("Name (optional)", text: $saveName)
            Button("Save") {
                let name = saveName.isEmpty ? "\(ar.mode.rawValue) \(Date.now.formatted(date: .omitted, time: .shortened))" : saveName
                store.items.insert(SavedItem(label: name, date: .now, parts: ar.lastParts), at: 0)
            }
            Button("Cancel", role: .cancel) {}
        } message: {
            Text(SavedItem(label: "", date: .now, parts: ar.lastParts).describe(store.unit))
        }
    }

    private func glassButton(_ icon: String, size: CGFloat = 40, action: @escaping () -> Void) -> some View {
        Button(action: action) {
            Image(systemName: icon)
                .font(.system(size: size * 0.38, weight: .semibold))
                .frame(width: size, height: size)
                .background(.ultraThinMaterial, in: size > 50 ? AnyShape(Circle()) : AnyShape(RoundedRectangle(cornerRadius: 14)))
                .foregroundStyle(Color.ink)
        }
    }
}

struct Overlay: View {
    let scene: Scene2D

    var body: some View {
        Canvas { ctx, size in
            let pts = scene.pts
            if scene.closed, pts.count >= 3, pts.allSatisfy({ $0 != nil }) {
                var p = Path(); p.addLines(pts.map { $0! }); p.closeSubpath()
                ctx.fill(p, with: .color(Color.gold.opacity(0.18)))
            }
            func seg(_ a: CGPoint?, _ b: CGPoint?, dashed: Bool = false) {
                guard let a, let b else { return }
                var p = Path(); p.move(to: a); p.addLine(to: b)
                ctx.stroke(p, with: .color(.white), style: StrokeStyle(lineWidth: 3.2, lineCap: .round, dash: dashed ? [10, 8] : []))
            }
            if pts.count > 1 { for i in 1..<pts.count { seg(pts[i - 1], pts[i]) } }
            if scene.closed, pts.count >= 3 { seg(pts.last!, pts[0]) }
            if scene.rubber, let l = pts.last { seg(l, scene.live, dashed: true) }
            if let h = scene.heightLine { seg(h.0, h.1) }
            for p in pts.compactMap({ $0 }) {
                ctx.fill(Path(ellipseIn: CGRect(x: p.x - 6, y: p.y - 6, width: 12, height: 12)), with: .color(.white))
                ctx.stroke(Path(ellipseIn: CGRect(x: p.x - 9, y: p.y - 9, width: 18, height: 18)), with: .color(.gold), lineWidth: 2.5)
            }
            for (at, t) in scene.labels { pill(ctx, at, t, 14) }

            // reticle
            let c = CGPoint(x: size.width / 2, y: size.height / 2)
            if scene.reticle >= 2 {
                let r = scene.live ?? c
                let col: Color = scene.reticle == 3 ? .gold : .white
                ctx.stroke(Path(ellipseIn: CGRect(x: r.x - 14, y: r.y - 14, width: 28, height: 28)), with: .color(col), lineWidth: 2.2)
                ctx.fill(Path(ellipseIn: CGRect(x: r.x - 2.5, y: r.y - 2.5, width: 5, height: 5)), with: .color(.white))
            } else {
                ctx.stroke(Path(ellipseIn: CGRect(x: c.x - 22, y: c.y - 22, width: 44, height: 44)), with: .color(.white.opacity(0.65)), lineWidth: 2.2)
            }

            let top: CGFloat = 130
            if !scene.big.isEmpty {
                ctx.draw(Text(scene.big).font(.system(size: 40, weight: .bold, design: .rounded))
                    .foregroundColor(.gold),
                         at: CGPoint(x: c.x, y: top + 26))
            }
            if !scene.sub.isEmpty {
                ctx.draw(Text(scene.sub).font(.system(size: 13, weight: .medium)).foregroundColor(.white.opacity(0.85)),
                         at: CGPoint(x: c.x, y: top + 60))
            }
            if !scene.chip.isEmpty { pill(ctx, CGPoint(x: c.x, y: top + (scene.big.isEmpty ? 10 : 88)), scene.chip, 12) }
            if !scene.banner.isEmpty { pill(ctx, CGPoint(x: c.x, y: size.height - 170), scene.banner, 12) }
        }
    }

    private func pill(_ ctx: GraphicsContext, _ at: CGPoint, _ t: String, _ fs: CGFloat) {
        let text = ctx.resolve(Text(t).font(.system(size: fs, weight: .medium)).foregroundColor(.white))
        let s = text.measure(in: CGSize(width: 400, height: 50))
        let r = CGRect(x: at.x - s.width / 2 - 11, y: at.y - 14, width: s.width + 22, height: 28)
        ctx.fill(Path(roundedRect: r, cornerRadius: 14), with: .color(Color(white: 0.06).opacity(0.88)))
        ctx.stroke(Path(roundedRect: r, cornerRadius: 14), with: .color(.white.opacity(0.2)), lineWidth: 1)
        ctx.draw(text, at: at)
    }
}

struct SavedList: View {
    @EnvironmentObject var store: SavedStore
    @Environment(\.dismiss) var dismiss

    var body: some View {
        NavigationStack {
            List {
                if store.items.isEmpty { Text("Nothing saved yet.").foregroundStyle(.secondary) }
                ForEach(store.items) { item in
                    VStack(alignment: .leading, spacing: 4) {
                        Text(item.label).font(.headline)
                        Text(item.describe(store.unit)).font(.subheadline).foregroundStyle(Color.gold)
                        Text(item.date.formatted(date: .abbreviated, time: .shortened)).font(.caption).foregroundStyle(.secondary)
                    }
                    .contextMenu {
                        ShareLink(item: "\(item.label)\n\(item.describe(store.unit))\nMeasured with Naap")
                    }
                }
                .onDelete { store.items.remove(atOffsets: $0) }
            }
            .navigationTitle("Saved")
            .toolbar { Button("Done") { dismiss() } }
        }
    }
}
