import SwiftUI

struct MoreView: View {
    @EnvironmentObject private var model: AppModel

    var body: some View {
        NavigationStack {
            List {
                Section("Continue watching") {
                    if model.resume.isEmpty {
                        Text("Nothing in progress.").foregroundStyle(SableTheme.muted)
                    }
                    ForEach(model.resume, id: \.id) { item in
                        Button(item.title) {
                            model.player = PlayRequest(id: item.id, title: item.title, url: item.url, kind: PlayKind(rawValue: item.kind) ?? .vod, startAt: item.position, artwork: item.artwork, userAgent: nil, referrer: nil, channelIndex: nil, channelKeys: [])
                        }
                    }
                }
                Section("Favorites") {
                    if model.favorites.isEmpty {
                        Text("Swipe a channel to favorite it.").foregroundStyle(SableTheme.muted)
                    }
                    ForEach(model.favorites) { item in
                        Button(item.title) {
                            if let channel = model.channels.first(where: { $0.key == item.id }) {
                                model.play(channel: channel)
                            }
                        }
                    }
                }
                Section("Sources") {
                    NavigationLink("Playlists") { PlaylistListView() }
                    NavigationLink("Library sources") { NasListView() }
                    NavigationLink("Shield recorder") { ShieldRemoteView() }
                }
                Section("About") {
                    LabeledContent("App", value: "Sable One")
                    LabeledContent("Version", value: "2.2.1")
                    Text("Playlists, NAS files, and Shield recordings stay on your network. Add only sources you are allowed to use.")
                        .font(.footnote)
                        .foregroundStyle(SableTheme.muted)
                }
            }
            .scrollContentBackground(.hidden)
            .background(SableBackground())
            .navigationTitle("More")
        }
    }
}

struct PlaylistListView: View {
    @EnvironmentObject private var model: AppModel
    @State private var editing: PlaylistSource?
    @State private var adding = false

    var body: some View {
        List {
            ForEach(model.playlists) { playlist in
                Button {
                    editing = playlist
                } label: {
                    VStack(alignment: .leading) {
                        Text(playlist.name)
                        Text(playlist.kind.label).font(.caption).foregroundStyle(SableTheme.muted)
                    }
                }
            }
            .onDelete { index in
                let ids = index.map { model.playlists[$0].id }
                Task {
                    for id in ids { await model.deletePlaylist(id) }
                }
            }
        }
        .navigationTitle("Playlists")
        .toolbar {
            ToolbarItem(placement: .topBarTrailing) {
                Button { adding = true } label: { Image(systemName: "plus") }
            }
        }
        .sheet(isPresented: $adding) { PlaylistEditor(existing: nil).environmentObject(model) }
        .sheet(item: $editing) { PlaylistEditor(existing: $0).environmentObject(model) }
    }
}

struct PlaylistEditor: View {
    @EnvironmentObject private var model: AppModel
    @Environment(\.dismiss) private var dismiss
    var existing: PlaylistSource?

    @State private var name = ""
    @State private var kind: PlaylistKind = .m3uURL
    @State private var m3uURL = ""
    @State private var server = ""
    @State private var username = ""
    @State private var password = ""
    @State private var epg = ""
    @State private var saving = false

    var body: some View {
        NavigationStack {
            Form {
                TextField("Name", text: $name)
                Picker("Type", selection: $kind) {
                    Text("M3U link").tag(PlaylistKind.m3uURL)
                    Text("Xtream login").tag(PlaylistKind.xtream)
                }
                if kind == .m3uURL {
                    TextField("Playlist URL", text: $m3uURL)
                        .textInputAutocapitalization(.never)
                        .keyboardType(.URL)
                    TextField("Guide URL (optional)", text: $epg)
                        .textInputAutocapitalization(.never)
                        .keyboardType(.URL)
                } else {
                    TextField("Server", text: $server)
                        .textInputAutocapitalization(.never)
                    TextField("Username", text: $username)
                        .textInputAutocapitalization(.never)
                    SecureField("Password", text: $password)
                }
            }
            .navigationTitle(existing == nil ? "Add playlist" : "Edit playlist")
            .toolbar {
                ToolbarItem(placement: .cancellationAction) { Button("Cancel") { dismiss() } }
                ToolbarItem(placement: .confirmationAction) {
                    Button("Save") { Task { await save() } }.disabled(saving)
                }
            }
            .onAppear {
                if let existing {
                    name = existing.name
                    kind = existing.kind == .demo ? .m3uURL : existing.kind
                    m3uURL = existing.m3uURL ?? ""
                    server = existing.xtreamServer ?? ""
                    username = existing.xtreamUsername ?? ""
                    epg = existing.epgURLs.first ?? ""
                }
            }
        }
    }

    private func save() async {
        saving = true
        let source = PlaylistSource(
            id: existing?.id ?? UUID().uuidString,
            name: name.isEmpty ? (kind == .xtream ? "Xtream" : "Playlist") : name,
            kind: kind,
            m3uURL: m3uURL,
            xtreamServer: server,
            xtreamUsername: username,
            epgURLs: epg.isEmpty ? [] : [epg],
            enabled: true,
            allowInsecureConnection: true
        )
        await model.savePlaylist(source, password: password.isEmpty ? nil : password)
        saving = false
        dismiss()
    }
}

struct NasListView: View {
    @EnvironmentObject private var model: AppModel
    @State private var adding = false

    var body: some View {
        List(model.nasSources) { source in
            VStack(alignment: .leading) {
                Text(source.name)
                Text("smb://\(source.host)/\(source.share)").font(.caption).foregroundStyle(SableTheme.muted)
            }
        }
        .navigationTitle("Library sources")
        .toolbar {
            ToolbarItem(placement: .topBarTrailing) {
                Button { adding = true } label: { Image(systemName: "plus") }
            }
        }
        .sheet(isPresented: $adding) { NasEditor().environmentObject(model) }
    }
}

struct NasEditor: View {
    @EnvironmentObject private var model: AppModel
    @Environment(\.dismiss) private var dismiss
    @State private var name = "NAS"
    @State private var host = ""
    @State private var share = "Public"
    @State private var username = ""
    @State private var password = ""

    var body: some View {
        NavigationStack {
            Form {
                TextField("Name", text: $name)
                TextField("Host", text: $host).textInputAutocapitalization(.never)
                TextField("Share", text: $share).textInputAutocapitalization(.never)
                TextField("Username", text: $username).textInputAutocapitalization(.never)
                SecureField("Password", text: $password)
            }
            .navigationTitle("Add NAS")
            .toolbar {
                ToolbarItem(placement: .cancellationAction) { Button("Cancel") { dismiss() } }
                ToolbarItem(placement: .confirmationAction) {
                    Button("Save") {
                        Task {
                            let source = NasSource(id: UUID().uuidString, name: name, host: host, share: share, username: username, domain: "", folders: NasSource.defaults(), enabled: true)
                            await model.saveNas(source, password: password)
                            dismiss()
                        }
                    }
                }
            }
        }
    }
}

struct ShieldRemoteView: View {
    @EnvironmentObject private var model: AppModel
    @State private var address = ""
    @State private var code = ""
    @State private var query = ""
    @State private var rows: [ShieldSearchRow] = []
    @State private var jobs: [ShieldJob] = []
    @State private var notice = ""
    @State private var extra = true

    var body: some View {
        Form {
            if model.shield == nil {
                Section("Pair your Shield") {
                    TextField("Tailscale address", text: $address)
                        .textInputAutocapitalization(.never)
                    TextField("Six-digit code", text: $code)
                        .keyboardType(.numberPad)
                    Button("Pair") { Task { await pair() } }
                    Text("On the Shield, open Settings → Recordings → iPhone recorder pairing. Use the 100.x Tailscale address.")
                        .font(.footnote)
                        .foregroundStyle(SableTheme.muted)
                }
            } else {
                Section("Find a broadcast") {
                    TextField("Team, show or channel", text: $query)
                    Toggle("End 60 min after the listing", isOn: $extra)
                    Button("Search") { Task { await search() } }
                    ForEach(rows) { row in
                        VStack(alignment: .leading, spacing: 6) {
                            Text(row.title ?? row.channel).font(.headline)
                            Text(row.channel).font(.caption).foregroundStyle(SableTheme.muted)
                            Button(row.title == nil ? "Record now" : "Schedule recording") {
                                Task { await record(row) }
                            }
                        }
                    }
                }
                Section("Recording activity") {
                    Button("Refresh") { Task { await refresh() } }
                    ForEach(jobs) { job in
                        VStack(alignment: .leading) {
                            Text(job.status).font(.caption).foregroundStyle(SableTheme.record)
                            Text(job.title)
                            Text(job.channel).font(.caption).foregroundStyle(SableTheme.muted)
                        }
                    }
                    Button("Unpair this phone", role: .destructive) {
                        Task { await unpair() }
                    }
                }
            }
            if !notice.isEmpty {
                Section { Text(notice) }
            }
        }
        .navigationTitle("Shield recorder")
        .task {
            address = model.shield?.address ?? ""
            if model.shield != nil { await refresh() }
        }
    }

    private func pair() async {
        do {
            let token = try await ShieldRemote.pair(address: address, code: code)
            model.shield = ShieldPairing(address: address, token: token)
            model.persist()
            notice = "Paired with the Shield."
            await refresh()
        } catch {
            notice = error.localizedDescription
        }
    }

    private func refresh() async {
        guard let pairing = model.shield else { return }
        do {
            let status = try await ShieldRemote.status(pairing: pairing)
            jobs = status.jobs
            notice = "\(status.channels) channels · \(status.destination)"
        } catch {
            notice = error.localizedDescription
        }
    }

    private func search() async {
        guard let pairing = model.shield else { return }
        do {
            rows = try await ShieldRemote.search(pairing: pairing, query: query)
        } catch {
            notice = error.localizedDescription
        }
    }

    private func record(_ row: ShieldSearchRow) async {
        guard let pairing = model.shield else { return }
        do {
            let title = try await ShieldRemote.record(pairing: pairing, id: row.id, minutes: row.title == nil ? 240 : nil, extra: extra)
            notice = "Shield saved \(title)."
            await refresh()
        } catch {
            notice = error.localizedDescription
        }
    }

    private func unpair() async {
        if let pairing = model.shield {
            try? await ShieldRemote.forget(pairing: pairing)
        }
        model.shield = nil
        KeychainStore.delete("shield-token")
        notice = "This phone is unpaired."
    }
}
