import SwiftUI

struct GuidePick: Identifiable, Hashable {
    var channel: LiveChannel
    var programme: EpgProgramme?
    var id: String { programme?.id ?? channel.key }
}

struct TVGuideView: View {
    @EnvironmentObject private var model: AppModel
    let channels: [LiveChannel]
    @State private var windowStart = GuideLayout.windowStart()
    @State private var scroll: CGFloat = 0
    @State private var dragOrigin: CGFloat?
    @State private var pick: GuidePick?
    @State private var now = Date()

    var body: some View {
        GeometryReader { geo in
            let viewport = max(140, geo.size.width - GuideLayout.channelWidth)
            let windowEnd = windowStart.addingTimeInterval(TimeInterval(GuideLayout.windowHours * 3600))
            let contentWidth = GuideLayout.width(from: windowStart, to: windowEnd)
            let maxScroll = max(0, contentWidth - viewport)
            VStack(spacing: 0) {
                header(viewport: viewport, windowEnd: windowEnd, maxScroll: maxScroll)
                if channels.isEmpty {
                    Spacer()
                    Text(model.loadingLive ? "Loading guide…" : "No channels in this guide.")
                        .foregroundStyle(SableTheme.muted)
                    Spacer()
                } else {
                    ScrollView {
                        LazyVStack(spacing: 1) {
                            ForEach(channels) { channel in
                                guideRow(channel, viewport: viewport, windowEnd: windowEnd, contentWidth: contentWidth)
                            }
                        }
                        .padding(.bottom, 28)
                    }
                    .simultaneousGesture(horizontalDrag(maxScroll: maxScroll))
                }
            }
        }
        .onAppear {
            windowStart = GuideLayout.windowStart()
            now = Date()
        }
        .onReceive(Timer.publish(every: 30, on: .main, in: .common).autoconnect()) { date in
            now = date
        }
        .sheet(item: $pick) { pick in
            GuideShowSheet(channel: pick.channel, programme: pick.programme)
                .environmentObject(model)
        }
    }

    private func header(viewport: CGFloat, windowEnd: Date, maxScroll: CGFloat) -> some View {
        HStack(spacing: 0) {
            Button("Now") {
                windowStart = GuideLayout.windowStart()
                scroll = 0
                now = Date()
            }
            .font(.caption.weight(.bold))
            .foregroundStyle(SableTheme.accent)
            .frame(width: GuideLayout.channelWidth, height: GuideLayout.headerHeight)
            ZStack(alignment: .leading) {
                HStack(spacing: 0) {
                    ForEach(ticks(until: windowEnd), id: \.self) { tick in
                        Text(tick.formatted(.dateTime.hour().minute()))
                            .font(.caption2.weight(.semibold))
                            .foregroundStyle(SableTheme.muted)
                            .frame(width: 30 * GuideLayout.pointsPerMinute, alignment: .leading)
                            .padding(.leading, 4)
                    }
                }
                .offset(x: -scroll)
                nowLine(windowEnd: windowEnd)
            }
            .frame(width: viewport, height: GuideLayout.headerHeight, alignment: .leading)
            .clipped()
            .contentShape(Rectangle())
            .simultaneousGesture(horizontalDrag(maxScroll: maxScroll))
        }
        .background(Color.black.opacity(0.35))
    }

    private func guideRow(_ channel: LiveChannel, viewport: CGFloat, windowEnd: Date, contentWidth: CGFloat) -> some View {
        let cells = GuideTime.cells(model.programmes(for: channel), from: windowStart, to: windowEnd)
        return HStack(spacing: 0) {
            Button {
                model.play(channel: channel)
            } label: {
                VStack(alignment: .leading, spacing: 2) {
                    if let number = channel.number {
                        Text("\(number)")
                            .font(.caption2)
                            .foregroundStyle(SableTheme.muted)
                    }
                    Text(channel.name)
                        .font(.caption.weight(.semibold))
                        .foregroundStyle(.white)
                        .lineLimit(2)
                        .multilineTextAlignment(.leading)
                }
                .padding(.horizontal, 8)
                .frame(width: GuideLayout.channelWidth, height: GuideLayout.rowHeight, alignment: .leading)
                .background(Color.black.opacity(0.42))
            }
            .contextMenu {
                Button(model.isFavorite(channel.key) ? "Remove favorite" : "Favorite") {
                    model.toggleFavorite(FavoriteItem(id: channel.key, title: channel.name, kind: "channel", artwork: channel.logo))
                }
                Button("Watch") { model.play(channel: channel) }
            }
            ZStack(alignment: .leading) {
                HStack(spacing: 0) {
                    ForEach(Array(cells.enumerated()), id: \.offset) { _, cell in
                        programmeCell(channel: channel, cell: cell)
                    }
                }
                .frame(width: contentWidth, alignment: .leading)
                .offset(x: -scroll)
                nowLine(windowEnd: windowEnd)
            }
            .frame(width: viewport, height: GuideLayout.rowHeight, alignment: .leading)
            .clipped()
        }
    }

    private func programmeCell(channel: LiveChannel, cell: GuideTime.Cell) -> some View {
        let width = GuideLayout.width(from: cell.start, to: cell.end)
        let live = cell.programme?.isLive(now: now) == true
        return Button {
            pick = GuidePick(channel: channel, programme: cell.programme)
        } label: {
            VStack(alignment: .leading, spacing: 2) {
                Text(cell.programme?.title ?? "No information")
                    .font(.caption.weight(.semibold))
                    .foregroundStyle(.white)
                    .lineLimit(2)
                if let programme = cell.programme {
                    Text(timeRange(programme))
                        .font(.caption2)
                        .foregroundStyle(SableTheme.muted)
                        .lineLimit(1)
                }
            }
            .padding(.horizontal, 6)
            .frame(width: max(0, width - 1), height: GuideLayout.rowHeight - 2, alignment: .leading)
            .background(live ? SableTheme.accent.opacity(0.22) : Color.white.opacity(0.06))
            .overlay(alignment: .leading) {
                if live {
                    Rectangle().fill(SableTheme.accent).frame(width: 3)
                }
            }
            .padding(.trailing, 1)
        }
        .buttonStyle(.plain)
        .accessibilityLabel(accessibilityLabel(channel: channel, programme: cell.programme))
    }

    private func nowLine(windowEnd: Date) -> some View {
        let x = GuideLayout.x(now, windowStart: windowStart) - scroll
        return Rectangle()
            .fill(SableTheme.live)
            .frame(width: 2)
            .offset(x: x)
            .opacity(now >= windowStart && now < windowEnd && x >= 0 ? 1 : 0)
            .allowsHitTesting(false)
    }

    private func horizontalDrag(maxScroll: CGFloat) -> some Gesture {
        DragGesture(minimumDistance: 12)
            .onChanged { value in
                guard abs(value.translation.width) > abs(value.translation.height) else { return }
                if dragOrigin == nil { dragOrigin = scroll }
                let next = (dragOrigin ?? scroll) - value.translation.width
                scroll = min(maxScroll, max(0, next))
            }
            .onEnded { _ in dragOrigin = nil }
    }

    private func ticks(until end: Date) -> [Date] {
        var ticks: [Date] = []
        var cursor = windowStart
        while cursor < end {
            ticks.append(cursor)
            cursor = cursor.addingTimeInterval(1800)
        }
        return ticks
    }

    private func timeRange(_ programme: EpgProgramme) -> String {
        let start = programme.start.formatted(.dateTime.hour().minute())
        let end = programme.end.formatted(.dateTime.hour().minute())
        return "\(start)–\(end)"
    }

    private func accessibilityLabel(channel: LiveChannel, programme: EpgProgramme?) -> String {
        guard let programme else { return "\(channel.name), no information" }
        return "\(programme.title), \(channel.name), \(timeRange(programme))"
    }
}

struct GuideShowSheet: View {
    @EnvironmentObject private var model: AppModel
    @Environment(\.dismiss) private var dismiss
    let channel: LiveChannel
    let programme: EpgProgramme?

    @State private var extra = false
    @State private var busy = false
    @State private var notice = ""
    @State private var choices: [ShieldSearchRow] = []
    @State private var pending: ShieldSearchRow?
    @State private var confirm = false

    private var canRecord: Bool {
        guard let programme else { return true }
        return programme.end > Date()
    }

    var body: some View {
        NavigationStack {
            ScrollView {
                VStack(alignment: .leading, spacing: 16) {
                    Text(programme?.title ?? channel.name)
                        .font(.title2.weight(.bold))
                        .foregroundStyle(.white)
                    Text(channel.name)
                        .foregroundStyle(SableTheme.accent)
                    if let programme {
                        Text(rangeText(programme))
                            .foregroundStyle(SableTheme.muted)
                        if let detail = detailText(programme) {
                            Text(detail)
                                .foregroundStyle(.white.opacity(0.86))
                        }
                    } else {
                        Text("No guide listing for this channel.")
                            .foregroundStyle(SableTheme.muted)
                    }

                    Button("Watch") {
                        model.play(channel: channel)
                        dismiss()
                    }
                    .buttonStyle(SablePrimaryButton())

                    if canRecord {
                        Toggle("End 60 min after the listing", isOn: $extra)
                            .tint(SableTheme.accent)
                            .foregroundStyle(.white)
                        Button(busy ? "Sending to Shield…" : recordTitle) {
                            Task { await findRecording() }
                        }
                        .buttonStyle(SablePrimaryButton())
                        .disabled(busy)
                        Text("The Shield records this show. This phone only sends the request, so it does not need to stay on.")
                            .font(.footnote)
                            .foregroundStyle(SableTheme.muted)
                    }

                    if model.shield == nil {
                        NavigationLink("Pair Shield") { ShieldRemoteView() }
                            .foregroundStyle(SableTheme.accent)
                    }

                    if !choices.isEmpty {
                        Text("Shield listings")
                            .font(.headline)
                            .foregroundStyle(.white)
                        ForEach(choices) { row in
                            Button {
                                pending = row
                                confirm = true
                            } label: {
                                VStack(alignment: .leading, spacing: 4) {
                                    Text(row.title ?? row.channel)
                                        .foregroundStyle(.white)
                                    Text(choiceDetail(row))
                                        .font(.caption)
                                        .foregroundStyle(SableTheme.muted)
                                }
                                .frame(maxWidth: .infinity, alignment: .leading)
                                .padding(12)
                                .background(SableTheme.card, in: RoundedRectangle(cornerRadius: 12))
                            }
                        }
                    }

                    if !notice.isEmpty {
                        Text(notice)
                            .foregroundStyle(SableTheme.accent)
                    }
                }
                .padding(20)
            }
            .background(SableBackground())
            .navigationTitle("Show")
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .cancellationAction) {
                    Button("Close") { dismiss() }
                }
            }
            .alert("Record on Shield?", isPresented: $confirm, presenting: pending) { row in
                Button("Record") { Task { await send(row) } }
                Button("Cancel", role: .cancel) {}
            } message: { row in
                Text(confirmMessage(row))
            }
        }
    }

    private var recordTitle: String {
        if let programme, programme.isLive() { return "Record on Shield" }
        if programme == nil { return "Record this channel on Shield" }
        return "Schedule on Shield"
    }

    private func findRecording() async {
        busy = true
        notice = ""
        choices = []
        defer { busy = false }
        do {
            let choice = try await model.shieldMatches(for: channel, programme: programme)
            if let primary = choice.primary {
                pending = primary
                confirm = true
            } else if !choice.alternatives.isEmpty {
                choices = choice.alternatives
                notice = "Pick the Shield listing for this show."
            } else {
                notice = "The Shield guide does not list this show. Check that the Shield has the same channel and guide."
            }
        } catch {
            notice = error.localizedDescription
        }
    }

    private func send(_ row: ShieldSearchRow) async {
        busy = true
        defer { busy = false }
        do {
            let minutes = row.title == nil ? 240 : nil
            let title = try await model.recordOnShield(row, extra: extra, minutes: minutes)
            choices = []
            notice = "Shield saved \(title). You can close this phone."
        } catch {
            notice = error.localizedDescription
        }
    }

    private func confirmMessage(_ row: ShieldSearchRow) -> String {
        var lines = ["\(row.title ?? row.channel) on \(row.channel)"]
        if let start = row.start, let end = row.end {
            lines.append("\(start.formatted(.dateTime.hour().minute()))–\(end.formatted(.dateTime.hour().minute()))")
        }
        lines.append(extra ? "Ends 60 minutes after the listing." : "Uses the Shield padding.")
        lines.append("The Shield records it. This phone does not stay on.")
        return lines.joined(separator: "\n")
    }

    private func rangeText(_ programme: EpgProgramme) -> String {
        let day = programme.start.formatted(.dateTime.weekday(.abbreviated).month(.abbreviated).day())
        let start = programme.start.formatted(.dateTime.hour().minute())
        let end = programme.end.formatted(.dateTime.hour().minute())
        return "\(day) · \(start)–\(end)"
    }

    private func detailText(_ programme: EpgProgramme) -> String? {
        let parts = [programme.subtitle, programme.desc].compactMap { $0 }.filter { !$0.isEmpty }
        return parts.isEmpty ? nil : parts.joined(separator: " · ")
    }

    private func choiceDetail(_ row: ShieldSearchRow) -> String {
        var parts = [row.channel]
        if let start = row.start, let end = row.end {
            parts.append("\(start.formatted(.dateTime.hour().minute()))–\(end.formatted(.dateTime.hour().minute()))")
        }
        return parts.joined(separator: " · ")
    }
}
