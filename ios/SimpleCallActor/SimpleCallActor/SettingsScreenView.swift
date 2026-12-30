import SwiftUI
import UIKit
import UniformTypeIdentifiers

struct IosSettingsView: View {
    @ObservedObject var client: ActorClient

    @State private var confirmWifiOff = false
    @State private var confirmAirplaneOn = false
    @State private var showWifiPicker = false
    @State private var showScreenMirror = false
    @State private var showRingtoneImporter = false
    @State private var showConfigExporter = false
    @State private var showConfigImporter = false
    @State private var exportConfigDoc = PeerConfigDocument()
    @State private var showApkImporter = false
    @State private var showAppInfo = false

    private var dev: RemoteDeviceState {
        client.remoteDeviceState
    }

    private var isConnected: Bool {
        client.connectionState == .connected && client.isSocketAlive
    }

    private var accent: Color {
        client.appAccentTheme.color
    }

    private var apkPickerContentTypes: [UTType] {
        var types: [UTType] = [.zip, .data]
        if let apkType = UTType(filenameExtension: "apk") {
            types.insert(apkType, at: 0)
        }
        return types
    }

    private let themeColumns: [GridItem] = Array(repeating: GridItem(.flexible(), spacing: 10), count: 6)

    var body: some View {
        NavigationStack {
            Form {
                // 1. Android Status Header
                Section {
                    HStack(spacing: 12) {
                        Circle()
                            .fill(isConnected ? accent : Color.orange)
                            .frame(width: 10, height: 10)
                        VStack(alignment: .leading, spacing: 2) {
                            Text(isConnected ? "Connected" : client.statusDetail)
                                .font(.subheadline.weight(.semibold))
                            Text(statusSubtitle)
                                .font(.caption)
                                .foregroundColor(.secondary)
                        }
                        Spacer()
                        if isConnected && dev.batteryPercent >= 0 {
                            HStack(spacing: 4) {
                                Image(systemName: dev.batteryCharging ? "battery.100.bolt" : batteryIcon(for: dev.batteryPercent))
                                    .foregroundColor(dev.batteryPercent <= 20 && !dev.batteryCharging ? .red : accent)
                                Text("\(dev.batteryPercent)%")
                                    .font(.caption.monospacedDigit().weight(.semibold))
                            }
                        }
                    }

                    if !isConnected {
                        Button {
                            CallHaptics.controlTap()
                            client.startDiscovery()
                        } label: {
                            Label("Reconnect", systemImage: "arrow.clockwise")
                        }
                    }

                    if let msg = dev.lastStatusMessage, !msg.isEmpty {
                        Text(msg)
                            .font(.caption)
                            .foregroundColor(dev.lastStatusOk ? .secondary : .orange)
                    }
                }

                // 2. Radios & Wi-Fi
                Section("Radios & Wi-Fi") {
                    Toggle(isOn: Binding(
                        get: { dev.mobileDataEnabled },
                        set: { next in
                            CallHaptics.controlTap()
                            client.sendDeviceControl(action: "mobile_data", value: next ? "true" : "false")
                        }
                    )) {
                        Label("Mobile Data", systemImage: "antenna.radiowaves.left.and.right")
                    }
                    .tint(accent)
                    .disabled(!isConnected)

                    Picker("Data SIM", selection: Binding(
                        get: { dev.dataSimSlot },
                        set: { slot in
                            guard slot != dev.dataSimSlot else { return }
                            CallHaptics.controlTap()
                            client.sendDeviceControl(action: "data_sim", value: "\(slot)")
                        }
                    )) {
                        ForEach(0..<2, id: \.self) { slot in
                            let label = client.simSlots.first(where: { $0.slotIndex == slot })?.carrier
                            let clean = (label?.isEmpty == false && label != "No SIM") ? "SIM \(slot + 1) · \(label!)" : "SIM \(slot + 1)"
                            Text(clean).tag(slot)
                        }
                    }
                    .pickerStyle(.segmented)
                    .disabled(!isConnected)

                    Toggle(isOn: Binding(
                        get: { dev.wifiEnabled },
                        set: { next in
                            CallHaptics.controlTap()
                            if !next {
                                confirmWifiOff = true
                            } else {
                                client.sendDeviceControl(action: "wifi", value: "true")
                            }
                        }
                    )) {
                        Label("Wi-Fi", systemImage: "wifi")
                    }
                    .tint(accent)
                    .disabled(!isConnected)

                    Button {
                        CallHaptics.controlTap()
                        showWifiPicker = true
                    } label: {
                        HStack {
                            Label("Choose Wi-Fi Network", systemImage: "wifi.router.fill")
                            Spacer()
                            Text(dev.wifiSsid ?? (dev.wifiEnabled ? "Scan" : "OFF"))
                                .font(.caption)
                                .foregroundColor(.secondary)
                            Image(systemName: "chevron.right")
                                .font(.caption2.weight(.semibold))
                                .foregroundColor(.secondary)
                        }
                    }
                    .disabled(!isConnected)

                    Picker("Hotspot Band", selection: Binding(
                        get: {
                            let b = dev.hotspotBand.lowercased()
                            if b.contains("2.4") && !b.contains("auto") && !b.contains("pref") { return "2.4" }
                            if b == "5" || (b.contains("5") && !b.contains("auto") && !b.contains("pref")) { return "5" }
                            return "auto"
                        },
                        set: { band in
                            CallHaptics.controlTap()
                            client.setHotspotBandPreference(band)
                        }
                    )) {
                        Text("Auto (5→2.4)").tag("auto")
                        Text("5 GHz").tag("5")
                        Text("2.4 GHz").tag("2.4")
                    }
                    .pickerStyle(.segmented)
                    .disabled(!isConnected)

                    Toggle(isOn: Binding(
                        get: { dev.bluetoothEnabled },
                        set: { next in
                            CallHaptics.controlTap()
                            client.sendDeviceControl(action: "bluetooth", value: next ? "true" : "false")
                        }
                    )) {
                        Label("Bluetooth", systemImage: "dot.radiowaves.left.and.right")
                    }
                    .tint(accent)
                    .disabled(!isConnected)

                    Toggle(isOn: Binding(
                        get: { dev.airplaneModeEnabled },
                        set: { next in
                            CallHaptics.controlTap()
                            if next {
                                confirmAirplaneOn = true
                            } else {
                                client.sendDeviceControl(action: "airplane_mode", value: "false")
                            }
                        }
                    )) {
                        Label("Airplane Mode", systemImage: "airplane")
                    }
                    .tint(.orange)
                    .disabled(!isConnected)

                    Toggle(isOn: Binding(
                        get: { dev.flashlightEnabled },
                        set: { next in
                            CallHaptics.controlTap()
                            client.sendDeviceControl(action: "flashlight", value: next ? "true" : "false")
                        }
                    )) {
                        Label("Flashlight", systemImage: dev.flashlightEnabled ? "flashlight.on.fill" : "flashlight.off.fill")
                    }
                    .tint(.yellow)
                    .disabled(!isConnected)
                }

                // 3. Sound & Volume
                Section("Sound & Volume") {
                    Picker("Ringer", selection: Binding(
                        get: { dev.ringerMode },
                        set: { mode in
                            guard mode != dev.ringerMode else { return }
                            CallHaptics.controlTap()
                            client.sendDeviceControl(action: "ringer_mode", value: mode)
                        }
                    )) {
                        Text("Ring").tag("normal")
                        Text("Vibrate").tag("vibrate")
                        Text("Silent").tag("silent")
                    }
                    .pickerStyle(.segmented)
                    .disabled(!isConnected)

                    AndroidVolumeSliderRow(
                        title: "Ring",
                        icon: "bell.fill",
                        value: dev.ringVolume,
                        range: 0...max(1, dev.ringMaxVolume),
                        tint: accent,
                        disabled: !isConnected
                    ) { next in
                        client.setDeviceVolume(stream: "ring", level: next)
                    }

                    AndroidVolumeSliderRow(
                        title: "Media",
                        icon: "music.note",
                        value: dev.mediaVolume,
                        range: 0...max(1, dev.mediaMaxVolume),
                        tint: accent,
                        disabled: !isConnected
                    ) { next in
                        client.setDeviceVolume(stream: "media", level: next)
                    }

                    AndroidVolumeSliderRow(
                        title: "Alarm",
                        icon: "alarm.fill",
                        value: dev.alarmVolume,
                        range: 0...max(1, dev.alarmMaxVolume),
                        tint: accent,
                        disabled: !isConnected
                    ) { next in
                        client.setDeviceVolume(stream: "alarm", level: next)
                    }

                    AndroidVolumeSliderRow(
                        title: "Call",
                        icon: "phone.fill",
                        value: dev.callVolume,
                        range: 1...max(1, dev.callMaxVolume),
                        tint: accent,
                        disabled: !isConnected
                    ) { next in
                        client.setDeviceVolume(stream: "call", level: next)
                    }

                    Button {
                        CallHaptics.controlTap()
                        client.sendDeviceControl(action: "find_phone")
                    } label: {
                        Label("Find My Android", systemImage: "bell.and.waves.left.and.right.fill")
                    }
                    .disabled(!isConnected)

                    HStack(spacing: 12) {
                        Button {
                            CallHaptics.controlTap()
                            client.sendDeviceControl(action: "screen_wake")
                        } label: {
                            Label("Wake Screen", systemImage: "sun.max.fill")
                                .frame(maxWidth: .infinity)
                        }
                        .buttonStyle(.bordered)
                        .disabled(!isConnected)

                        Button {
                            CallHaptics.controlTap()
                            client.sendDeviceControl(action: "screen_lock")
                        } label: {
                            Label("Lock Screen", systemImage: "lock.fill")
                                .frame(maxWidth: .infinity)
                        }
                        .buttonStyle(.bordered)
                        .disabled(!isConnected)
                    }
                    .padding(.vertical, 2)
                }

                // 4. Screen Mirror (instant Ultra launch, no prompts or precautions)
                Section("Screen Mirror") {
                    Button {
                        CallHaptics.controlTap()
                        client.startScreenMirror(quality: "ultra")
                        showScreenMirror = true
                    } label: {
                        HStack {
                            Spacer()
                            Label("Start Screen Mirror (Ultra)", systemImage: "rectangle.inset.filled.and.person.filled")
                                .font(.subheadline.weight(.semibold))
                            Spacer()
                        }
                    }
                    .buttonStyle(.borderedProminent)
                    .tint(accent)
                    .disabled(!isConnected)
                }

                // 5. Appearance (12 curated color themes)
                Section("Appearance") {
                    Picker("Theme", selection: Binding(
                        get: { client.appThemeMode },
                        set: { client.setAppThemeMode($0) }
                    )) {
                        ForEach(AppThemeMode.allCases) { mode in
                            Text(mode.label).tag(mode)
                        }
                    }
                    .pickerStyle(.segmented)

                    VStack(alignment: .leading, spacing: 10) {
                        HStack {
                            Text("Accent Color")
                                .font(.subheadline)
                            Spacer()
                            Text(client.appAccentTheme.label)
                                .font(.caption)
                                .foregroundColor(.secondary)
                        }

                        LazyVGrid(columns: themeColumns, spacing: 12) {
                            ForEach(AppAccentTheme.allCases) { theme in
                                let selected = client.appAccentTheme == theme
                                Button {
                                    CallHaptics.controlTap()
                                    client.setAppAccentTheme(theme)
                                } label: {
                                    Circle()
                                        .fill(
                                            LinearGradient(
                                                colors: [theme.color, theme.deepColor],
                                                startPoint: .topLeading,
                                                endPoint: .bottomTrailing
                                            )
                                        )
                                        .frame(width: 34, height: 34)
                                        .overlay(
                                            Image(systemName: "checkmark")
                                                .font(.caption.bold())
                                                .foregroundColor(.white)
                                                .opacity(selected ? 1 : 0)
                                        )
                                        .overlay(
                                            Circle()
                                                .stroke(Color.primary.opacity(selected ? 0.65 : 0.12), lineWidth: selected ? 2.5 : 1)
                                        )
                                }
                                .buttonStyle(.plain)
                                .accessibilityLabel(theme.label)
                            }
                        }
                    }
                    .padding(.vertical, 4)
                }

                // 6. Calls & Sounds (single Boosted Mic toggle + ringtone/message tones)
                Section("Calls & Sounds") {
                    Toggle("Boosted Mic", isOn: Binding(
                        get: { client.micBoostEnabled },
                        set: { client.toggleMicBoost($0) }
                    ))
                    .tint(accent)

                    Picker("Call Ringtone", selection: Binding(
                        get: { client.ringtonePreset },
                        set: { client.setRingtonePreset($0) }
                    )) {
                        ForEach(RingtonePreset.allCases) { preset in
                            if preset != .custom || client.customRingtoneFileName != nil {
                                Text(preset == .custom ? (client.customRingtoneDisplayName ?? preset.label) : preset.label)
                                    .tag(preset)
                            }
                        }
                    }

                    HStack {
                        Button {
                            client.togglePreviewRingtone()
                        } label: {
                            Label(
                                client.isPreviewingRingtone ? "Stop Preview" : "Preview Ringtone",
                                systemImage: client.isPreviewingRingtone ? "stop.circle.fill" : "play.circle.fill"
                            )
                        }
                        Spacer()
                        Button {
                            showRingtoneImporter = true
                        } label: {
                            Label("Import Audio...", systemImage: "square.and.arrow.down")
                        }
                    }

                    if let customName = client.customRingtoneDisplayName {
                        HStack {
                            Text("Custom: \(customName)")
                                .font(.caption)
                                .foregroundColor(.secondary)
                            Spacer()
                            Button("Remove", role: .destructive) {
                                client.removeCustomRingtone()
                            }
                            .font(.caption)
                        }
                    }

                    Toggle("Vibrate for Incoming Call", isOn: Binding(
                        get: { client.vibrateForIncomingCall },
                        set: { client.toggleVibrateForIncomingCall($0) }
                    ))
                    .tint(accent)

                    if client.vibrateForIncomingCall {
                        Picker("Vibration Pattern", selection: Binding(
                            get: { client.incomingVibratePattern },
                            set: { client.setIncomingVibratePattern($0) }
                        )) {
                            ForEach(IncomingVibratePattern.allCases) { pattern in
                                Text(pattern.label).tag(pattern)
                            }
                        }
                        Button {
                            client.previewIncomingVibrate()
                        } label: {
                            Label("Test Vibration", systemImage: "waveform.path")
                        }
                    }

                    Picker("Message Tone", selection: Binding(
                        get: { client.smsTonePreset },
                        set: { client.setSmsTonePreset($0) }
                    )) {
                        ForEach(SmsTonePreset.allCases) { tone in
                            Text(tone.label).tag(tone)
                        }
                    }

                    Toggle("Vibrate for Messages", isOn: Binding(
                        get: { client.vibrateForIncomingSms },
                        set: { client.toggleVibrateForIncomingSms($0) }
                    ))
                    .tint(accent)

                    if let soundMsg = client.soundStatusMessage {
                        Text(soundMsg)
                            .font(.caption)
                            .foregroundColor(accent)
                    }
                }

                // 7. Recordings & Blocked Numbers
                Section("Library") {
                    NavigationLink {
                        RecordingsListView(client: client, accent: accent)
                    } label: {
                        HStack {
                            Label("Recordings", systemImage: "waveform.circle.fill")
                            Spacer()
                            Text("\(client.localRecordings.count)")
                                .font(.caption.monospacedDigit())
                                .foregroundColor(.secondary)
                        }
                    }

                    NavigationLink {
                        BlockedNumbersView(client: client)
                    } label: {
                        HStack {
                            Label("Blocked Numbers", systemImage: "hand.raised.fill")
                            Spacer()
                            Text("\(client.blockedNumbers.count)")
                                .font(.caption.monospacedDigit())
                                .foregroundColor(.secondary)
                        }
                    }
                }

                // 8. Backup & Update (NO confidential device name / IP list)
                Section("Backup & Update") {
                    Button {
                        exportConfigDoc = PeerConfigDocument(text: client.exportPeerConfigJson())
                        showConfigExporter = true
                    } label: {
                        Label("Export Backup", systemImage: "square.and.arrow.up.on.square")
                    }
                    .fileExporter(
                        isPresented: $showConfigExporter,
                        document: exportConfigDoc,
                        contentType: .json,
                        defaultFilename: "Phone-Connection-Backup.json"
                    ) { result in
                        switch result {
                        case .success:
                            client.configStatusMessage = "Backup exported."
                        case .failure(let error):
                            client.configStatusMessage = "Export failed: \(error.localizedDescription)"
                        }
                    }

                    Button {
                        showConfigImporter = true
                    } label: {
                        Label("Import Backup", systemImage: "square.and.arrow.down.on.square")
                    }
                    .fileImporter(
                        isPresented: $showConfigImporter,
                        allowedContentTypes: [.json],
                        allowsMultipleSelection: false
                    ) { result in
                        switch result {
                        case .success(let urls):
                            if let first = urls.first {
                                _ = client.importPeerConfigFile(url: first)
                            }
                        case .failure(let error):
                            client.configStatusMessage = "Import failed: \(error.localizedDescription)"
                        }
                    }

                    if let note = client.configStatusMessage {
                        Text(note)
                            .font(.caption)
                            .foregroundColor(accent)
                    }

                    Button {
                        CallHaptics.controlTap()
                        showApkImporter = true
                    } label: {
                        HStack {
                            Label(
                                client.apkUploadInProgress ? "Uploading Update..." : "Update Android App (.apk / .zip)",
                                systemImage: "arrow.down.app.fill"
                            )
                            Spacer()
                            if !client.peerAppVersionName.isEmpty && !client.apkUploadInProgress {
                                Text("v\(client.peerAppVersionName)")
                                    .font(.caption)
                                    .foregroundColor(.secondary)
                            }
                        }
                    }
                    .disabled(!isConnected || client.apkUploadInProgress)
                    .fileImporter(
                        isPresented: $showApkImporter,
                        allowedContentTypes: apkPickerContentTypes,
                        allowsMultipleSelection: false
                    ) { result in
                        switch result {
                        case .success(let urls):
                            if let first = urls.first {
                                client.uploadAndroidApkUpdate(from: first)
                            }
                        case .failure(let error):
                            client.apkUpdateError = true
                            client.apkUpdateStatus = "Could not open file: \(error.localizedDescription)"
                        }
                    }

                    if client.apkUploadInProgress {
                        VStack(alignment: .leading, spacing: 6) {
                            ProgressView(value: client.apkUploadProgress, total: 1.0)
                                .tint(accent)
                            Text("\(Int(client.apkUploadProgress * 100))% uploaded")
                                .font(.caption2.monospacedDigit())
                                .foregroundColor(.secondary)
                        }
                    }

                    if let status = client.apkUpdateStatus, !status.isEmpty {
                        Text(status)
                            .font(.caption)
                            .foregroundColor(client.apkUpdateError ? .red : accent)
                    }

                    Button("Unpair Device", role: .destructive) {
                        client.unpairPhones()
                    }
                }

                // 9. App Info button at bottom
                Section {
                    Button {
                        CallHaptics.controlTap()
                        showAppInfo = true
                    } label: {
                        HStack {
                            Label("App Info & Diagnostics", systemImage: "info.circle.fill")
                            Spacer()
                            Text("v3.0.0")
                                .font(.caption)
                                .foregroundColor(.secondary)
                            Image(systemName: "chevron.right")
                                .font(.caption2.weight(.semibold))
                                .foregroundColor(.secondary)
                        }
                    }
                }
            }
            .navigationTitle("Settings")
            .onAppear {
                client.requestDeviceState()
                client.refreshLocalRecordings()
                if client.requestedOpenWifiPicker {
                    client.requestedOpenWifiPicker = false
                    showWifiPicker = true
                    if isConnected {
                        client.scanAndroidWifi()
                    }
                }
            }
            .onChange(of: client.requestedOpenWifiPicker) { wantsOpen in
                if wantsOpen {
                    client.requestedOpenWifiPicker = false
                    showWifiPicker = true
                    if isConnected {
                        client.scanAndroidWifi()
                    }
                }
            }
            .task(id: isConnected) {
                guard isConnected else { return }
                while !Task.isCancelled {
                    try? await Task.sleep(nanoseconds: 15_000_000_000)
                    guard !Task.isCancelled else { break }
                    client.requestDeviceState()
                }
            }
            .refreshable {
                client.requestDeviceState()
                client.refreshLocalRecordings()
            }
            .alert("Turn Off Android Wi-Fi?", isPresented: $confirmWifiOff) {
                Button("Cancel", role: .cancel) {}
                Button("Turn Off", role: .destructive) {
                    client.sendDeviceControl(action: "wifi", value: "false")
                }
            } message: {
                Text("If connected over Wi-Fi, turning it off may disconnect until reconnected.")
            }
            .alert("Enable Airplane Mode?", isPresented: $confirmAirplaneOn) {
                Button("Cancel", role: .cancel) {}
                Button("Enable", role: .destructive) {
                    client.sendDeviceControl(action: "airplane_mode", value: "true")
                }
            } message: {
                Text("Turns off cellular, Wi-Fi, and Hotspot on your Android phone.")
            }
            .alert(
                "Install Android App Update?",
                isPresented: Binding(
                    get: { client.stagedApkUpdate != nil },
                    set: { shown in
                        if !shown && client.stagedApkUpdate != nil {
                            client.cancelStagedApk()
                        }
                    }
                )
            ) {
                Button("Cancel", role: .cancel) {
                    client.cancelStagedApk()
                }
                Button("Install Now") {
                    client.confirmInstallStagedApk()
                }
            } message: {
                if let info = client.stagedApkUpdate {
                    Text("Ready to install v\(info.versionName) (Build \(info.versionCode)).")
                }
            }
            .sheet(isPresented: $showWifiPicker) {
                AndroidWifiPickerSheet(client: client, accentGreen: accent)
            }
            .fullScreenCover(isPresented: $showScreenMirror) {
                IosScreenMirrorSheet(client: client, isPresented: $showScreenMirror)
            }
            .sheet(isPresented: $showAppInfo) {
                AppInfoSheet(client: client, accent: accent)
            }
            .fileImporter(
                isPresented: $showRingtoneImporter,
                allowedContentTypes: [.audio],
                allowsMultipleSelection: false
            ) { result in
                switch result {
                case .success(let urls):
                    if let first = urls.first {
                        client.importCustomRingtone(from: first)
                    }
                case .failure(let error):
                    client.soundStatusMessage = "Could not open file: \(error.localizedDescription)"
                }
            }
        }
    }

    private var statusSubtitle: String {
        guard isConnected else { return "Reconnect to control Android phone" }
        let src: String = {
            switch dev.internetSource {
            case "wifi": return dev.wifiSsid.map { "Wi-Fi · \($0)" } ?? "Wi-Fi"
            case "mobile_data": return "Mobile Data"
            default: return "Offline"
            }
        }()
        let band = dev.hotspotBand.isEmpty ? "Auto" : dev.hotspotBand
        return "\(src) · Hotspot \(band)"
    }

    private func batteryIcon(for percent: Int) -> String {
        switch percent {
        case 0...15: return "battery.0"
        case 16...35: return "battery.25"
        case 36...65: return "battery.50"
        case 66...89: return "battery.75"
        default: return "battery.100"
        }
    }
}

private struct AndroidVolumeSliderRow: View {
    let title: String
    let icon: String
    let value: Int
    let range: ClosedRange<Int>
    let tint: Color
    let disabled: Bool
    let onCommit: (Int) -> Void

    @State private var draft: Double = 0
    @State private var isDragging: Bool = false

    var body: some View {
        VStack(alignment: .leading, spacing: 4) {
            HStack {
                Label(title, systemImage: icon)
                    .font(.subheadline)
                Spacer()
                Text("\(Int((isDragging ? draft : Double(value)).rounded())) / \(range.upperBound)")
                    .font(.caption.monospacedDigit())
                    .foregroundColor(.secondary)
            }
            Slider(
                value: Binding(
                    get: { isDragging ? draft : Double(min(max(value, range.lowerBound), range.upperBound)) },
                    set: { next in
                        isDragging = true
                        draft = next
                    }
                ),
                in: Double(range.lowerBound)...Double(range.upperBound),
                step: 1,
                onEditingChanged: { editing in
                    if !editing {
                        let committed = Int(draft.rounded())
                        isDragging = false
                        onCommit(committed)
                    } else {
                        draft = Double(value)
                    }
                }
            )
            .tint(tint)
            .disabled(disabled)
        }
        .padding(.vertical, 2)
    }
}

private struct RecordingsListView: View {
    @ObservedObject var client: ActorClient
    let accent: Color

    var body: some View {
        List {
            Section(
                footer: Text("Calls are automatically recorded and saved here and in Files → On My iPhone → Simple Call → Recordings.")
            ) {
                if client.localRecordings.isEmpty {
                    Text("No call recordings saved yet.")
                        .font(.subheadline)
                        .foregroundColor(.secondary)
                } else {
                    ForEach(client.localRecordings) { rec in
                        HStack(spacing: 12) {
                            Button {
                                CallHaptics.controlTap()
                                client.playLocalRecording(url: rec.url)
                            } label: {
                                Image(systemName: client.playingRecordingURL == rec.url ? "stop.circle.fill" : "play.circle.fill")
                                    .font(.title2)
                                    .foregroundColor(accent)
                            }
                            .buttonStyle(.plain)

                            VStack(alignment: .leading, spacing: 2) {
                                Text(rec.fileName)
                                    .font(.subheadline.weight(.medium))
                                    .lineLimit(2)
                                Text("\(formattedSize(rec.sizeBytes)) · \(formattedDate(rec.modifiedAt))")
                                    .font(.caption2)
                                    .foregroundColor(.secondary)
                            }

                            Spacer()

                            ShareLink(item: rec.url) {
                                Image(systemName: "square.and.arrow.up")
                                    .foregroundColor(accent)
                            }
                            .buttonStyle(.plain)
                        }
                        .swipeActions(edge: .trailing, allowsFullSwipe: true) {
                            Button(role: .destructive) {
                                client.deleteLocalRecording(url: rec.url)
                            } label: {
                                Label("Delete", systemImage: "trash")
                            }
                        }
                    }
                }
            }

            if !client.recordings.filter({ client.localRecordingURL(for: $0.id) == nil }).isEmpty {
                Section("Pending on Android") {
                    ForEach(client.recordings.filter({ client.localRecordingURL(for: $0.id) == nil })) { rec in
                        HStack {
                            VStack(alignment: .leading, spacing: 2) {
                                Text(client.contactName(for: rec.number) ?? rec.number)
                                    .font(.subheadline)
                                Text("\(rec.durationSec)s · \(max(1, rec.sizeBytes / 1024)) KB")
                                    .font(.caption2)
                                    .foregroundColor(.secondary)
                            }
                            Spacer()
                            if client.downloadingRecordingId == rec.id {
                                ProgressView()
                            } else {
                                Button {
                                    client.downloadRecording(rec.id)
                                } label: {
                                    Image(systemName: "arrow.down.circle")
                                        .foregroundColor(accent)
                                }
                            }
                        }
                    }
                }
            }
        }
        .navigationTitle("Recordings")
        .toolbar {
            ToolbarItem(placement: .navigationBarTrailing) {
                Button {
                    client.refreshLocalRecordings()
                    client.refreshRecordings()
                } label: {
                    Image(systemName: "arrow.clockwise")
                }
            }
        }
        .onAppear {
            client.refreshLocalRecordings()
            client.refreshRecordings()
        }
        .onDisappear {
            client.stopLocalRecordingPlayback()
        }
    }

    private func formattedSize(_ bytes: Int64) -> String {
        if bytes >= 1024 * 1024 {
            return String(format: "%.1f MB", Double(bytes) / (1024.0 * 1024.0))
        }
        return "\(max(1, bytes / 1024)) KB"
    }

    private func formattedDate(_ date: Date) -> String {
        let f = DateFormatter()
        f.dateStyle = .medium
        f.timeStyle = .short
        return f.string(from: date)
    }
}

private struct BlockedNumbersView: View {
    @ObservedObject var client: ActorClient

    var body: some View {
        List {
            if client.blockedNumbers.isEmpty {
                Text("No blocked numbers.")
                    .font(.subheadline)
                    .foregroundColor(.secondary)
            } else {
                ForEach(client.blockedNumbers, id: \.self) { num in
                    HStack {
                        Text(num)
                            .font(.subheadline)
                        Spacer()
                        Button("Unblock") {
                            client.unblockNumber(num)
                        }
                        .font(.caption.bold())
                    }
                }
            }
        }
        .navigationTitle("Blocked Numbers")
    }
}

private struct AppInfoSheet: View {
    @Environment(\.dismiss) private var dismiss
    @ObservedObject var client: ActorClient
    let accent: Color

    @State private var showWifiTechExporter = false
    @State private var wifiTechDoc = PlainTextDocument()
    @State private var wifiTechFilename = "SimpleCall-WiFi-Tech.txt"
    @State private var showChipReportExporter = false
    @State private var chipReportDoc = PlainTextDocument()
    @State private var chipReportFilename = "SimpleCall-Chip-Report.txt"

    private var isConnected: Bool {
        client.connectionState == .connected && client.isSocketAlive
    }

    var body: some View {
        NavigationStack {
            List {
                Section("About Phone") {
                    LabeledContent("Version", value: "3.0.0")
                    if !client.peerAppVersionName.isEmpty {
                        LabeledContent("Android App", value: "v\(client.peerAppVersionName) (Build \(client.peerAppVersionCode))")
                    }
                }

                Section("Included Features") {
                    InfoRow(icon: "phone.fill", color: accent, title: "Pure Bridged Calls", detail: "Two-way encrypted Opus voice with Android hardware muted automatically.")
                    InfoRow(icon: "waveform.circle.fill", color: accent, title: "Auto Call Recording", detail: "Active calls record automatically and save to Files → Simple Call → Recordings.")
                    InfoRow(icon: "pin.fill", color: accent, title: "Pinned Call Status", detail: "Outgoing and active calls stay pinned at the top of the app and Notification Center.")
                    InfoRow(icon: "doc.on.clipboard.fill", color: accent, title: "Auto-Copy Banking OTPs", detail: "Verification codes are automatically copied to your clipboard when received.")
                    InfoRow(icon: "personalhotspot", color: accent, title: "Auto Hotspot & Sync", detail: "Automatically rejoins Android's hotspot and keeps contacts, calls, and SMS synced.")
                    InfoRow(icon: "slider.horizontal.3", color: accent, title: "Remote Android Controls", detail: "Data, SIM switch, Wi-Fi picker, Bluetooth, Flashlight, Ringer, and 4 volume sliders.")
                    InfoRow(icon: "rectangle.inset.filled.and.person.filled", color: accent, title: "Ultra Screen Mirror", detail: "Instant 60 FPS hardware H.264 mirror with safe navigation bar controls.")
                    InfoRow(icon: "paintpalette.fill", color: accent, title: "12 Curated Themes", detail: "Light, Dark, or System mode paired with 12 color gradients.")
                }

                Section("Diagnostics") {
                    Button {
                        CallHaptics.controlTap()
                        client.requestWifiTechDiagnostics()
                    } label: {
                        HStack {
                            Label(
                                client.wifiTechFetching ? "Fetching Wi-Fi Tech..." : "Fetch Detail of Wi-Fi Tech",
                                systemImage: "antenna.radiowaves.left.and.right.circle.fill"
                            )
                            Spacer()
                            if client.wifiTechFetching {
                                ProgressView()
                            }
                        }
                    }
                    .disabled(!isConnected || client.wifiTechFetching)

                    if client.wifiTechReportText != nil {
                        Button {
                            CallHaptics.controlTap()
                            wifiTechDoc = client.buildWifiTechReportDocument()
                            wifiTechFilename = client.suggestedWifiTechReportFilename()
                            showWifiTechExporter = true
                        } label: {
                            Label("Save Wi-Fi Report (.txt)", systemImage: "square.and.arrow.down.fill")
                        }
                    }

                    if let status = client.wifiTechStatusMessage, !status.isEmpty {
                        Text(status)
                            .font(.caption)
                            .foregroundColor(client.wifiTechError ? .red : .secondary)
                    }

                    Button {
                        CallHaptics.controlTap()
                        client.requestAudioChipDiagnostics(captureTag: "auto")
                    } label: {
                        HStack {
                            Label(
                                client.audioChipFetching ? "Fetching Audio Chip..." : "Fetch Audio Chip Report",
                                systemImage: "cpu.fill"
                            )
                            Spacer()
                            if client.audioChipFetching {
                                ProgressView()
                            }
                        }
                    }
                    .disabled(!isConnected || client.audioChipFetching)

                    if client.audioChipIdleSnapshot != nil || client.audioChipInCallSnapshot != nil {
                        Button {
                            CallHaptics.controlTap()
                            chipReportDoc = client.buildAudioChipReportDocument()
                            chipReportFilename = client.suggestedAudioChipReportFilename()
                            showChipReportExporter = true
                        } label: {
                            Label("Save Audio Chip Report (.txt)", systemImage: "square.and.arrow.down.fill")
                        }
                    }
                }
                .fileExporter(
                    isPresented: $showWifiTechExporter,
                    document: wifiTechDoc,
                    contentType: .plainText,
                    defaultFilename: wifiTechFilename
                ) { result in
                    switch result {
                    case .success:
                        client.wifiTechError = false
                        client.wifiTechStatusMessage = "Saved \(wifiTechFilename) to Files."
                    case .failure(let error):
                        client.wifiTechError = true
                        client.wifiTechStatusMessage = "Could not save: \(error.localizedDescription)"
                    }
                }
                .fileExporter(
                    isPresented: $showChipReportExporter,
                    document: chipReportDoc,
                    contentType: .plainText,
                    defaultFilename: chipReportFilename
                ) { result in
                    switch result {
                    case .success:
                        client.audioChipError = false
                        client.audioChipStatusMessage = "Saved \(chipReportFilename) to Files."
                    case .failure(let error):
                        client.audioChipError = true
                        client.audioChipStatusMessage = "Could not save: \(error.localizedDescription)"
                    }
                }
            }
            .navigationTitle("App Info")
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .navigationBarTrailing) {
                    Button("Done") { dismiss() }
                }
            }
        }
    }
}

private struct InfoRow: View {
    let icon: String
    let color: Color
    let title: String
    let detail: String

    var body: some View {
        HStack(alignment: .top, spacing: 12) {
            Image(systemName: icon)
                .font(.subheadline)
                .foregroundColor(color)
                .frame(width: 24, alignment: .center)
                .padding(.top, 2)
            VStack(alignment: .leading, spacing: 2) {
                Text(title)
                    .font(.subheadline.weight(.semibold))
                Text(detail)
                    .font(.caption)
                    .foregroundColor(.secondary)
            }
        }
        .padding(.vertical, 2)
    }
}
