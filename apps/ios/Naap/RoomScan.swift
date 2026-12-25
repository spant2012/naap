import SwiftUI
import RoomPlan
import simd

/// Apple's RoomPlan scan for LiDAR iPhones (Pro models): walk around and it maps the walls.
struct RoomScan: View {
    static var supported: Bool { RoomCaptureSession.isSupported }

    var onSave: ([Part]) -> Void
    @Environment(\.dismiss) var dismiss
    @StateObject private var model = RoomScanModel()

    var body: some View {
        ZStack(alignment: .bottom) {
            RoomCaptureContainer(model: model).ignoresSafeArea()
            VStack(spacing: 12) {
                if let r = model.result {
                    VStack(alignment: .leading, spacing: 6) {
                        Text("Room").font(.headline).foregroundStyle(Color.gold)
                        ForEach(r, id: \.k) { p in
                            Text(SavedItem(label: "", date: .now, parts: [p]).describe(.m))
                                .font(.system(size: 15, weight: .medium))
                        }
                    }
                    .frame(maxWidth: .infinity, alignment: .leading)
                    .padding(16)
                    .background(.ultraThinMaterial, in: RoundedRectangle(cornerRadius: 18))
                } else {
                    Text("Walk slowly around the room, pointing at the walls.")
                        .font(.footnote).padding(10)
                        .background(.ultraThinMaterial, in: Capsule())
                }
                HStack {
                    Button("Close") { model.stop(); dismiss() }
                        .padding(.horizontal, 18).padding(.vertical, 12)
                        .background(.ultraThinMaterial, in: Capsule())
                    Spacer()
                    if let r = model.result {
                        Button("Save") { onSave(r); dismiss() }
                            .bold().foregroundStyle(.black)
                            .padding(.horizontal, 24).padding(.vertical, 12)
                            .background(Color.gold, in: Capsule())
                    } else {
                        Button("Done scanning") { model.stop() }
                            .bold().foregroundStyle(.black)
                            .padding(.horizontal, 20).padding(.vertical, 12)
                            .background(Color.gold, in: Capsule())
                    }
                }
            }
            .padding(20)
        }
        .foregroundStyle(Color.ink)
    }
}

final class RoomScanModel: NSObject, ObservableObject, RoomCaptureViewDelegate {
    @Published var result: [Part]?
    let view = RoomCaptureView(frame: .zero)

    override init() {
        super.init()
        view.delegate = self
        view.captureSession.run(configuration: RoomCaptureSession.Configuration())
    }

    required init?(coder: NSCoder) { nil }
    func encode(with coder: NSCoder) {}

    func stop() { view.captureSession.stop() }

    func captureView(shouldPresent roomDataForProcessing: CapturedRoomData, error: Error?) -> Bool { true }

    func captureView(didPresent processedResult: CapturedRoom, error: Error?) {
        let parts = Self.measure(processedResult)
        DispatchQueue.main.async { self.result = parts }
    }

    /// Floor area from the floor outline, wall area from each wall, height from the tallest wall.
    static func measure(_ room: CapturedRoom) -> [Part] {
        var parts: [Part] = []
        let height = room.walls.map { $0.dimensions.y }.max() ?? 0
        var floor: Float = 0
        var perimeter: Float = 0
        if #available(iOS 17.0, *), let f = room.floors.first, f.polygonCorners.count >= 3 {
            let pts = f.polygonCorners
            floor = Geo.polyArea(pts)
            perimeter = Geo.pathLen(pts, closed: true)
        } else {
            perimeter = room.walls.reduce(0) { $0 + $1.dimensions.x }
        }
        let walls = room.walls.reduce(Float(0)) { $0 + $1.dimensions.x * $1.dimensions.y }
        if floor > 0 { parts.append(Part(k: "floor", v: floor)) }
        parts.append(Part(k: "h", v: height))
        parts.append(Part(k: "per", v: perimeter))
        parts.append(Part(k: "wall", v: walls))
        if floor > 0 { parts.append(Part(k: "vol", v: floor * height)) }
        return parts
    }
}

struct RoomCaptureContainer: UIViewRepresentable {
    let model: RoomScanModel
    func makeUIView(context: Context) -> RoomCaptureView { model.view }
    func updateUIView(_ uiView: RoomCaptureView, context: Context) {}
}
