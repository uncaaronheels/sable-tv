import SwiftUI

struct GuideView: View {
    @EnvironmentObject private var model: AppModel
    @State private var day = Calendar.current.startOfDay(for: Date())
    @State private var group: String?
    @State private var query = ""

    private var channels: [LiveChannel] {
        model.channels.filter { channel in
            let matchesGroup = group == nil || channel.group == group
            let matchesQuery = query.isEmpty
                || channel.name.localizedCaseInsensitiveContains(query)
                || model.programmes(for: channel, on: day).contains { $0.title.localizedCaseInsensitiveContains(query) }
            return matchesGroup && matchesQuery
        }
    }

    var body: some View {
        VStack(spacing: 0) {
            if model.loadingGuide {
                ProgressView("Loading upcoming shows…")
                    .padding(.vertical, 8)
            }
            ScrollView(.horizontal, showsIndicators: false) {
                HStack {
                    ForEach(model.guideDays(), id: \.self) { item in
                        chip(dayTitle(item), selected: Calendar.current.isDate(item, inSameDayAs: day)) {
                            day = item
                        }
                    }
                }
                .padding(.horizontal)
                .padding(.vertical, 8)
            }
            ScrollView(.horizontal, showsIndicators: false) {
                HStack {
                    chip("All", selected: group == nil) { group = nil }
                    ForEach(model.channelGroups, id: \.self) { name in
                        chip(name, selected: group == name) { group = name }
                    }
                }
                .padding(.horizontal)
                .padding(.bottom, 8)
            }
            if channels.isEmpty {
                Text(model.loadingLive || model.loadingGuide ? "Channels and listings are still loading." : "No guide listings for this day yet.")
                    .foregroundStyle(SableTheme.muted)
                    .multilineTextAlignment(.center)
                    .padding()
                Spacer()
            } else {
                List(channels) { channel in
                    NavigationLink {
                        ChannelGuideView(channel: channel, day: day)
                    } label: {
                        GuideChannelRow(channel: channel, day: day)
                    }
                    .listRowBackground(Color.clear)
                }
                .listStyle(.plain)
                .contentMargins(.bottom, 24, for: .scrollContent)
                .refreshable { await model.refreshLive() }
            }
        }
        .searchable(text: $query, prompt: "Channel or future show")
    }

    private func dayTitle(_ date: Date) -> String {
        if Calendar.current.isDateInToday(date) { return "Today" }
        if Calendar.current.isDateInTomorrow(date) { return "Tomorrow" }
        return date.formatted(.dateTime.weekday(.abbreviated).month(.abbreviated).day())
    }

    private func chip(_ title: String, selected: Bool, action: @escaping () -> Void) -> some View {
        Button(action: action) {
            Text(title)
                .font(.subheadline.weight(.semibold))
                .padding(.horizontal, 12)
                .padding(.vertical, 7)
                .background(selected ? SableTheme.accent : SableTheme.card, in: Capsule())
                .foregroundStyle(selected ? Color.black : Color.white)
        }
    }
}

struct GuideChannelRow: View {
    @EnvironmentObject private var model: AppModel
    let channel: LiveChannel
    let day: Date

    var body: some View {
        let listings = model.programmes(for: channel, on: day)
        VStack(alignment: .leading, spacing: 6) {
            HStack {
                if let number = channel.number {
                    Text("\(number)").font(.caption).foregroundStyle(SableTheme.muted)
                }
                Text(channel.name).font(.headline).foregroundStyle(.white).lineLimit(1)
            }
            if listings.isEmpty {
                Text(model.loadingGuide ? "Listings loading…" : "No listings")
                    .font(.subheadline)
                    .foregroundStyle(SableTheme.muted)
            } else {
                ForEach(listings.prefix(3)) { programme in
                    HStack(alignment: .firstTextBaseline, spacing: 8) {
                        Text(programme.start.formatted(date: .omitted, time: .shortened))
                            .font(.caption.monospacedDigit())
                            .foregroundStyle(SableTheme.accent)
                            .frame(width: 64, alignment: .leading)
                        Text(programme.title)
                            .font(.subheadline)
                            .foregroundStyle(programme.isLive() ? .white : SableTheme.muted)
                            .lineLimit(1)
                        if programme.isLive() {
                            Text("NOW").font(.caption2.weight(.bold)).foregroundStyle(SableTheme.live)
                        }
                    }
                }
                if listings.count > 3 {
                    Text("\(listings.count - 3) more")
                        .font(.caption)
                        .foregroundStyle(SableTheme.muted)
                }
            }
        }
        .padding(.vertical, 4)
    }
}

struct ChannelGuideView: View {
    @EnvironmentObject private var model: AppModel
    let channel: LiveChannel
    let day: Date
    @State private var selected: EpgProgramme?

    var body: some View {
        let listings = model.programmes(for: channel, on: day)
        List {
            Section {
                Button("Watch \(channel.name)") { model.play(channel: channel) }
            }
            Section(day.formatted(date: .abbreviated, time: .omitted)) {
                if listings.isEmpty {
                    Text(model.loadingGuide ? "Listings are still loading." : "No listings for this channel on this day.")
                        .foregroundStyle(SableTheme.muted)
                }
                ForEach(listings) { programme in
                    Button {
                        selected = programme
                    } label: {
                        VStack(alignment: .leading, spacing: 4) {
                            HStack {
                                Text(programme.start.formatted(date: .omitted, time: .shortened))
                                    .font(.caption.monospacedDigit())
                                    .foregroundStyle(SableTheme.accent)
                                Text(programme.end.formatted(date: .omitted, time: .shortened))
                                    .font(.caption.monospacedDigit())
                                    .foregroundStyle(SableTheme.muted)
                                if programme.isLive() {
                                    Text("NOW").font(.caption2.weight(.bold)).foregroundStyle(SableTheme.live)
                                }
                            }
                            Text(programme.title).foregroundStyle(.white)
                            if let subtitle = programme.subtitle, !subtitle.isEmpty {
                                Text(subtitle).font(.caption).foregroundStyle(SableTheme.muted)
                            }
                        }
                    }
                }
            }
        }
        .scrollContentBackground(.hidden)
        .background(SableBackground())
        .navigationTitle(channel.name)
        .sheet(item: $selected) { programme in
            NavigationStack {
                ScrollView {
                    VStack(alignment: .leading, spacing: 12) {
                        Text(programme.title).font(.title2.weight(.semibold))
                        Text(programme.start.formatted(date: .abbreviated, time: .shortened) + " – " + programme.end.formatted(date: .omitted, time: .shortened))
                            .foregroundStyle(SableTheme.muted)
                        if let subtitle = programme.subtitle { Text(subtitle) }
                        if let desc = programme.desc, !desc.isEmpty {
                            Text(desc).foregroundStyle(SableTheme.muted)
                        }
                        if programme.isLive() {
                            Button("Watch now") { model.play(channel: channel) }
                                .buttonStyle(SablePrimaryButton())
                        } else {
                            Text("This show has not started. You can open the channel when it begins.")
                                .font(.footnote)
                                .foregroundStyle(SableTheme.muted)
                            Button("Open channel") { model.play(channel: channel) }
                        }
                    }
                    .padding()
                    .frame(maxWidth: .infinity, alignment: .leading)
                }
                .background(SableBackground())
                .navigationTitle(channel.name)
                .toolbar { ToolbarItem(placement: .cancellationAction) { Button("Done") { selected = nil } } }
            }
            .presentationDetents([.medium, .large])
        }
    }
}
