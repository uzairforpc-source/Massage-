import SwiftUI
import UIKit
import UniformTypeIdentifiers

struct ActorRootView: View {
    @ObservedObject var client: ActorClient
    @State private var selectedTab: Int = 2 // Keypad default
    @State private var dialNumber: String = ""
    @State private var pendingSmsAddress: String? = nil
    @State private var isKeypadExpanded: Bool = true
    @State private var isInsideSmsThread: Bool = false

    private func selectTab(_ index: Int) {
        if index == 2 && selectedTab == 2 {
            CallHaptics.controlTap()
            withAnimation(.easeInOut(duration: 0.2)) {
                isKeypadExpanded.toggle()
            }
            return
        }
        guard selectedTab != index else { return }
        CallHaptics.controlTap()
        selectedTab = index
        if index == 0 {
            client.markRecentsSeen()
            client.syncCallLog()
        } else if index == 3 {
            client.syncMessages()
        } else if index == 4 {
            client.requestDeviceState()
            client.refreshLocalRecordings()
        }
        if index != 3 {
            isInsideSmsThread = false
            client.relockChats()
        }
    }

    private var activeBannerDuration: String {
        let m = client.callDurationSec / 60
        let s = client.callDurationSec % 60
        return String(format: "%02d:%02d", m, s)
    }

    var body: some View {
        ZStack {
            Group {
                if client.isIncomingRinging {
                    IosIncomingCallScreen(client: client)
                } else if client.isInCall && !client.isCallMinimized {
                    IosInCallScreen(client: client)
                } else if !client.isBound {
                    IosPairingScreen(client: client)
                } else {
                    VStack(spacing: 0) {
                        if client.isInCall {
                            Button {
                                CallHaptics.controlTap()
                                withAnimation(.easeInOut(duration: 0.2)) {
                                    client.isCallMinimized = false
                                }
                            } label: {
                                HStack(spacing: 10) {
                                    Circle()
                                        .fill(Color.white)
                                        .frame(width: 8, height: 8)
                                    Text(client.contactName(for: client.activeNumber) ?? (client.activeNumber.isEmpty ? "Active Call" : client.activeNumber))
                                        .font(.subheadline.weight(.semibold))
                                        .lineLimit(1)
                                    Spacer()
                                    Text(client.callState == .active ? activeBannerDuration : "Calling…")
                                        .font(.caption.monospacedDigit().weight(.bold))
                                    Image(systemName: "phone.fill")
                                        .font(.caption.weight(.bold))
                                }
                                .foregroundColor(.white)
                                .padding(.horizontal, 16)
                                .padding(.vertical, 9)
                                .background(client.callState == .active ? Color(red: 0.14, green: 0.68, blue: 0.34) : Color(red: 0.10, green: 0.48, blue: 0.88))
                            }
                            .buttonStyle(.plain)
                        }

                        ZStack {
                            switch selectedTab {
                            case 0:
                                IosRecentsView(client: client) { number, slot in
                                    client.selectSimSlot(slot)
                                    dialNumber = number
                                    client.placeCall(number)
                                }
                            case 1:
                                IosContactsView(
                                    client: client,
                                    onCall: { number in
                                        dialNumber = number
                                        client.placeCall(number)
                                    },
                                    onMessage: { number in
                                        pendingSmsAddress = number
                                        selectTab(3)
                                    }
                                )
                            case 3:
                                IosMessagesView(
                                    client: client,
                                    openAddress: $pendingSmsAddress,
                                    isInThread: $isInsideSmsThread
                                )
                            case 4:
                                IosSettingsView(client: client)
                            default:
                                IosKeypadView(
                                    client: client,
                                    dialNumber: $dialNumber,
                                    isKeypadExpanded: $isKeypadExpanded,
                                    onMessage: { number in
                                        pendingSmsAddress = number
                                        selectTab(3)
                                    }
                                )
                            }
                        }
                        .frame(maxWidth: .infinity, maxHeight: .infinity)

                        if !(selectedTab == 3 && isInsideSmsThread) {
                            ActorBottomTabBar(
                                selectedTab: selectedTab,
                                isKeypadExpanded: isKeypadExpanded,
                                missedBadge: client.missedCallsCount,
                                messagesBadge: client.unreadMessagesCount,
                                activeColor: client.appAccentTheme.color,
                                onSelect: selectTab
                            )
                        }
                    }
                    .onChange(of: client.requestedTab) { next in
                        if let next {
                            selectTab(next)
                            client.requestedTab = nil
                        }
                    }
                }
            }

            if let ussd = client.ussdSession {
                IosUssdOverlay(
                    session: ussd,
                    onReply: { reply in
                        client.sendUssdReply(reply)
                    },
                    onDismiss: {
                        client.dismissUssdDialog()
                    }
                )
            }
        }
        .frame(maxWidth: .infinity, maxHeight: .infinity)
        .background(((client.isInCall && !client.isCallMinimized) ? Color(red: 0.07, green: 0.11, blue: 0.18) : Color(.systemBackground)).ignoresSafeArea())
        .onChange(of: client.callState) { next in
            if next == .idle {
                dialNumber = ""
            }
        }
    }
}

struct IosReplyBubbleOverlay: View {
    let bubble: IncomingReplyBubble
    let onExpandReply: () -> Void
    let onSendReply: (String) -> Void
    let onOpenThread: () -> Void
    let onCopyOtp: (String) -> Void
    let onDismiss: () -> Void

    @State private var isReplying = false
    @State private var draft = ""
    @State private var copied = false

    var body: some View {
        VStack(alignment: .leading, spacing: 10) {
            HStack(alignment: .top, spacing: 10) {
                RoundedRectangle(cornerRadius: 12)
                    .fill(
                        LinearGradient(
                            colors: bubble.otpCode != nil
                                ? [Color(red: 0.05, green: 0.56, blue: 0.34), Color(red: 0.02, green: 0.38, blue: 0.24)]
                                : [Color(red: 0.30, green: 0.87, blue: 0.44), Color(red: 0.12, green: 0.72, blue: 0.30)],
                            startPoint: .top,
                            endPoint: .bottom
                        )
                    )
                    .frame(width: 40, height: 40)
                    .overlay(
                        Image(systemName: bubble.otpCode != nil ? "lock.shield.fill" : "message.fill")
                            .font(.system(size: 18, weight: .bold))
                            .foregroundColor(.white)
                    )

                VStack(alignment: .leading, spacing: 2) {
                    HStack(spacing: 6) {
                        Text(bubble.otpBrand ?? bubble.senderDisplay)
                            .font(.subheadline.weight(.semibold))
                            .foregroundColor(.primary)
                            .lineLimit(1)
                        Text("SIM \(bubble.simSlot + 1)")
                            .font(.caption2.weight(.medium))
                            .foregroundColor(.secondary)
                    }
                    Text(bubble.body)
                        .font(.footnote)
                        .foregroundColor(.secondary)
                        .lineLimit(2)
                }
                Spacer(minLength: 4)
                Button(action: onDismiss) {
                    Image(systemName: "xmark")
                        .font(.caption.bold())
                        .foregroundColor(.secondary)
                        .padding(6)
                }
                .accessibilityLabel("Dismiss message bubble")
            }

            HStack(spacing: 8) {
                if let code = bubble.otpCode {
                    Button {
                        onCopyOtp(code)
                        copied = true
                    } label: {
                        Label(copied ? "Copied \(code)" : "Copy \(code)", systemImage: copied ? "checkmark.circle.fill" : "doc.on.doc")
                            .font(.caption.monospacedDigit().weight(.semibold))
                            .foregroundColor(.white)
                            .padding(.horizontal, 12)
                            .padding(.vertical, 6)
                            .background(Color(red: 0.08, green: 0.56, blue: 0.30))
                            .cornerRadius(14)
                    }
                }

                Button {
                    withAnimation(.easeOut(duration: 0.18)) {
                        isReplying.toggle()
                    }
                    if isReplying { onExpandReply() }
                } label: {
                    Label("Reply", systemImage: "arrowshape.turn.up.left.fill")
                        .font(.caption.weight(.semibold))
                        .foregroundColor(Color(red: 0.08, green: 0.50, blue: 0.24))
                        .padding(.horizontal, 12)
                        .padding(.vertical, 6)
                        .background(Color(red: 0.20, green: 0.78, blue: 0.35).opacity(0.16))
                        .cornerRadius(14)
                }

                Button(action: onOpenThread) {
                    Text("Open")
                        .font(.caption.weight(.semibold))
                        .foregroundColor(.primary)
                        .padding(.horizontal, 12)
                        .padding(.vertical, 6)
                        .background(Color(.secondarySystemBackground))
                        .cornerRadius(14)
                }
                Spacer()
            }

            if isReplying {
                HStack(spacing: 8) {
                    TextField("Reply to \(bubble.senderDisplay)...", text: $draft)
                        .font(.subheadline)
                        .padding(.horizontal, 12)
                        .padding(.vertical, 8)
                        .background(Color(.secondarySystemBackground))
                        .cornerRadius(18)
                    Button {
                        let text = draft
                        draft = ""
                        onSendReply(text)
                    } label: {
                        Image(systemName: "arrow.up.circle.fill")
                            .font(.system(size: 30))
                            .foregroundColor(Color(red: 0.16, green: 0.76, blue: 0.32))
                    }
                    .disabled(draft.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty)
                }
            }
        }
        .padding(12)
        .background(Color(.systemBackground))
        .cornerRadius(20)
        .overlay(
            RoundedRectangle(cornerRadius: 20)
                .stroke(Color(red: 0.20, green: 0.78, blue: 0.35).opacity(0.32), lineWidth: 1)
        )
        .shadow(color: Color.black.opacity(0.14), radius: 14, x: 0, y: 6)
        .gesture(
            DragGesture(minimumDistance: 20)
                .onEnded { value in
                    if value.translation.height < -24 {
                        onDismiss()
                    }
                }
        )
    }
}

struct IosUssdOverlay: View {
    let session: UssdSessionState
    let onReply: (String) -> Void
    let onDismiss: () -> Void
    @State private var replyText: String = ""
    @FocusState private var replyFocused: Bool

    private var isInteractiveMenu: Bool {
        session.status == "menu" || session.canReply
    }

    var body: some View {
        ZStack {
            Color.black.opacity(0.55)
                .ignoresSafeArea()

            VStack(spacing: 14) {
                if session.status == "running" {
                    ProgressView()
                        .tint(.white)
                        .scaleEffect(1.2)
                    Text("Running USSD Code")
                        .font(.headline)
                        .foregroundColor(.white)
                } else if isInteractiveMenu {
                    Text("USSD Menu")
                        .font(.headline)
                        .foregroundColor(.white)
                } else {
                    Text(session.status == "error" ? "USSD Error" : "Carrier Response")
                        .font(.headline)
                        .foregroundColor(session.status == "error" ? Color(red: 1.0, green: 0.45, blue: 0.42) : .white)
                }

                Text("\(session.code) · SIM \(session.simSlot + 1)")
                    .font(.caption.monospaced())
                    .foregroundColor(Color(white: 0.72))

                ScrollView {
                    Text(session.message)
                        .font(.body)
                        .foregroundColor(.white)
                        .multilineTextAlignment(isInteractiveMenu ? .leading : .center)
                        .frame(maxWidth: .infinity, alignment: isInteractiveMenu ? .leading : .center)
                        .padding(.horizontal, 4)
                }
                .frame(maxHeight: 240)

                if isInteractiveMenu {
                    HStack(spacing: 8) {
                        TextField("Enter reply (e.g. 1)", text: $replyText)
                            .textFieldStyle(.plain)
                            .keyboardType(.default)
                            .submitLabel(.send)
                            .focused($replyFocused)
                            .padding(.horizontal, 12)
                            .padding(.vertical, 10)
                            .foregroundColor(.white)
                            .background(Color.white.opacity(0.12))
                            .cornerRadius(10)
                            .onSubmit {
                                let trimmed = replyText.trimmingCharacters(in: .whitespacesAndNewlines)
                                guard !trimmed.isEmpty else { return }
                                replyText = ""
                                onReply(trimmed)
                            }

                        Button {
                            let trimmed = replyText.trimmingCharacters(in: .whitespacesAndNewlines)
                            guard !trimmed.isEmpty else { return }
                            replyText = ""
                            onReply(trimmed)
                        } label: {
                            Text("Send")
                                .font(.headline)
                                .foregroundColor(.white)
                                .padding(.horizontal, 16)
                                .padding(.vertical, 10)
                                .background(Color(red: 0.20, green: 0.78, blue: 0.35))
                                .cornerRadius(10)
                        }
                        .disabled(replyText.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty)
                    }
                    .onAppear {
                        replyText = ""
                        DispatchQueue.main.asyncAfter(deadline: .now() + 0.15) {
                            replyFocused = true
                        }
                    }
                }

                Button {
                    onDismiss()
                } label: {
                    Text(isInteractiveMenu ? "Cancel Session" : (session.status == "running" ? "Cancel" : "Dismiss"))
                        .font(.headline)
                        .foregroundColor(.white)
                        .frame(maxWidth: .infinity)
                        .padding(.vertical, 12)
                        .background(Color(white: 0.28))
                        .cornerRadius(12)
                }
            }
            .padding(22)
            .frame(maxWidth: 330)
            .background(Color(red: 0.15, green: 0.15, blue: 0.16))
            .cornerRadius(20)
            .shadow(color: .black.opacity(0.45), radius: 24, y: 10)
            .padding(.horizontal, 24)
        }
    }
}

/// Half-transparent frosted glass call backdrop inspired by iOS wallpaper translucency.
/// iOS restricts third-party apps from reading the user's private Home Screen wallpaper image,
/// so we pair soft ambient color orbs with a dark-tinted `.ultraThinMaterial` glass layer.
struct AndroidSignalBarsView: View {
    let bars: Int
    let networkType: String
    let activeColor: Color

    var body: some View {
        HStack(alignment: .bottom, spacing: 3) {
            if !networkType.isEmpty {
                Text(networkType)
                    .font(.system(size: 9, weight: .bold))
                    .foregroundColor(bars > 0 ? activeColor : Color.gray.opacity(0.6))
            }
            HStack(alignment: .bottom, spacing: 2) {
                ForEach(1...4, id: \.self) { level in
                    RoundedRectangle(cornerRadius: 1)
                        .fill(level <= bars ? activeColor : Color.gray.opacity(0.28))
                        .frame(width: 3, height: CGFloat(4 + level * 3))
                }
            }
            .frame(height: 16, alignment: .bottom)
        }
    }
}

struct IosPairingScreen: View {
    @ObservedObject var client: ActorClient
    @State private var passcode = ""
    @State private var showManualIp = false
    @State private var showConfigImporter = false

    var body: some View {
        NavigationStack {
            ScrollView {
                VStack(alignment: .leading, spacing: 20) {
                    VStack(alignment: .leading, spacing: 6) {
                        Text("Connect to Actual Phone")
                            .font(.title.bold())
                        Text(client.statusDetail)
                            .font(.subheadline)
                            .foregroundColor(client.connectionState == .foundNeedsPasscode ? .green : .secondary)
                    }

                    if let error = client.errorBanner {
                        Text(error)
                            .font(.footnote)
                            .foregroundColor(.red)
                            .padding(12)
                            .frame(maxWidth: .infinity, alignment: .leading)
                            .background(Color.red.opacity(0.08))
                            .cornerRadius(12)
                    }

                    VStack(alignment: .leading, spacing: 14) {
                        Text("Enter the 6-digit passcode shown on your Actual phone after joining its Hotspot. You only need to do this once.")
                            .font(.footnote)
                            .foregroundColor(.secondary)

                        TextField("000000", text: $passcode)
                            .keyboardType(.numberPad)
                            .multilineTextAlignment(.center)
                            .font(.system(size: 28, weight: .semibold, design: .monospaced))
                            .padding()
                            .background(Color(.secondarySystemBackground))
                            .cornerRadius(14)
                            .onChange(of: passcode) { newValue in
                                passcode = String(newValue.filter(\.isNumber).prefix(6))
                            }

                        Button {
                            client.submitPasscode(passcode)
                        } label: {
                            Text("Bind Phones")
                                .font(.headline)
                                .foregroundColor(.white)
                                .frame(maxWidth: .infinity)
                                .padding(.vertical, 14)
                                .background(Color(red: 0.20, green: 0.78, blue: 0.35))
                                .cornerRadius(14)
                        }

                        Button {
                            client.startDiscovery()
                        } label: {
                            Text("Search Hotspot Again")
                                .font(.subheadline.weight(.medium))
                                .frame(maxWidth: .infinity)
                                .padding(.vertical, 10)
                        }
                        .buttonStyle(.bordered)
                    }
                    .padding(18)
                    .background(Color(.systemBackground))
                    .cornerRadius(18)
                    .shadow(color: .black.opacity(0.05), radius: 8, y: 2)

                    DisclosureGroup("Actual Phone Address (Optional)", isExpanded: $showManualIp) {
                        VStack(spacing: 10) {
                            TextField("192.168.43.1", text: $client.manualHostIp)
                                .textInputAutocapitalization(.never)
                                .autocorrectionDisabled(true)
                                .textFieldStyle(.roundedBorder)
                            Button("Connect to Address") {
                                client.connectWithManualIp(client.manualHostIp)
                            }
                            .buttonStyle(.borderedProminent)
                        }
                        .padding(.top, 8)
                    }
                    .font(.footnote)

                    VStack(alignment: .leading, spacing: 10) {
                        Label("Reinstalled Phone App? Restore Connection", systemImage: "folder.badge.gearshape")
                            .font(.subheadline.weight(.semibold))
                        Text("If you saved a connection backup file before uninstalling, pick it once to reconnect automatically without a new passcode.")
                            .font(.caption)
                            .foregroundColor(.secondary)

                        Button {
                            showConfigImporter = true
                        } label: {
                            Label("Restore from Backup File", systemImage: "square.and.arrow.down.on.square")
                                .font(.subheadline.weight(.semibold))
                                .frame(maxWidth: .infinity)
                                .padding(.vertical, 10)
                        }
                        .buttonStyle(.borderedProminent)
                        .tint(Color(red: 0.20, green: 0.78, blue: 0.35))

                        Button {
                            let pasted = UIPasteboard.general.string ?? ""
                            client.importPeerConfigJson(pasted)
                        } label: {
                            Label("Restore from Clipboard Text", systemImage: "doc.on.clipboard")
                                .font(.caption.weight(.medium))
                                .frame(maxWidth: .infinity)
                        }
                        .buttonStyle(.bordered)
                    }
                    .padding(16)
                    .background(Color(.systemBackground))
                    .cornerRadius(16)
                    .shadow(color: .black.opacity(0.04), radius: 6, y: 2)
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
                            client.errorBanner = "Could not open backup file: \(error.localizedDescription)"
                        }
                    }
                }
                .padding(24)
            }
            .frame(maxWidth: .infinity, maxHeight: .infinity)
            .background(Color(.systemGroupedBackground).ignoresSafeArea())
            .navigationTitle("Phone")
            .navigationBarTitleDisplayMode(.inline)
        }
    }
}

struct IosKeypadView: View {
    @ObservedObject var client: ActorClient
    @Binding var dialNumber: String
    @Binding var isKeypadExpanded: Bool
    var onMessage: (String) -> Void = { _ in }

    private let rows: [[(String, String)]] = [
        [("1", ""), ("2", "ABC"), ("3", "DEF")],
        [("4", "GHI"), ("5", "JKL"), ("6", "MNO")],
        [("7", "PQRS"), ("8", "TUV"), ("9", "WXYZ")],
        [("*", ""), ("0", "+"), ("#", "")]
    ]

    private var t9Matches: [ContactEntry] {
        let q = dialNumber.trimmingCharacters(in: .whitespacesAndNewlines)
        guard !q.isEmpty, !EmergencyGuard.isUssdCode(q) else { return [] }
        var pool: [ContactEntry] = client.contacts
        var seen = Set(pool.map { ActorClient.phoneMatchKey($0.phone) })
        for rec in client.recents {
            let key = ActorClient.phoneMatchKey(rec.number)
            if !key.isEmpty && !seen.contains(key) {
                seen.insert(key)
                pool.append(ContactEntry(id: "rec-\(key)", name: client.contactName(for: rec.number) ?? rec.number, phone: rec.number))
            }
        }
        return pool.compactMap { entry -> (Int, ContactEntry)? in
            guard let score = T9SearchHelper.matchScore(query: q, name: entry.name, phone: entry.phone) else { return nil }
            return (score, entry)
        }
        .sorted { a, b in
            if a.0 != b.0 { return a.0 < b.0 }
            return a.1.name.localizedCaseInsensitiveCompare(b.1.name) == .orderedAscending
        }
        .prefix(20)
        .map { $0.1 }
    }

    var body: some View {
        VStack(spacing: 8) {
            HStack(spacing: 8) {
                ForEach(client.simSlots) { sim in
                    let selected = sim.slotIndex == client.selectedSimSlot
                    Button {
                        client.selectSimSlot(sim.slotIndex)
                    } label: {
                        HStack {
                            VStack(alignment: .leading, spacing: 2) {
                                Text(sim.label)
                                    .font(.caption.bold())
                                    .foregroundColor(selected ? Color(red: 0.08, green: 0.50, blue: 0.24) : .primary)
                                Text(sim.carrier)
                                    .font(.caption2)
                                    .lineLimit(1)
                                    .foregroundColor(sim.ready ? .secondary : .gray)
                            }
                            Spacer()
                            AndroidSignalBarsView(
                                bars: sim.signalBars,
                                networkType: sim.networkType ?? "",
                                activeColor: sim.ready ? (selected ? Color(red: 0.20, green: 0.78, blue: 0.35) : .primary) : .gray
                            )
                        }
                        .padding(.horizontal, 12)
                        .padding(.vertical, 8)
                        .background(selected ? Color(red: 0.92, green: 0.99, blue: 0.95) : Color(.secondarySystemBackground))
                        .overlay(
                            RoundedRectangle(cornerRadius: 12)
                                .stroke(selected ? Color(red: 0.20, green: 0.78, blue: 0.35) : Color.clear, lineWidth: 1.5)
                        )
                        .cornerRadius(12)
                    }
                    .buttonStyle(.plain)
                }
            }
            .padding(.horizontal, 16)
            .padding(.top, 8)

            if client.connectionState != .connected {
                Text(client.statusDetail)
                    .font(.caption)
                    .foregroundColor(.orange)
                    .padding(.horizontal, 16)
            }

            if let error = client.errorBanner {
                Text(error)
                    .font(.caption)
                    .foregroundColor(.red)
                    .padding(.horizontal, 16)
            }

            // Live T9 & number prefix search results (Android-style)
            if !t9Matches.isEmpty {
                ScrollView {
                    LazyVStack(spacing: 0) {
                        ForEach(t9Matches) { entry in
                            HStack(spacing: 10) {
                                Button {
                                    dialNumber = entry.phone
                                    client.placeCall(entry.phone)
                                } label: {
                                    VStack(alignment: .leading, spacing: 2) {
                                        Text(entry.name)
                                            .font(.subheadline.weight(.semibold))
                                            .foregroundColor(.primary)
                                        Text(entry.phone)
                                            .font(.caption)
                                            .foregroundColor(.secondary)
                                    }
                                    .frame(maxWidth: .infinity, alignment: .leading)
                                }
                                .buttonStyle(.plain)

                                Button {
                                    onMessage(entry.phone)
                                } label: {
                                    Image(systemName: "message.fill")
                                        .font(.caption)
                                        .foregroundColor(Color(red: 0.08, green: 0.50, blue: 0.24))
                                        .frame(width: 32, height: 32)
                                        .background(Color(red: 0.92, green: 0.99, blue: 0.95))
                                        .clipShape(Circle())
                                }
                                .buttonStyle(.plain)
                                .accessibilityLabel("Message \(entry.name)")

                                Button {
                                    client.placeCall(entry.phone)
                                } label: {
                                    Image(systemName: "phone.fill")
                                        .font(.caption)
                                        .foregroundColor(.white)
                                        .frame(width: 32, height: 32)
                                        .background(Color(red: 0.20, green: 0.78, blue: 0.35))
                                        .clipShape(Circle())
                                }
                                .buttonStyle(.plain)
                                .accessibilityLabel("Call \(entry.name)")
                            }
                            .padding(.horizontal, 16)
                            .padding(.vertical, 8)
                            Divider().padding(.leading, 16)
                        }
                    }
                }
                .frame(maxHeight: isKeypadExpanded ? 148 : .infinity)
            } else {
                Spacer(minLength: 6)
            }

            if !dialNumber.isEmpty {
                VStack(spacing: 4) {
                    if let name = client.contactName(for: dialNumber) {
                        Text(name)
                            .font(.subheadline.weight(.medium))
                            .foregroundColor(Color(red: 0.20, green: 0.78, blue: 0.35))
                    }
                    HStack(spacing: 10) {
                        Text(dialNumber)
                            .font(.system(size: dialNumber.count > 12 ? 26 : 34, weight: .regular))
                            .lineLimit(1)
                            .minimumScaleFactor(0.5)
                            .frame(maxWidth: .infinity)
                    }
                    .padding(.horizontal, 20)

                    HStack(spacing: 14) {
                        Text(EmergencyGuard.isUssdCode(dialNumber) ? "USSD code · \(selectedSimLabel)" : "Via \(selectedSimLabel)")
                            .font(.caption2)
                            .foregroundColor(.secondary)
                        if !EmergencyGuard.isUssdCode(dialNumber) {
                            Button {
                                onMessage(dialNumber)
                            } label: {
                                Label("Send Message", systemImage: "message.fill")
                                    .font(.caption.weight(.semibold))
                                    .foregroundColor(Color(red: 0.08, green: 0.50, blue: 0.24))
                            }
                            .buttonStyle(.plain)
                        }
                    }
                }
                .padding(.vertical, 4)
            } else if isKeypadExpanded {
                Spacer(minLength: 8)
            }

            if isKeypadExpanded {
                VStack(spacing: 12) {
                    ForEach(0..<rows.count, id: \.self) { rowIdx in
                        HStack(spacing: 24) {
                            ForEach(rows[rowIdx], id: \.0) { digit, letters in
                                Button {
                                    client.errorBanner = nil
                                    CallHaptics.controlTap()
                                    dialNumber += digit
                                } label: {
                                    VStack(spacing: 0) {
                                        Text(digit)
                                            .font(.system(size: 32, weight: .regular))
                                            .foregroundColor(.black)
                                        if !letters.isEmpty {
                                            Text(letters)
                                                .font(.system(size: 10, weight: .bold))
                                                .tracking(1.4)
                                                .foregroundColor(Color(.darkGray))
                                        }
                                    }
                                    .frame(width: 78, height: 78)
                                    .background(Color(red: 0.90, green: 0.90, blue: 0.92))
                                    .clipShape(Circle())
                                }
                                .buttonStyle(.plain)
                            }
                        }
                    }
                }
            }

            HStack(spacing: 24) {
                Color.clear
                    .frame(width: 78, height: 78)

                Button {
                    client.placeCall(dialNumber)
                } label: {
                    Image(systemName: "phone.fill")
                        .font(.system(size: 30))
                        .foregroundColor(.white)
                        .frame(width: 78, height: 78)
                        .background(client.canPlaceCalls ? client.appAccentTheme.color : Color.gray.opacity(0.45))
                        .clipShape(Circle())
                }
                .buttonStyle(.plain)
                .disabled(client.connectionState != .connected || !client.isSocketAlive || client.callState != .idle)

                DialpadBackspaceButton(dialNumber: $dialNumber)
            }
            .padding(.top, 2)
            .padding(.bottom, 14)
        }
        .frame(maxWidth: .infinity, maxHeight: .infinity)
        .background(Color(.systemBackground).ignoresSafeArea(edges: .top))
    }

    private var selectedSimLabel: String {
        if let sim = client.simSlots.first(where: { $0.slotIndex == client.selectedSimSlot }) {
            return "\(sim.label) · \(sim.carrier)"
        }
        return "SIM \(client.selectedSimSlot + 1)"
    }
}

private struct DialpadBackspaceButton: View {
    @Binding var dialNumber: String

    @State private var isPressed: Bool = false
    @State private var eraseTask: Task<Void, Never>? = nil

    var body: some View {
        Image(systemName: "delete.left.fill")
            .font(.system(size: 24))
            .foregroundColor(Color(.systemGray))
            .frame(width: 78, height: 78)
            .contentShape(Circle())
            .scaleEffect(isPressed ? 0.88 : 1.0)
            .opacity(dialNumber.isEmpty ? 0.25 : (isPressed ? 0.72 : 1.0))
            .animation(.easeOut(duration: 0.1), value: isPressed)
            .gesture(
                DragGesture(minimumDistance: 0)
                    .onChanged { _ in
                        guard !isPressed else { return }
                        isPressed = true
                        eraseOneCharacter(haptic: true)
                        startAcceleratingErase()
                    }
                    .onEnded { _ in
                        stopErasing()
                    }
            )
            .onDisappear {
                stopErasing()
            }
            .accessibilityLabel("Backspace (hold to erase faster)")
    }

    private func eraseOneCharacter(haptic: Bool) {
        guard !dialNumber.isEmpty else { return }
        dialNumber.removeLast()
        if haptic {
            CallHaptics.controlTap()
        }
    }

    private func startAcceleratingErase() {
        eraseTask?.cancel()
        eraseTask = Task {
            let startedAt = Date()
            try? await Task.sleep(nanoseconds: 340_000_000)
            while !Task.isCancelled {
                let elapsed = Date().timeIntervalSince(startedAt)
                let delayNs: UInt64
                if elapsed < 0.9 {
                    delayNs = 110_000_000
                } else if elapsed < 1.8 {
                    delayNs = 60_000_000
                } else {
                    delayNs = 32_000_000
                }
                let remaining = await MainActor.run { () -> Bool in
                    guard self.isPressed, !self.dialNumber.isEmpty else { return false }
                    self.dialNumber.removeLast()
                    CallHaptics.controlTap()
                    return !self.dialNumber.isEmpty
                }
                if !remaining { break }
                try? await Task.sleep(nanoseconds: delayNs)
            }
        }
    }

    private func stopErasing() {
        isPressed = false
        eraseTask?.cancel()
        eraseTask = nil
    }
}

/// Reliable 5-tab bottom bar (Control is merged inside Settings).
private struct ActorBottomTabBar: View {
    let selectedTab: Int
    let isKeypadExpanded: Bool
    let missedBadge: Int
    let messagesBadge: Int
    var activeColor: Color = Color(red: 0.20, green: 0.78, blue: 0.35)
    let onSelect: (Int) -> Void

    private struct TabItemMeta {
        let index: Int
        let title: String
        let icon: String
        let badge: Int
    }

    private var items: [TabItemMeta] {
        [
            TabItemMeta(index: 0, title: "Recents", icon: "clock.fill", badge: missedBadge),
            TabItemMeta(index: 1, title: "Contacts", icon: "person.crop.circle.fill", badge: 0),
            TabItemMeta(index: 2, title: "Keypad", icon: isKeypadExpanded ? "circle.grid.3x3.fill" : "chevron.up.circle.fill", badge: 0),
            TabItemMeta(index: 3, title: "Messages", icon: "message.fill", badge: messagesBadge),
            TabItemMeta(index: 4, title: "Settings", icon: "gearshape.fill", badge: 0)
        ]
    }

    var body: some View {
        VStack(spacing: 0) {
            Divider()
            HStack(spacing: 0) {
                ForEach(items, id: \.index) { item in
                    let isSelected = selectedTab == item.index
                    Button {
                        onSelect(item.index)
                    } label: {
                        VStack(spacing: 3) {
                            ZStack(alignment: .topTrailing) {
                                Image(systemName: item.icon)
                                    .font(.system(size: 19, weight: isSelected ? .semibold : .regular))
                                    .frame(height: 22)

                                if item.badge > 0 {
                                    Text(item.badge > 99 ? "99+" : "\(item.badge)")
                                        .font(.system(size: 9, weight: .bold))
                                        .foregroundColor(.white)
                                        .padding(.horizontal, 4)
                                        .padding(.vertical, 1)
                                        .background(Color.red)
                                        .clipShape(Capsule())
                                        .offset(x: 10, y: -4)
                                }
                            }
                            Text(item.title)
                                .font(.system(size: 10, weight: isSelected ? .semibold : .medium))
                                .lineLimit(1)
                                .minimumScaleFactor(0.8)
                        }
                        .foregroundColor(isSelected ? activeColor : Color(.secondaryLabel))
                        .frame(maxWidth: .infinity)
                        .padding(.top, 7)
                        .padding(.bottom, 5)
                        .contentShape(Rectangle())
                    }
                    .buttonStyle(.plain)
                    .accessibilityLabel(item.title)
                }
            }
            .background(Color(.systemBackground).ignoresSafeArea(edges: .bottom))
        }
    }
}

struct IosRecentsView: View {
    @ObservedObject var client: ActorClient
    let onRedial: (String, Int) -> Void
    @State private var filterMode: Int = 0 // 0 = All, 1 = Missed

    private var displayedRecents: [RecentCallEntry] {
        if filterMode == 1 {
            return client.recents.filter { $0.callType == "missed" || $0.callType == "rejected" }
        }
        return client.recents
    }

    var body: some View {
        NavigationStack {
            VStack(spacing: 0) {
                Picker("Filter", selection: $filterMode) {
                    Text("All").tag(0)
                    Text("Missed").tag(1)
                }
                .pickerStyle(.segmented)
                .padding(.horizontal, 16)
                .padding(.vertical, 8)

                List {
                    if displayedRecents.isEmpty {
                        Text(filterMode == 1 ? "No Missed Calls" : "No Recent Calls")
                            .foregroundColor(.secondary)
                    } else {
                        ForEach(displayedRecents) { entry in
                            let isMissed = entry.callType == "missed" || entry.callType == "rejected"
                            Button {
                                onRedial(entry.number, entry.simSlot)
                            } label: {
                                HStack(spacing: 10) {
                                    Image(systemName: iconName(for: entry.callType))
                                        .font(.caption.bold())
                                        .foregroundColor(isMissed ? .red : .secondary)
                                        .frame(width: 18)
                                    VStack(alignment: .leading, spacing: 3) {
                                        Text(client.contactName(for: entry.number) ?? entry.number)
                                            .font(.headline)
                                            .foregroundColor(isMissed ? .red : .primary)
                                        Text("\(labelFor(entry.callType)) · SIM \(entry.simSlot + 1) · \(entry.durationSec)s · \(entry.timestamp)")
                                            .font(.caption)
                                            .foregroundColor(.secondary)
                                    }
                                    Spacer()
                                    Image(systemName: "phone.fill")
                                        .foregroundColor(Color(red: 0.20, green: 0.78, blue: 0.35))
                                }
                            }
                        }
                    }
                }
                .listStyle(.plain)
            }
            .navigationTitle("Recents")
            .onAppear {
                client.markRecentsSeen()
                client.syncCallLog()
            }
        }
    }

    private func iconName(for type: String?) -> String {
        switch type {
        case "incoming": return "phone.arrow.down.left.fill"
        case "missed", "rejected": return "phone.down.fill"
        default: return "phone.arrow.up.right.fill"
        }
    }

    private func labelFor(_ type: String?) -> String {
        switch type {
        case "incoming": return "Incoming"
        case "missed": return "Missed"
        case "rejected": return "Declined"
        default: return "Outgoing"
        }
    }
}

struct IosContactsView: View {
    @ObservedObject var client: ActorClient
    let onCall: (String) -> Void
    let onMessage: (String) -> Void

    @State private var searchText = ""
    @State private var showAddSheet = false
    @State private var newName = ""
    @State private var newPhone = ""

    private var filteredContacts: [ContactEntry] {
        let q = searchText.trimmingCharacters(in: .whitespacesAndNewlines)
        guard !q.isEmpty else { return client.contacts }
        return client.contacts.filter {
            $0.name.localizedCaseInsensitiveContains(q) || $0.phone.contains(q)
        }
    }

    var body: some View {
        NavigationStack {
            List {
                Section("All Contacts (\(filteredContacts.count))") {
                    if filteredContacts.isEmpty {
                        Text("No contacts yet. Tap + above or open Settings → Contacts to sync or import.")
                            .font(.footnote)
                            .foregroundColor(.secondary)
                    } else {
                        ForEach(filteredContacts) { contact in
                            HStack {
                                VStack(alignment: .leading, spacing: 2) {
                                    Text(contact.name)
                                        .font(.headline)
                                    Text(contact.phone)
                                        .font(.caption)
                                        .foregroundColor(.secondary)
                                }
                                Spacer()
                                Button {
                                    onMessage(contact.phone)
                                } label: {
                                    Image(systemName: "message.fill")
                                        .foregroundColor(.blue)
                                        .padding(8)
                                }
                                .buttonStyle(.plain)

                                Button {
                                    onCall(contact.phone)
                                } label: {
                                    Image(systemName: "phone.fill")
                                        .foregroundColor(Color(red: 0.20, green: 0.78, blue: 0.35))
                                        .padding(8)
                                }
                                .buttonStyle(.plain)
                            }
                        }
                    }
                }
            }
            .searchable(text: $searchText, prompt: "Search Contacts")
            .navigationTitle("Contacts")
            .toolbar {
                ToolbarItem(placement: .navigationBarTrailing) {
                    Button {
                        showAddSheet = true
                    } label: {
                        Image(systemName: "plus")
                    }
                }
            }
            .sheet(isPresented: $showAddSheet) {
                NavigationStack {
                    Form {
                        TextField("Full Name", text: $newName)
                        TextField("Phone Number", text: $newPhone)
                            .keyboardType(.phonePad)
                    }
                    .navigationTitle("New Contact")
                    .toolbar {
                        ToolbarItem(placement: .cancellationAction) {
                            Button("Cancel") { showAddSheet = false }
                        }
                        ToolbarItem(placement: .confirmationAction) {
                            Button("Save") {
                                client.addContact(name: newName, phone: newPhone)
                                newName = ""
                                newPhone = ""
                                showAddSheet = false
                            }
                            .disabled(newName.trimmingCharacters(in: .whitespaces).isEmpty || newPhone.trimmingCharacters(in: .whitespaces).isEmpty)
                        }
                    }
                }
            }
        }
    }
}

private func isDialableAddress(_ raw: String) -> Bool {
    raw.filter(\.isNumber).count >= 3 && !raw.contains(where: { $0.isLetter })
}

private struct SmsThread: Identifiable {
    let id: String
    let address: String
    let latest: SmsMessageEntry
}

/// Compact WhatsApp-style speech-bubble + padlock icon with a smooth lock-settle animation.
private struct AnimatedLockedChatIcon: View {
    let color: Color
    let trigger: Int

    @State private var shackleLift: CGFloat = 0
    @State private var tiltDegrees: Double = 0
    @State private var iconScale: CGFloat = 1.0

    var body: some View {
        ZStack {
            // Padlock shackle arch above the speech bubble
            LockShackleShape()
                .stroke(color, style: StrokeStyle(lineWidth: 1.6, lineCap: .round, lineJoin: .round))
                .frame(width: 9.0, height: 6.5)
                .offset(y: -7.9 + shackleLift)

            // Speech bubble body
            ChatBubbleLockBodyShape()
                .stroke(color, style: StrokeStyle(lineWidth: 1.55, lineCap: .round, lineJoin: .round))
                .frame(width: 17, height: 13.5)
                .offset(y: 2.0)

            // Subtle horizontal message lines inside bubble
            VStack(alignment: .leading, spacing: 2.2) {
                Capsule()
                    .fill(color)
                    .frame(width: 9.0, height: 1.3)
                Capsule()
                    .fill(color)
                    .frame(width: 9.0, height: 1.3)
                Capsule()
                    .fill(color)
                    .frame(width: 5.2, height: 1.3)
            }
            .offset(y: 0.95)
        }
        .frame(width: 24, height: 24)
        .scaleEffect(iconScale)
        .rotationEffect(.degrees(tiltDegrees))
        .onAppear {
            playLockAnimation()
        }
        .onChange(of: trigger) { _ in
            playLockAnimation()
        }
    }

    private func playLockAnimation() {
        shackleLift = -3.4
        tiltDegrees = -7
        iconScale = 0.88
        withAnimation(.spring(response: 0.36, dampingFraction: 0.52).delay(0.06)) {
            shackleLift = 0
            tiltDegrees = 0
            iconScale = 1.0
        }
    }
}

private struct LockShackleShape: Shape {
    func path(in rect: CGRect) -> Path {
        let radius = rect.width / 2.0
        var path = Path()
        path.move(to: CGPoint(x: rect.minX, y: rect.maxY))
        path.addLine(to: CGPoint(x: rect.minX, y: rect.minY + radius))
        path.addArc(
            center: CGPoint(x: rect.midX, y: rect.minY + radius),
            radius: radius,
            startAngle: .degrees(180),
            endAngle: .degrees(0),
            clockwise: false
        )
        path.addLine(to: CGPoint(x: rect.maxX, y: rect.maxY))
        return path
    }
}

private struct ChatBubbleLockBodyShape: Shape {
    func path(in rect: CGRect) -> Path {
        let r: CGFloat = 3.0
        let bottomY = rect.maxY - 2.2
        var path = Path()
        path.move(to: CGPoint(x: rect.minX + r, y: rect.minY))
        path.addLine(to: CGPoint(x: rect.maxX - r, y: rect.minY))
        path.addArc(
            center: CGPoint(x: rect.maxX - r, y: rect.minY + r),
            radius: r,
            startAngle: .degrees(-90),
            endAngle: .degrees(0),
            clockwise: false
        )
        path.addLine(to: CGPoint(x: rect.maxX, y: bottomY - r))
        path.addArc(
            center: CGPoint(x: rect.maxX - r, y: bottomY - r),
            radius: r,
            startAngle: .degrees(0),
            endAngle: .degrees(90),
            clockwise: false
        )
        path.addLine(to: CGPoint(x: rect.minX + 6.2, y: bottomY))
        path.addLine(to: CGPoint(x: rect.minX + 2.8, y: rect.maxY))
        path.addLine(to: CGPoint(x: rect.minX + 2.8, y: bottomY))
        path.addLine(to: CGPoint(x: rect.minX + r, y: bottomY))
        path.addArc(
            center: CGPoint(x: rect.minX + r, y: bottomY - r),
            radius: r,
            startAngle: .degrees(90),
            endAngle: .degrees(180),
            clockwise: false
        )
        path.addLine(to: CGPoint(x: rect.minX, y: rect.minY + r))
        path.addArc(
            center: CGPoint(x: rect.minX + r, y: rect.minY + r),
            radius: r,
            startAngle: .degrees(180),
            endAngle: .degrees(270),
            clockwise: false
        )
        path.closeSubpath()
        return path
    }
}

/// Observes the enclosing List's UIScrollView so Locked chats ONLY reveals when the user
/// starts dragging at the very top of the chat list and intentionally pulls hard downward.
private struct MessagesTopOverscrollDetector: UIViewRepresentable {
    let isEnabled: Bool
    let isRevealed: Bool
    let onReveal: () -> Void
    let onHide: () -> Void

    func makeCoordinator() -> Coordinator {
        Coordinator(parent: self)
    }

    func makeUIView(context: Context) -> ObserverHostView {
        let view = ObserverHostView()
        view.backgroundColor = .clear
        view.isUserInteractionEnabled = false
        view.onWindowAttach = { [weak coordinator = context.coordinator, weak view] in
            guard let coordinator, let view else { return }
            coordinator.attachIfNeeded(from: view)
        }
        return view
    }

    func updateUIView(_ uiView: ObserverHostView, context: Context) {
        context.coordinator.parent = self
        context.coordinator.attachIfNeeded(from: uiView)
    }

    static func dismantleUIView(_ uiView: ObserverHostView, coordinator: Coordinator) {
        coordinator.detach()
    }

    final class ObserverHostView: UIView {
        var onWindowAttach: (() -> Void)?

        override func didMoveToWindow() {
            super.didMoveToWindow()
            if window != nil {
                onWindowAttach?()
            }
        }
    }

    final class Coordinator: NSObject {
        var parent: MessagesTopOverscrollDetector
        private weak var scrollView: UIScrollView?
        private var offsetObservation: NSKeyValueObservation?
        private var wasDragging = false
        private var dragStartedAtTop = false
        private var didTriggerThisDrag = false
        private let revealThreshold: CGFloat = 92.0
        private let hideThreshold: CGFloat = -36.0

        init(parent: MessagesTopOverscrollDetector) {
            self.parent = parent
            super.init()
        }

        deinit {
            detach()
        }

        func attachIfNeeded(from view: UIView) {
            if let existing = scrollView, existing.window != nil {
                return
            }
            detach()
            guard let found = findEnclosingScrollView(startingAt: view) else {
                return
            }
            scrollView = found
            found.panGestureRecognizer.addTarget(self, action: #selector(handlePan(_:)))
            offsetObservation = found.observe(\.contentOffset, options: [.new]) { [weak self] sv, _ in
                self?.evaluate(scrollView: sv)
            }
        }

        func detach() {
            offsetObservation?.invalidate()
            offsetObservation = nil
            if let sv = scrollView {
                sv.panGestureRecognizer.removeTarget(self, action: #selector(handlePan(_:)))
            }
            scrollView = nil
            wasDragging = false
            dragStartedAtTop = false
            didTriggerThisDrag = false
        }

        private func findEnclosingScrollView(startingAt view: UIView) -> UIScrollView? {
            var current: UIView? = view.superview
            while let candidate = current {
                if let sv = candidate as? UIScrollView {
                    return sv
                }
                current = candidate.superview
            }
            return nil
        }

        @objc private func handlePan(_ recognizer: UIPanGestureRecognizer) {
            guard let sv = scrollView else { return }
            let pullFromTop = -(sv.contentOffset.y + sv.adjustedContentInset.top)
            switch recognizer.state {
            case .began:
                wasDragging = true
                didTriggerThisDrag = false
                // Strictly require starting at the very top of the chat rows (never mid-list).
                dragStartedAtTop = (pullFromTop >= -4.0)
            case .ended, .cancelled, .failed:
                wasDragging = false
                dragStartedAtTop = false
                didTriggerThisDrag = false
            default:
                break
            }
        }

        private func evaluate(scrollView sv: UIScrollView) {
            let pullFromTop = -(sv.contentOffset.y + sv.adjustedContentInset.top)
            let isDragging = sv.isDragging

            if !isDragging {
                if wasDragging {
                    wasDragging = false
                    dragStartedAtTop = false
                    didTriggerThisDrag = false
                }
                return
            }

            if !parent.isEnabled {
                return
            }

            if !wasDragging {
                wasDragging = true
                didTriggerThisDrag = false
                dragStartedAtTop = (pullFromTop >= -4.0 && pullFromTop <= 18.0)
            }

            if !parent.isRevealed {
                let translation = sv.panGestureRecognizer.translation(in: sv)
                if dragStartedAtTop &&
                    !didTriggerThisDrag &&
                    pullFromTop >= revealThreshold &&
                    translation.y >= 88.0 &&
                    abs(translation.x) < 42.0 {
                    didTriggerThisDrag = true
                    dragStartedAtTop = false
                    DispatchQueue.main.async { [weak self] in
                        self?.parent.onReveal()
                    }
                }
            } else if pullFromTop < hideThreshold {
                DispatchQueue.main.async { [weak self] in
                    self?.parent.onHide()
                }
            }
        }
    }
}

/// Disables UIKit's status-bar/top-edge scrollsToTop gesture on the enclosing UIScrollView
/// so tapping near the navigation bar icons never jumps unexpectedly to the first message.
private struct DisableScrollToTop: UIViewRepresentable {
    func makeUIView(context: Context) -> HostView {
        let view = HostView()
        view.backgroundColor = .clear
        view.isUserInteractionEnabled = false
        return view
    }

    func updateUIView(_ uiView: HostView, context: Context) {
        uiView.apply()
    }

    final class HostView: UIView {
        override func didMoveToWindow() {
            super.didMoveToWindow()
            apply()
        }

        func apply() {
            var current: UIView? = superview
            while let candidate = current {
                if let sv = candidate as? UIScrollView {
                    sv.scrollsToTop = false
                    return
                }
                current = candidate.superview
            }
        }
    }
}

private struct SmsThreadRowContent: View {
    @ObservedObject var client: ActorClient
    let thread: SmsThread
    let isPinned: Bool
    let isUnread: Bool
    let isLocked: Bool

    var body: some View {
        let hasLatestOtp = thread.latest.direction != "out" && OtpExtractor.extractCode(from: thread.latest.body, sender: thread.latest.address) != nil
        let parsedReply = client.parsedQuotesById[thread.latest.id]
        let previewText = parsedReply?.reply ?? thread.latest.body
        HStack(alignment: .center, spacing: 12) {
            Circle()
                .fill(client.appAccentTheme.color.opacity(isUnread ? 0.28 : 0.18))
                .frame(width: 40, height: 40)
                .overlay(
                    Image(systemName: hasLatestOtp ? "key.fill" : (thread.latest.direction == "out" ? "arrow.up.right" : "arrow.down.left"))
                        .font(.caption.bold())
                        .foregroundColor(client.appAccentTheme.deepColor)
                )
            VStack(alignment: .leading, spacing: 3) {
                HStack(spacing: 5) {
                    Text(client.contactName(for: thread.address) ?? thread.address)
                        .font(isUnread ? .headline.weight(.bold) : .headline)
                        .foregroundColor(.primary)
                        .lineLimit(1)
                    if isLocked {
                        Image(systemName: "lock.fill")
                            .font(.system(size: 10, weight: .semibold))
                            .foregroundColor(.secondary)
                    }
                    if isPinned {
                        Image(systemName: "pin.fill")
                            .font(.system(size: 11, weight: .semibold))
                            .foregroundColor(client.appAccentTheme.deepColor)
                    }
                    if hasLatestOtp {
                        Text("OTP")
                            .font(.system(size: 10, weight: .bold))
                            .foregroundColor(client.appAccentTheme.deepColor)
                            .padding(.horizontal, 5)
                            .padding(.vertical, 1)
                            .background(client.appAccentTheme.color.opacity(0.18))
                            .cornerRadius(4)
                    }
                    Spacer()
                    Text("SIM \(thread.latest.simSlot + 1)")
                        .font(.caption2)
                        .foregroundColor(isUnread ? client.appAccentTheme.deepColor : .secondary)
                }
                HStack(spacing: 4) {
                    if parsedReply != nil {
                        Image(systemName: "arrowshape.turn.up.left.fill")
                            .font(.system(size: 10))
                            .foregroundColor(.secondary)
                    }
                    Text("\(thread.latest.direction == "out" ? "You: " : "")\(previewText)")
                        .font(isUnread ? .subheadline.weight(.medium) : .subheadline)
                        .foregroundColor(isUnread ? .primary : .secondary)
                        .lineLimit(2)
                }
            }
        }
        .overlay(alignment: .leading) {
            if isUnread {
                Circle()
                    .fill(client.appAccentTheme.color)
                    .frame(width: 8, height: 8)
                    .offset(x: -11)
            }
        }
        .padding(.vertical, 2)
    }
}

struct IosMessagesView: View {
    @ObservedObject var client: ActorClient
    @Binding var openAddress: String?
    @Binding var isInThread: Bool

    @State private var searchText = ""
    @State private var showOtpOnly = false
    @State private var copiedOtpId: String? = nil
    @State private var navPath: [String] = []
    @State private var showLockedChatsRow = false
    @State private var lockedIconAnimTrigger = 0
    @State private var lockedRowRevealTime: Date = .distantPast
    @State private var lockedViewSettled = false
    @State private var showLockedChatsCover = false
    @State private var lockedCoverInitialThread: String? = nil
    @State private var lockAuthError: String? = nil
    @State private var lockNotice: String? = nil
    @State private var isAuthenticatingLock = false
    @State private var pendingCallAddress: String? = nil

    private func buildThreads(lockedOnly: Bool) -> [SmsThread] {
        var latestByKey: [String: SmsMessageEntry] = [:]
        for msg in client.smsMessages {
            let key = ActorClient.threadMatchKey(msg.address)
            let isLocked = client.isThreadKeyLocked(key)
            if isLocked != lockedOnly { continue }
            if let existing = latestByKey[key] {
                if msg.timestamp >= existing.timestamp {
                    latestByKey[key] = msg
                }
            } else {
                latestByKey[key] = msg
            }
        }
        return latestByKey
            .sorted { a, b in
                let pinnedA = client.isThreadPinned(address: a.value.address)
                let pinnedB = client.isThreadPinned(address: b.value.address)
                if pinnedA != pinnedB {
                    return pinnedA
                }
                return a.value.timestamp > b.value.timestamp
            }
            .map { SmsThread(id: $0.key, address: $0.value.address, latest: $0.value) }
    }

    private var allThreads: [SmsThread] {
        buildThreads(lockedOnly: false)
    }

    private var lockedThreads: [SmsThread] {
        buildThreads(lockedOnly: true)
    }

    private func threadContainsOtp(_ thread: SmsThread) -> Bool {
        client.smsMessages.contains { msg in
            ActorClient.threadMatchKey(msg.address) == thread.id &&
            msg.direction != "out" &&
            OtpExtractor.extractCode(from: msg.body, sender: msg.address) != nil
        }
    }

    private var filteredThreads: [SmsThread] {
        let base = showOtpOnly ? allThreads.filter { threadContainsOtp($0) } : allThreads
        let q = searchText.trimmingCharacters(in: .whitespacesAndNewlines)
        guard !q.isEmpty else { return base }
        return base.filter { thread in
            let name = client.contactName(for: thread.address) ?? ""
            if thread.address.localizedCaseInsensitiveContains(q) || name.localizedCaseInsensitiveContains(q) {
                return true
            }
            return client.smsMessages.contains { msg in
                ActorClient.threadMatchKey(msg.address) == thread.id &&
                msg.body.localizedCaseInsensitiveContains(q)
            }
        }
    }

    private func requestUnlockLockedChats(initialThread: String? = nil) {
        guard !isAuthenticatingLock else { return }
        if client.lockedThreadKeys.isEmpty {
            lockNotice = "Touch and hold any chat and tap Lock to move it here."
            DispatchQueue.main.asyncAfter(deadline: .now() + 3.0) {
                if lockNotice == "Touch and hold any chat and tap Lock to move it here." {
                    withAnimation { lockNotice = nil }
                }
            }
            return
        }
        isAuthenticatingLock = true
        client.authenticateForLockedChats { success, errorMsg in
            isAuthenticatingLock = false
            if success {
                client.isLockedChatsUnlocked = true
                lockedCoverInitialThread = initialThread
                showLockedChatsCover = true
                showLockedChatsRow = false
            } else if let errorMsg, !errorMsg.isEmpty {
                lockAuthError = errorMsg
            }
        }
    }

    private func lockThreadWithHint(_ address: String) {
        let nowLocked = client.toggleLockThread(address: address)
        if nowLocked {
            withAnimation(.spring(response: 0.32, dampingFraction: 0.8)) {
                showLockedChatsRow = false
                lockNotice = "Chat locked. Pull down to reveal."
            }
            DispatchQueue.main.asyncAfter(deadline: .now() + 3.5) {
                withAnimation(.easeOut(duration: 0.25)) {
                    if lockNotice == "Chat locked. Pull down to reveal." {
                        lockNotice = nil
                    }
                }
            }
        }
    }

    private func applyPendingNavigation() {
        if client.requestedOtpFilter {
            showOtpOnly = true
            client.requestedOtpFilter = false
        }
        if client.requestedOpenLockedChats {
            let target = client.pendingLockedThreadAddress
            client.requestedOpenLockedChats = false
            client.pendingLockedThreadAddress = nil
            requestUnlockLockedChats(initialThread: target)
            return
        }
        if client.requestedCompose {
            let target = (client.requestedThreadAddress ?? "").trimmingCharacters(in: .whitespacesAndNewlines)
            client.requestedCompose = false
            client.requestedThreadAddress = nil
            if !target.isEmpty && client.isThreadLocked(address: target) {
                requestUnlockLockedChats(initialThread: target)
            } else {
                navPath = [target.isEmpty ? "__NEW__" : target]
            }
        } else if let target = client.requestedThreadAddress, !target.isEmpty {
            client.requestedThreadAddress = nil
            if client.isThreadLocked(address: target) {
                requestUnlockLockedChats(initialThread: target)
            } else {
                navPath = [target]
            }
        }
    }

    var body: some View {
        NavigationStack(path: $navPath) {
            VStack(spacing: 0) {
                if let otp = client.latestOtp, !client.isThreadLocked(address: otp.sender) {
                    HStack(spacing: 10) {
                        Image(systemName: "lock.shield.fill")
                            .font(.title3)
                            .foregroundColor(client.appAccentTheme.deepColor)
                        VStack(alignment: .leading, spacing: 1) {
                            HStack(spacing: 6) {
                                Text("\(otp.brand) OTP")
                                    .font(.caption.weight(.semibold))
                                    .foregroundColor(.primary)
                                Text(otp.code)
                                    .font(.subheadline.monospacedDigit().bold())
                                    .foregroundColor(client.appAccentTheme.deepColor)
                            }
                            Text(copiedOtpId == otp.id || otp.copiedAutomatically ? "Copied to clipboard — ready to paste" : "Tap Copy to paste into your banking app")
                                .font(.caption2)
                                .foregroundColor(.secondary)
                        }
                        Spacer()
                        Button(copiedOtpId == otp.id ? "Copied" : "Copy") {
                            client.copyOtp(otp.code)
                            copiedOtpId = otp.id
                        }
                        .font(.caption.bold())
                        .buttonStyle(.borderedProminent)
                        .tint(client.appAccentTheme.color)
                        Button {
                            client.dismissLatestOtp()
                        } label: {
                            Image(systemName: "xmark")
                                .font(.caption.bold())
                                .foregroundColor(.secondary)
                                .padding(4)
                        }
                        .accessibilityLabel("Dismiss OTP banner")
                    }
                    .padding(.horizontal, 14)
                    .padding(.vertical, 9)
                    .background(Color(.secondarySystemBackground))
                    .overlay(alignment: .bottom) {
                        Divider()
                    }
                }
                if let notice = lockNotice {
                    HStack(spacing: 8) {
                        Image(systemName: "lock.fill")
                            .font(.caption.bold())
                            .foregroundColor(client.appAccentTheme.deepColor)
                        Text(notice)
                            .font(.caption.weight(.medium))
                            .foregroundColor(.primary)
                        Spacer()
                    }
                    .padding(.horizontal, 14)
                    .padding(.vertical, 8)
                    .background(client.appAccentTheme.color.opacity(0.12))
                    .transition(.move(edge: .top).combined(with: .opacity))
                }
                List {
                    if !lockedThreads.isEmpty {
                        Color.clear
                            .frame(height: 0.1)
                            .listRowInsets(EdgeInsets())
                            .listRowSeparator(.hidden)
                            .listRowBackground(Color.clear)
                            .background(
                                MessagesTopOverscrollDetector(
                                    isEnabled: lockedViewSettled && !lockedThreads.isEmpty,
                                    isRevealed: showLockedChatsRow,
                                    onReveal: {
                                        guard lockedViewSettled, !lockedThreads.isEmpty, !showLockedChatsRow else { return }
                                        CallHaptics.controlTap()
                                        lockedRowRevealTime = Date()
                                        lockedIconAnimTrigger += 1
                                        withAnimation(.spring(response: 0.28, dampingFraction: 0.82)) {
                                            showLockedChatsRow = true
                                        }
                                    },
                                    onHide: {
                                        guard showLockedChatsRow else { return }
                                        guard Date().timeIntervalSince(lockedRowRevealTime) > 0.65 else { return }
                                        withAnimation(.easeOut(duration: 0.18)) {
                                            showLockedChatsRow = false
                                        }
                                    }
                                )
                            )
                    }

                    if showLockedChatsRow && !lockedThreads.isEmpty {
                        let lockedUnread = client.unreadLockedMessagesCount
                        Button {
                            CallHaptics.controlTap()
                            lockedIconAnimTrigger += 1
                            requestUnlockLockedChats()
                        } label: {
                            VStack(spacing: 0) {
                                HStack(alignment: .center, spacing: 12) {
                                    AnimatedLockedChatIcon(
                                        color: Color(.secondaryLabel),
                                        trigger: lockedIconAnimTrigger
                                    )
                                    .frame(width: 40, height: 32)

                                    Text("Locked chats")
                                        .font(.system(size: 16, weight: .medium))
                                        .foregroundColor(Color(.secondaryLabel))
                                        .lineLimit(1)

                                    Spacer(minLength: 8)

                                    if lockedUnread > 0 {
                                        Circle()
                                            .fill(client.appAccentTheme.color)
                                            .frame(width: 7, height: 7)
                                    }
                                }
                                .frame(height: 46)
                                .padding(.horizontal, 16)
                                .contentShape(Rectangle())

                                Rectangle()
                                    .fill(Color(.separator).opacity(0.65))
                                    .frame(height: 0.5)
                                    .padding(.leading, 68)
                                    .padding(.trailing, 16)
                            }
                        }
                        .buttonStyle(.plain)
                        .listRowInsets(EdgeInsets())
                        .listRowSeparator(.hidden)
                        .listRowBackground(Color.clear)
                        .transition(.move(edge: .top).combined(with: .opacity))
                    }

                    if filteredThreads.isEmpty {
                        VStack(alignment: .leading, spacing: 6) {
                            Text(showOtpOnly ? "No Verification Codes" : (searchText.isEmpty ? "No Synced Messages" : "No Matching Messages"))
                                .font(.headline)
                            Text(showOtpOnly ? "Incoming JazzCash, Easypaisa, and banking OTPs will appear here." : (searchText.isEmpty ? (lockedThreads.isEmpty ? "All sent and received texts sync automatically from your Actual phone." : "Pull down firmly from the top to reveal Locked chats.") : "Try another name, phone number, or word."))
                                .font(.caption)
                                .foregroundColor(.secondary)
                        }
                        .padding(.vertical, 8)
                    } else {
                        ForEach(filteredThreads) { thread in
                            let isPinned = client.isThreadPinned(address: thread.address)
                            let isUnread = client.isThreadUnread(address: thread.address)
                            let isBlocked = client.isBlocked(thread.address)
                            let canCall = isDialableAddress(thread.address) && client.canPlaceCalls
                            NavigationLink(value: thread.address) {
                                SmsThreadRowContent(
                                    client: client,
                                    thread: thread,
                                    isPinned: isPinned,
                                    isUnread: isUnread,
                                    isLocked: false
                                )
                            }
                            .listRowInsets(EdgeInsets(top: 10, leading: 16, bottom: 10, trailing: 16))
                            .listRowBackground(isUnread ? client.appAccentTheme.color.opacity(0.09) : Color.clear)
                            .contextMenu {
                                Button {
                                    if isUnread {
                                        client.markThreadRead(address: thread.address)
                                    } else {
                                        client.markThreadUnread(address: thread.address)
                                    }
                                } label: {
                                    Label(isUnread ? "Mark as Read" : "Mark as Unread", systemImage: isUnread ? "envelope.open" : "envelope.badge")
                                }
                                Button {
                                    client.togglePinThread(address: thread.address)
                                } label: {
                                    Label(isPinned ? "Unpin Chat" : "Pin Chat", systemImage: isPinned ? "pin.slash" : "pin")
                                }
                                if canCall {
                                    Button {
                                        pendingCallAddress = thread.address
                                    } label: {
                                        Label("Call", systemImage: "phone")
                                    }
                                }
                                Button {
                                    lockThreadWithHint(thread.address)
                                } label: {
                                    Label("Lock Chat", systemImage: "lock")
                                }
                                Divider()
                                Button(role: isBlocked ? nil : .destructive) {
                                    if isBlocked {
                                        client.unblockNumber(thread.address)
                                    } else {
                                        client.blockNumber(thread.address)
                                    }
                                } label: {
                                    Label(isBlocked ? "Unblock Sender" : "Block Sender", systemImage: isBlocked ? "checkmark.shield" : "hand.raised")
                                }
                            }
                        }
                    }
                }
                .listStyle(.plain)
                .scrollDismissesKeyboard(.interactively)

                // Persistent bottom search bar (iOS Messages style)
                HStack(spacing: 8) {
                    Image(systemName: "magnifyingglass")
                        .foregroundColor(.secondary)
                    TextField("Search number, contact, or message", text: $searchText)
                        .textInputAutocapitalization(.never)
                        .autocorrectionDisabled(true)
                    if !searchText.isEmpty {
                        Button {
                            searchText = ""
                        } label: {
                            Image(systemName: "xmark.circle.fill")
                                .foregroundColor(.secondary)
                        }
                    }
                }
                .padding(.horizontal, 12)
                .padding(.vertical, 9)
                .background(Color(.secondarySystemBackground))
                .cornerRadius(12)
                .padding(.horizontal, 12)
                .padding(.vertical, 8)
                .background(Color(.systemBackground))
            }
            .navigationTitle("Messages")
            .navigationDestination(for: String.self) { address in
                IosSmsThreadView(client: client, address: address)
            }
            .onAppear {
                showLockedChatsRow = false
                lockedViewSettled = false
                DispatchQueue.main.asyncAfter(deadline: .now() + 0.4) {
                    lockedViewSettled = true
                }
                client.syncMessages()
                applyPendingNavigation()
                isInThread = !navPath.isEmpty
            }
            .onDisappear {
                showLockedChatsRow = false
                lockedViewSettled = false
            }
            .onChange(of: navPath) { nextPath in
                isInThread = !nextPath.isEmpty
            }
            .onChange(of: client.requestedCompose) { next in
                if next {
                    applyPendingNavigation()
                }
            }
            .onChange(of: client.requestedOtpFilter) { next in
                if next {
                    applyPendingNavigation()
                }
            }
            .onChange(of: client.requestedThreadAddress) { next in
                if next != nil {
                    applyPendingNavigation()
                }
            }
            .onChange(of: client.requestedOpenLockedChats) { next in
                if next {
                    applyPendingNavigation()
                }
            }
            .onChange(of: client.isLockedChatsUnlocked) { unlocked in
                if !unlocked && showLockedChatsCover {
                    showLockedChatsCover = false
                    lockedCoverInitialThread = nil
                }
            }
            .fullScreenCover(isPresented: $showLockedChatsCover, onDismiss: {
                client.relockChats()
                lockedCoverInitialThread = nil
            }) {
                IosLockedChatsView(
                    client: client,
                    initialThreadAddress: lockedCoverInitialThread,
                    onClose: {
                        client.relockChats()
                        showLockedChatsCover = false
                    }
                )
            }
            .alert("Locked Chats", isPresented: Binding(
                get: { lockAuthError != nil },
                set: { if !$0 { lockAuthError = nil } }
            )) {
                Button("OK", role: .cancel) { lockAuthError = nil }
            } message: {
                Text(lockAuthError ?? "")
            }
            .alert(
                "Call \(pendingCallAddress.map { client.contactName(for: $0) ?? $0 } ?? "")?",
                isPresented: Binding(
                    get: { pendingCallAddress != nil },
                    set: { if !$0 { pendingCallAddress = nil } }
                )
            ) {
                Button("Cancel", role: .cancel) { pendingCallAddress = nil }
                Button("Call") {
                    if let target = pendingCallAddress {
                        pendingCallAddress = nil
                        client.placeCall(target)
                    }
                }
            } message: {
                if let addr = pendingCallAddress, let name = client.contactName(for: addr), !name.isEmpty {
                    Text(addr)
                } else {
                    Text("Place a call using your Actual phone?")
                }
            }
            .toolbar {
                ToolbarItem(placement: .navigationBarLeading) {
                    Menu {
                        Button {
                            showOtpOnly = false
                        } label: {
                            Label("All Messages", systemImage: showOtpOnly ? "tray" : "checkmark")
                        }
                        Button {
                            showOtpOnly = true
                        } label: {
                            Label("Verification Codes", systemImage: showOtpOnly ? "checkmark" : "lock.shield")
                        }
                    } label: {
                        Image(systemName: showOtpOnly ? "line.3.horizontal.decrease.circle.fill" : "line.3.horizontal.decrease.circle")
                    }
                    .accessibilityLabel("Filter messages")
                }
                ToolbarItem(placement: .navigationBarTrailing) {
                    Button {
                        navPath = ["__NEW__"]
                    } label: {
                        Image(systemName: "square.and.pencil")
                    }
                    .accessibilityLabel("New Message")
                }
            }
            .onChange(of: openAddress) { next in
                if let next, !next.isEmpty {
                    openAddress = nil
                    if client.isThreadLocked(address: next) {
                        requestUnlockLockedChats(initialThread: next)
                    } else {
                        navPath = [next]
                    }
                }
            }
        }
    }
}

struct IosLockedChatsView: View {
    @ObservedObject var client: ActorClient
    let initialThreadAddress: String?
    let onClose: () -> Void

    @State private var navPath: [String] = []
    @State private var didOpenInitial = false
    @State private var pendingCallAddress: String? = nil

    private var lockedThreads: [SmsThread] {
        var latestByKey: [String: SmsMessageEntry] = [:]
        for msg in client.smsMessages {
            let key = ActorClient.threadMatchKey(msg.address)
            guard client.isThreadKeyLocked(key) else { continue }
            if let existing = latestByKey[key] {
                if msg.timestamp >= existing.timestamp {
                    latestByKey[key] = msg
                }
            } else {
                latestByKey[key] = msg
            }
        }
        return latestByKey
            .sorted { a, b in
                let pinnedA = client.isThreadPinned(address: a.value.address)
                let pinnedB = client.isThreadPinned(address: b.value.address)
                if pinnedA != pinnedB {
                    return pinnedA
                }
                return a.value.timestamp > b.value.timestamp
            }
            .map { SmsThread(id: $0.key, address: $0.value.address, latest: $0.value) }
    }

    var body: some View {
        ZStack {
            if client.isLockedChatsUnlocked {
                NavigationStack(path: $navPath) {
                    List {
                        if lockedThreads.isEmpty {
                            VStack(spacing: 10) {
                                Image(systemName: "lock.open.fill")
                                    .font(.largeTitle)
                                    .foregroundColor(.secondary)
                                Text("No Locked Chats")
                                    .font(.headline)
                                Text("Touch and hold any message thread in Messages and tap Lock to keep it private here.")
                                    .font(.caption)
                                    .foregroundColor(.secondary)
                                    .multilineTextAlignment(.center)
                            }
                            .frame(maxWidth: .infinity)
                            .padding(.vertical, 48)
                            .listRowSeparator(.hidden)
                        } else {
                            ForEach(lockedThreads) { thread in
                                let isPinned = client.isThreadPinned(address: thread.address)
                                let isUnread = client.isThreadUnread(address: thread.address)
                                let isBlocked = client.isBlocked(thread.address)
                                let canCall = isDialableAddress(thread.address) && client.canPlaceCalls
                                NavigationLink(value: thread.address) {
                                    SmsThreadRowContent(
                                        client: client,
                                        thread: thread,
                                        isPinned: isPinned,
                                        isUnread: isUnread,
                                        isLocked: true
                                    )
                                }
                                .listRowInsets(EdgeInsets(top: 10, leading: 16, bottom: 10, trailing: 16))
                                .listRowBackground(isUnread ? client.appAccentTheme.color.opacity(0.09) : Color.clear)
                                .contextMenu {
                                    Button {
                                        client.toggleLockThread(address: thread.address)
                                        if client.lockedThreadKeys.isEmpty {
                                            onClose()
                                        }
                                    } label: {
                                        Label("Unlock Chat", systemImage: "lock.open")
                                    }
                                    Button {
                                        if isUnread {
                                            client.markThreadRead(address: thread.address)
                                        } else {
                                            client.markThreadUnread(address: thread.address)
                                        }
                                    } label: {
                                        Label(isUnread ? "Mark as Read" : "Mark as Unread", systemImage: isUnread ? "envelope.open" : "envelope.badge")
                                    }
                                    Button {
                                        client.togglePinThread(address: thread.address)
                                    } label: {
                                        Label(isPinned ? "Unpin Chat" : "Pin Chat", systemImage: isPinned ? "pin.slash" : "pin")
                                    }
                                    if canCall {
                                        Button {
                                            pendingCallAddress = thread.address
                                        } label: {
                                            Label("Call", systemImage: "phone")
                                        }
                                    }
                                    Divider()
                                    Button(role: isBlocked ? nil : .destructive) {
                                        if isBlocked {
                                            client.unblockNumber(thread.address)
                                        } else {
                                            client.blockNumber(thread.address)
                                        }
                                    } label: {
                                        Label(isBlocked ? "Unblock Sender" : "Block Sender", systemImage: isBlocked ? "checkmark.shield" : "hand.raised")
                                    }
                                }
                            }
                        }
                    }
                    .listStyle(.plain)
                    .navigationTitle("Locked Chats")
                    .navigationDestination(for: String.self) { address in
                        IosSmsThreadView(client: client, address: address, insideLockedFolder: true)
                    }
                    .toolbar {
                        ToolbarItem(placement: .navigationBarLeading) {
                            Button {
                                onClose()
                            } label: {
                                HStack(spacing: 4) {
                                    Image(systemName: "lock.fill")
                                        .font(.caption.bold())
                                    Text("Lock & Close")
                                }
                            }
                        }
                    }
                    .onAppear {
                        if !didOpenInitial, let target = initialThreadAddress, !target.isEmpty, client.isThreadLocked(address: target) {
                            didOpenInitial = true
                            navPath = [target]
                        }
                    }
                    .alert(
                        "Call \(pendingCallAddress.map { client.contactName(for: $0) ?? $0 } ?? "")?",
                        isPresented: Binding(
                            get: { pendingCallAddress != nil },
                            set: { if !$0 { pendingCallAddress = nil } }
                        )
                    ) {
                        Button("Cancel", role: .cancel) { pendingCallAddress = nil }
                        Button("Call") {
                            if let target = pendingCallAddress {
                                pendingCallAddress = nil
                                client.placeCall(target)
                            }
                        }
                    } message: {
                        if let addr = pendingCallAddress, let name = client.contactName(for: addr), !name.isEmpty {
                            Text(addr)
                        } else {
                            Text("Place a call using your Actual phone?")
                        }
                    }
                }
            } else {
                // Privacy shield prevents app-switcher snapshots from revealing locked conversations
                VStack(spacing: 14) {
                    Image(systemName: "lock.fill")
                        .font(.system(size: 40, weight: .semibold))
                        .foregroundColor(client.appAccentTheme.deepColor)
                    Text("Locked Chats")
                        .font(.title3.bold())
                }
                .frame(maxWidth: .infinity, maxHeight: .infinity)
                .background(Color(.systemBackground).ignoresSafeArea())
            }
        }
    }
}

private enum SmsDateFormatterHelper {
    private static let timeFormatter: DateFormatter = {
        let f = DateFormatter()
        f.locale = Locale(identifier: "en_US_POSIX")
        f.dateFormat = "h:mm a"
        return f
    }()

    private static let dayMonthFormatter: DateFormatter = {
        let f = DateFormatter()
        f.locale = Locale(identifier: "en_US_POSIX")
        f.dateFormat = "d/MM"
        return f
    }()

    private static let dayMonthYearFormatter: DateFormatter = {
        let f = DateFormatter()
        f.locale = Locale(identifier: "en_US_POSIX")
        f.dateFormat = "d/MM/yy"
        return f
    }()

    private static let weekdayFormatter: DateFormatter = {
        let f = DateFormatter()
        f.dateFormat = "EEEE"
        return f
    }()

    static func date(from timestamp: Int64) -> Date {
        let seconds = abs(timestamp) > 10_000_000_000 ? Double(timestamp) / 1000.0 : Double(timestamp)
        return Date(timeIntervalSince1970: seconds)
    }

    static func separatorTitle(for timestamp: Int64, now: Date = Date()) -> String {
        let msgDate = date(from: timestamp)
        let cal = Calendar.current
        if cal.isDate(msgDate, inSameDayAs: now) {
            return "Today"
        }
        if let yesterday = cal.date(byAdding: .day, value: -1, to: now),
           cal.isDate(msgDate, inSameDayAs: yesterday) {
            return "Yesterday"
        }
        if let weekAgo = cal.date(byAdding: .day, value: -6, to: cal.startOfDay(for: now)),
           msgDate >= weekAgo {
            return weekdayFormatter.string(from: msgDate)
        }
        if cal.component(.year, from: msgDate) == cal.component(.year, from: now) {
            return dayMonthFormatter.string(from: msgDate)
        }
        return dayMonthYearFormatter.string(from: msgDate)
    }

    static func messageTimestamp(for timestamp: Int64, now: Date = Date()) -> String {
        let msgDate = date(from: timestamp)
        let cal = Calendar.current
        let timeStr = timeFormatter.string(from: msgDate)
        if cal.isDate(msgDate, inSameDayAs: now) {
            return timeStr
        }
        if cal.component(.year, from: msgDate) == cal.component(.year, from: now) {
            return "\(dayMonthFormatter.string(from: msgDate)) · \(timeStr)"
        }
        return "\(dayMonthYearFormatter.string(from: msgDate)) · \(timeStr)"
    }
}

private struct WhatsAppSmsBubbleContent: View {
    let bodyText: String
    let parsedReply: ParsedQuotedSms?
    let quoteSenderLabel: String?
    let isIncoming: Bool
    let isFailed: Bool
    let accentColor: Color
    let deepAccentColor: Color
    let searchQuery: String
    let isActiveSearchMatch: Bool
    let onTapQuote: (() -> Void)?

    private func highlightedText(_ source: String) -> Text {
        let trimmed = searchQuery.trimmingCharacters(in: .whitespacesAndNewlines)
        guard !trimmed.isEmpty else {
            return Text(source)
        }
        var attributed = AttributedString(source)
        var searchStart = source.startIndex
        while searchStart < source.endIndex,
              let stringRange = source.range(of: trimmed, options: [.caseInsensitive, .diacriticInsensitive], range: searchStart..<source.endIndex) {
            if let attrRange = Range(stringRange, in: attributed) {
                attributed[attrRange].backgroundColor = isActiveSearchMatch
                    ? Color.yellow.opacity(0.95)
                    : Color.yellow.opacity(0.45)
                attributed[attrRange].foregroundColor = .black
            }
            searchStart = stringRange.upperBound
        }
        return Text(attributed)
    }

    var body: some View {
        VStack(alignment: .leading, spacing: 6) {
            if let parsedReply {
                Button {
                    onTapQuote?()
                } label: {
                    HStack(spacing: 0) {
                        RoundedRectangle(cornerRadius: 2)
                            .fill(isIncoming ? deepAccentColor : Color.white.opacity(0.92))
                            .frame(width: 3.5)
                        VStack(alignment: .leading, spacing: 2) {
                            if let quoteSenderLabel, !quoteSenderLabel.isEmpty {
                                Text(quoteSenderLabel)
                                    .font(.caption.weight(.bold))
                                    .foregroundColor(isIncoming ? deepAccentColor : Color.white)
                                    .lineLimit(1)
                                    .truncationMode(.tail)
                            }
                            Text(parsedReply.quote)
                                .font(.caption)
                                .foregroundColor(isIncoming ? .secondary : Color.white.opacity(0.9))
                                .lineLimit(3)
                                .truncationMode(.tail)
                                .multilineTextAlignment(.leading)
                        }
                        .padding(.vertical, 6)
                        .padding(.leading, 8)
                        .padding(.trailing, 10)
                        Spacer(minLength: 0)
                    }
                    .frame(maxWidth: .infinity, alignment: .leading)
                    .fixedSize(horizontal: false, vertical: true)
                    .background(isIncoming ? Color.primary.opacity(0.06) : Color.black.opacity(0.18))
                    .clipShape(RoundedRectangle(cornerRadius: 10, style: .continuous))
                }
                .buttonStyle(.plain)
                .disabled(onTapQuote == nil)

                highlightedText(parsedReply.reply)
                    .font(.body)
                    .foregroundColor(isIncoming ? .primary : .white)
                    .fixedSize(horizontal: false, vertical: true)
                    .padding(.horizontal, 4)
                    .padding(.bottom, 2)
            } else {
                highlightedText(bodyText)
                    .font(.body)
                    .foregroundColor(isIncoming ? .primary : .white)
                    .fixedSize(horizontal: false, vertical: true)
            }
        }
        .padding(.horizontal, parsedReply != nil ? 7 : 14)
        .padding(.vertical, parsedReply != nil ? 7 : 9)
        .frame(maxWidth: 280, alignment: .leading)
        .fixedSize(horizontal: false, vertical: true)
        .background(
            isIncoming
                ? Color(.secondarySystemBackground)
                : (isFailed ? Color.red : accentColor)
        )
        .clipShape(RoundedRectangle(cornerRadius: 18, style: .continuous))
    }
}

struct IosSmsThreadView: View {
    @Environment(\.dismiss) private var dismiss
    @ObservedObject var client: ActorClient
    let address: String
    var insideLockedFolder: Bool = false
    @State private var draft = ""
    @State private var recipientInput = ""
    @State private var resolvedAddress: String? = nil
    @State private var messageSimSlot: Int = 0
    @State private var didInitSim: Bool = false
    @State private var copiedMsgId: String? = nil
    @State private var replyingTo: SmsMessageEntry? = nil
    @State private var highlightedMsgId: String? = nil
    @State private var showEmojiTray: Bool = false
    @State private var showInChatSearch: Bool = false
    @State private var inChatSearchText: String = ""
    @State private var currentSearchMatchIndex: Int = 0
    @State private var pendingScrollTargetId: String? = nil
    @State private var pendingScrollAnchor: UnitPoint = .top
    @State private var showCallConfirm: Bool = false
    @StateObject private var keyboardObserver = KeyboardHeightObserver()
    @FocusState private var composerFocused: Bool
    @FocusState private var inChatSearchFocused: Bool

    private var isNewCompose: Bool {
        address == "__NEW__" && resolvedAddress == nil
    }

    private var activeAddress: String {
        if let resolvedAddress, !resolvedAddress.isEmpty { return resolvedAddress }
        return address == "__NEW__" ? recipientInput : address
    }

    private var isDialable: Bool {
        isDialableAddress(activeAddress)
    }

    private var callDisplayName: String {
        if let name = client.contactName(for: activeAddress), !name.isEmpty {
            return name
        }
        return activeAddress
    }

    private var threadMessages: [SmsMessageEntry] {
        if isNewCompose { return [] }
        let key = ActorClient.threadMatchKey(activeAddress)
        if let cached = client.threadsByKey[key] {
            return cached
        }
        return client.smsMessages
            .filter { ActorClient.threadMatchKey($0.address) == key }
            .sorted(by: ActorClient.smsOrderLess)
    }

    private var searchMatchIds: [String] {
        let trimmed = inChatSearchText.trimmingCharacters(in: .whitespacesAndNewlines)
        guard showInChatSearch, !trimmed.isEmpty else { return [] }
        return threadMessages.compactMap { msg in
            let parsed = client.parsedQuotesById[msg.id]
            let target = parsed?.reply ?? msg.body
            if target.localizedCaseInsensitiveContains(trimmed) || msg.body.localizedCaseInsensitiveContains(trimmed) {
                return msg.id
            }
            return nil
        }
    }

    private var activeSearchMatchId: String? {
        let matches = searchMatchIds
        guard !matches.isEmpty else { return nil }
        let clamped = max(0, min(currentSearchMatchIndex, matches.count - 1))
        return matches[clamped]
    }

    private var recipientSuggestions: [ContactEntry] {
        let q = recipientInput.trimmingCharacters(in: .whitespacesAndNewlines)
        let pool = client.contacts
        if q.isEmpty { return Array(pool.prefix(12)) }
        return pool.filter {
            $0.name.localizedCaseInsensitiveContains(q) || $0.phone.localizedCaseInsensitiveContains(q)
        }.prefix(12).map { $0 }
    }

    var body: some View {
        VStack(spacing: 0) {
            if isNewCompose {
                HStack(spacing: 8) {
                    Text("To:")
                        .font(.subheadline.weight(.semibold))
                        .foregroundColor(.secondary)
                    TextField("Name or phone number", text: $recipientInput)
                        .textInputAutocapitalization(.never)
                        .autocorrectionDisabled(true)
                }
                .padding(.horizontal, 14)
                .padding(.vertical, 10)
                .background(Color(.secondarySystemBackground))
                Divider()
            }

            ScrollViewReader { proxy in
                VStack(spacing: 0) {
                    if !isNewCompose && showInChatSearch {
                        let matches = searchMatchIds
                        let hasQuery = !inChatSearchText.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty
                        HStack(spacing: 8) {
                            HStack(spacing: 6) {
                                Image(systemName: "magnifyingglass")
                                    .font(.caption.weight(.semibold))
                                    .foregroundColor(.secondary)
                                TextField("Search messages", text: $inChatSearchText)
                                    .font(.subheadline)
                                    .textInputAutocapitalization(.never)
                                    .autocorrectionDisabled(true)
                                    .focused($inChatSearchFocused)
                                    .submitLabel(.search)
                                    .onSubmit {
                                        if !matches.isEmpty {
                                            pendingScrollAnchor = .center
                                            pendingScrollTargetId = matches[max(0, min(currentSearchMatchIndex, matches.count - 1))]
                                        }
                                    }
                                if hasQuery {
                                    Text(matches.isEmpty ? "0" : "\(currentSearchMatchIndex + 1)/\(matches.count)")
                                        .font(.caption2.monospacedDigit().weight(.semibold))
                                        .foregroundColor(matches.isEmpty ? .red : .secondary)
                                    Button {
                                        inChatSearchText = ""
                                        currentSearchMatchIndex = 0
                                    } label: {
                                        Image(systemName: "xmark.circle.fill")
                                            .font(.caption)
                                            .foregroundColor(.secondary)
                                    }
                                    .buttonStyle(.plain)
                                }
                            }
                            .padding(.horizontal, 10)
                            .padding(.vertical, 7)
                            .background(Color(.tertiarySystemBackground))
                            .cornerRadius(10)

                            Button {
                                guard !matches.isEmpty else { return }
                                CallHaptics.controlTap()
                                currentSearchMatchIndex = (currentSearchMatchIndex - 1 + matches.count) % matches.count
                                pendingScrollAnchor = .center
                                pendingScrollTargetId = matches[currentSearchMatchIndex]
                            } label: {
                                Image(systemName: "chevron.up")
                                    .font(.subheadline.weight(.semibold))
                                    .frame(width: 28, height: 30)
                                    .contentShape(Rectangle())
                            }
                            .disabled(matches.isEmpty)

                            Button {
                                guard !matches.isEmpty else { return }
                                CallHaptics.controlTap()
                                currentSearchMatchIndex = (currentSearchMatchIndex + 1) % matches.count
                                pendingScrollAnchor = .center
                                pendingScrollTargetId = matches[currentSearchMatchIndex]
                            } label: {
                                Image(systemName: "chevron.down")
                                    .font(.subheadline.weight(.semibold))
                                    .frame(width: 28, height: 30)
                                    .contentShape(Rectangle())
                            }
                            .disabled(matches.isEmpty)

                            Button("Done") {
                                withAnimation(.easeOut(duration: 0.18)) {
                                    showInChatSearch = false
                                }
                                inChatSearchText = ""
                                currentSearchMatchIndex = 0
                                inChatSearchFocused = false
                            }
                            .font(.subheadline.weight(.medium))
                        }
                        .padding(.horizontal, 12)
                        .padding(.vertical, 8)
                        .background(Color(.secondarySystemBackground))
                        Divider()
                    }

                    if !isNewCompose,
                       let pinnedId = client.pinnedMessageId(for: activeAddress),
                       let pinnedMsg = threadMessages.first(where: { $0.id == pinnedId }) {
                        HStack(spacing: 10) {
                            Image(systemName: "pin.fill")
                                .font(.caption.bold())
                                .foregroundColor(client.appAccentTheme.deepColor)
                            VStack(alignment: .leading, spacing: 1) {
                                Text("Pinned Message")
                                    .font(.caption2.bold())
                                    .foregroundColor(client.appAccentTheme.deepColor)
                                Text(client.cachedPlainPreview(for: pinnedMsg))
                                    .font(.caption)
                                    .foregroundColor(.primary)
                                    .lineLimit(1)
                            }
                            .frame(maxWidth: .infinity, alignment: .leading)
                            .contentShape(Rectangle())
                            .onTapGesture {
                                withAnimation(.easeOut(duration: 0.25)) {
                                    proxy.scrollTo(pinnedId, anchor: .center)
                                }
                            }
                            Button {
                                client.togglePinMessage(id: pinnedId, address: activeAddress)
                            } label: {
                                Image(systemName: "xmark")
                                    .font(.caption.bold())
                                    .foregroundColor(.secondary)
                                    .padding(6)
                            }
                            .accessibilityLabel("Unpin message")
                        }
                        .padding(.horizontal, 14)
                        .padding(.vertical, 8)
                        .background(client.appAccentTheme.color.opacity(0.10))
                        Divider()
                    }

                    ScrollView {
                    LazyVStack(spacing: 8) {
                        if isNewCompose && !recipientSuggestions.isEmpty && recipientInput.trimmingCharacters(in: .whitespaces).count < 11 {
                            ForEach(recipientSuggestions) { entry in
                                Button {
                                    recipientInput = entry.phone
                                    resolvedAddress = entry.phone
                                } label: {
                                    HStack {
                                        VStack(alignment: .leading, spacing: 2) {
                                            Text(entry.name)
                                                .font(.subheadline.weight(.medium))
                                                .foregroundColor(.primary)
                                            Text(entry.phone)
                                                .font(.caption)
                                                .foregroundColor(.secondary)
                                        }
                                        Spacer()
                                    }
                                    .padding(.vertical, 6)
                                }
                                .buttonStyle(.plain)
                                Divider()
                            }
                        }

                        ForEach(Array(threadMessages.enumerated()), id: \.element.id) { index, msg in
                            let isFailed = msg.status == "failed"
                            let isSending = msg.status == "sending"
                            let isDelivered = msg.status == "delivered"
                            let otpCode = msg.direction != "out" ? OtpExtractor.extractCode(from: msg.body, sender: msg.address) : nil
                            let isIncoming = msg.direction != "out"
                            let isMsgPinned = !isNewCompose && client.pinnedMessageId(for: activeAddress) == msg.id
                            let msgDate = SmsDateFormatterHelper.date(from: msg.timestamp)
                            let prevDate = index > 0 ? SmsDateFormatterHelper.date(from: threadMessages[index - 1].timestamp) : nil
                            let showDayHeader = prevDate.map { !Calendar.current.isDate(msgDate, inSameDayAs: $0) } ?? true
                            let timeLabel = SmsDateFormatterHelper.messageTimestamp(for: msg.timestamp)

                            if showDayHeader {
                                HStack {
                                    Spacer(minLength: 0)
                                    Text(SmsDateFormatterHelper.separatorTitle(for: msg.timestamp))
                                        .font(.caption.weight(.semibold))
                                        .foregroundColor(.secondary)
                                        .padding(.vertical, 6)
                                    Spacer(minLength: 0)
                                }
                            }

                            SwipeToReplySmsRow(
                                enabled: true,
                                onSwipeReply: {
                                    withAnimation(.easeOut(duration: 0.18)) {
                                        replyingTo = msg
                                    }
                                    if !showEmojiTray {
                                        composerFocused = true
                                    }
                                }
                            ) {
                                HStack {
                                    if !isIncoming { Spacer(minLength: 48) }
                                    VStack(alignment: isIncoming ? .leading : .trailing, spacing: 4) {
                                        let parsedReply = client.parsedQuotesById[msg.id]
                                        let quotedOrigin = client.quotedOriginById[msg.id]
                                        let quoteSenderLabel: String? = parsedReply.map { _ in
                                            guard let origin = quotedOrigin else { return "Quoted message" }
                                            return origin.direction == "out"
                                                ? "You"
                                                : (client.contactName(for: activeAddress) ?? activeAddress)
                                        }
                                        let activeMatchId = activeSearchMatchId
                                        WhatsAppSmsBubbleContent(
                                            bodyText: msg.body,
                                            parsedReply: parsedReply,
                                            quoteSenderLabel: quoteSenderLabel,
                                            isIncoming: isIncoming,
                                            isFailed: isFailed,
                                            accentColor: client.appAccentTheme.color,
                                            deepAccentColor: client.appAccentTheme.deepColor,
                                            searchQuery: showInChatSearch ? inChatSearchText : "",
                                            isActiveSearchMatch: activeMatchId == msg.id,
                                            onTapQuote: quotedOrigin.map { origin in
                                                {
                                                    CallHaptics.controlTap()
                                                    withAnimation(.easeOut(duration: 0.25)) {
                                                        proxy.scrollTo(origin.id, anchor: .center)
                                                        highlightedMsgId = origin.id
                                                    }
                                                    DispatchQueue.main.asyncAfter(deadline: .now() + 1.2) {
                                                        if highlightedMsgId == origin.id {
                                                            withAnimation(.easeOut(duration: 0.25)) {
                                                                highlightedMsgId = nil
                                                            }
                                                        }
                                                    }
                                                }
                                            }
                                        )
                                            .contextMenu {
                                                Button {
                                                    CallHaptics.controlTap()
                                                    withAnimation(.easeOut(duration: 0.18)) {
                                                        replyingTo = msg
                                                    }
                                                    if !showEmojiTray {
                                                        composerFocused = true
                                                    }
                                                } label: {
                                                    Label("Reply", systemImage: "arrowshape.turn.up.left")
                                                }
                                                if !isNewCompose {
                                                    Button {
                                                        client.togglePinMessage(id: msg.id, address: activeAddress)
                                                    } label: {
                                                        Label(isMsgPinned ? "Unpin Message" : "Pin Message", systemImage: isMsgPinned ? "pin.slash" : "pin")
                                                    }
                                                }
                                                Button(role: .destructive) {
                                                    client.deleteSms(msg)
                                                } label: {
                                                    Label("Delete Message", systemImage: "trash")
                                                }
                                            }

                                        if let code = otpCode {
                                            Button {
                                                client.copyOtp(code)
                                                copiedMsgId = msg.id
                                                DispatchQueue.main.asyncAfter(deadline: .now() + 2.0) {
                                                    if copiedMsgId == msg.id { copiedMsgId = nil }
                                                }
                                            } label: {
                                                HStack(spacing: 5) {
                                                    Image(systemName: copiedMsgId == msg.id ? "checkmark.circle.fill" : "doc.on.doc")
                                                        .font(.caption2.bold())
                                                    Text(copiedMsgId == msg.id ? "Copied \(code)" : "Copy Code: \(code)")
                                                        .font(.caption.monospacedDigit().weight(.semibold))
                                                }
                                                .foregroundColor(client.appAccentTheme.deepColor)
                                                .padding(.horizontal, 10)
                                                .padding(.vertical, 5)
                                                .background(client.appAccentTheme.color.opacity(0.14))
                                                .cornerRadius(12)
                                            }
                                            .buttonStyle(.plain)
                                        }

                                        HStack(spacing: 5) {
                                            if isMsgPinned {
                                                Image(systemName: "pin.fill")
                                                    .font(.system(size: 10, weight: .semibold))
                                                    .foregroundColor(client.appAccentTheme.deepColor)
                                            }
                                            if isFailed {
                                                Text("\(msg.error ?? "Not Delivered") · \(timeLabel)")
                                                    .font(.caption2.monospacedDigit())
                                                    .foregroundColor(.red)
                                                Button("Retry") {
                                                    client.retrySms(msg)
                                                }
                                                .font(.caption2.bold())
                                                .foregroundColor(.red)
                                            } else {
                                                let label = isIncoming
                                                    ? "Received"
                                                    : (isSending ? "Sending..." : (isDelivered ? "Delivered ✓✓" : "Sent ✓"))
                                                Text("\(label) · \(timeLabel) · SIM \(msg.simSlot + 1)")
                                                    .font(.caption2.monospacedDigit())
                                                    .foregroundColor(isDelivered ? client.appAccentTheme.deepColor : .secondary)
                                            }
                                        }
                                    }
                                    if isIncoming { Spacer(minLength: 48) }
                                }
                                .padding(.vertical, 3)
                                .padding(.horizontal, 6)
                                .background(
                                    RoundedRectangle(cornerRadius: 14, style: .continuous)
                                        .fill(client.appAccentTheme.color.opacity(highlightedMsgId == msg.id ? 0.22 : 0))
                                )
                                .animation(.easeOut(duration: 0.35), value: highlightedMsgId == msg.id)
                            }
                            .id(msg.id)
                        }
                    }
                    .padding(14)
                    .background(DisableScrollToTop())
                }
                .onAppear {
                    NotoEmojiStore.shared.prepareIfNeeded()
                    if !didInitSim {
                        messageSimSlot = client.selectedSimSlot
                        didInitSim = true
                    }
                    if !isNewCompose {
                        client.activeThreadKey = ActorClient.threadMatchKey(activeAddress)
                        client.markThreadRead(address: activeAddress)
                    }
                    if let last = threadMessages.last {
                        DispatchQueue.main.async {
                            proxy.scrollTo(last.id, anchor: .bottom)
                        }
                    }
                }
                .onDisappear {
                    replyingTo = nil
                    showEmojiTray = false
                    showInChatSearch = false
                    inChatSearchText = ""
                    currentSearchMatchIndex = 0
                    inChatSearchFocused = false
                    showCallConfirm = false
                    let resolved = ActorClient.threadMatchKey(activeAddress)
                    if client.activeThreadKey == resolved {
                        client.activeThreadKey = nil
                    }
                }
                .onChange(of: threadMessages.count) { _ in
                    if !isNewCompose && client.activeThreadKey == ActorClient.threadMatchKey(activeAddress) {
                        client.markThreadRead(address: activeAddress)
                    }
                    if let last = threadMessages.last {
                        withAnimation(.easeOut(duration: 0.2)) {
                            proxy.scrollTo(last.id, anchor: .bottom)
                        }
                    }
                }
                .onChange(of: showEmojiTray) { opened in
                    if opened, let last = threadMessages.last {
                        DispatchQueue.main.asyncAfter(deadline: .now() + 0.05) {
                            withAnimation(.easeOut(duration: 0.2)) {
                                proxy.scrollTo(last.id, anchor: .bottom)
                            }
                        }
                    }
                }
                .onChange(of: composerFocused) { focused in
                    if focused && showEmojiTray {
                        showEmojiTray = false
                    }
                }
                .onChange(of: pendingScrollTargetId) { targetId in
                    guard let targetId else { return }
                    pendingScrollTargetId = nil
                    withAnimation(.easeOut(duration: 0.28)) {
                        proxy.scrollTo(targetId, anchor: pendingScrollAnchor)
                        highlightedMsgId = targetId
                    }
                    DispatchQueue.main.asyncAfter(deadline: .now() + 1.2) {
                        if highlightedMsgId == targetId {
                            withAnimation(.easeOut(duration: 0.25)) {
                                highlightedMsgId = nil
                            }
                        }
                    }
                }
                .onChange(of: inChatSearchText) { _ in
                    let matches = searchMatchIds
                    if let lastIndex = matches.indices.last {
                        currentSearchMatchIndex = lastIndex
                        withAnimation(.easeOut(duration: 0.22)) {
                            proxy.scrollTo(matches[lastIndex], anchor: .center)
                        }
                    } else {
                        currentSearchMatchIndex = 0
                    }
                }
                }
            }

            Divider()

            if let replyMsg = replyingTo {
                HStack(spacing: 10) {
                    RoundedRectangle(cornerRadius: 2)
                        .fill(Color(red: 0.20, green: 0.78, blue: 0.35))
                        .frame(width: 4, height: 38)

                    VStack(alignment: .leading, spacing: 2) {
                        Text(replyMsg.direction == "out" ? "You" : (client.contactName(for: replyMsg.address) ?? replyMsg.address))
                            .font(.caption.bold())
                            .foregroundColor(Color(red: 0.08, green: 0.50, blue: 0.24))
                            .lineLimit(1)
                        Text(client.cachedPlainPreview(for: replyMsg))
                            .font(.caption)
                            .foregroundColor(.secondary)
                            .lineLimit(2)
                    }
                    .frame(maxWidth: .infinity, alignment: .leading)

                    Button {
                        CallHaptics.controlTap()
                        withAnimation(.easeOut(duration: 0.16)) {
                            replyingTo = nil
                        }
                    } label: {
                        Image(systemName: "xmark.circle.fill")
                            .font(.system(size: 20))
                            .foregroundColor(Color(.systemGray3))
                    }
                    .buttonStyle(.plain)
                    .accessibilityLabel("Cancel reply")
                }
                .padding(.horizontal, 12)
                .padding(.vertical, 8)
                .background(Color(.secondarySystemBackground))
                .cornerRadius(12)
                .padding(.horizontal, 12)
                .padding(.top, 8)
                .padding(.bottom, 2)
                .transition(.move(edge: .bottom).combined(with: .opacity))
            }

            HStack(spacing: 8) {
                HStack(spacing: 6) {
                    Button {
                        CallHaptics.controlTap()
                        if showEmojiTray {
                            showEmojiTray = false
                            composerFocused = true
                        } else {
                            composerFocused = false
                            showEmojiTray = true
                        }
                    } label: {
                        Image(systemName: showEmojiTray ? "keyboard" : "face.smiling")
                            .font(.system(size: 21, weight: .regular))
                            .foregroundColor(showEmojiTray ? Color(red: 0.08, green: 0.50, blue: 0.24) : .secondary)
                            .frame(width: 28, height: 28)
                    }
                    .buttonStyle(.plain)
                    .accessibilityLabel(showEmojiTray ? "Show keyboard" : "Show emojis")

                    TextField("Message", text: $draft, axis: .vertical)
                        .lineLimit(1...5)
                        .focused($composerFocused)
                        .simultaneousGesture(
                            TapGesture().onEnded {
                                if showEmojiTray {
                                    showEmojiTray = false
                                    composerFocused = true
                                }
                            }
                        )

                    // In-chat SIM selector inside the right side of the text box before Send
                    Menu {
                        ForEach(client.simSlots) { sim in
                            Button {
                                messageSimSlot = sim.slotIndex
                            } label: {
                                Label("\(sim.label) · \(sim.carrier)", systemImage: messageSimSlot == sim.slotIndex ? "checkmark" : "simcard")
                            }
                        }
                    } label: {
                        HStack(spacing: 3) {
                            Image(systemName: "simcard.fill")
                                .font(.system(size: 12, weight: .semibold))
                            Text("SIM \(messageSimSlot + 1)")
                                .font(.caption2.bold())
                        }
                        .foregroundColor(Color(red: 0.08, green: 0.50, blue: 0.24))
                        .padding(.horizontal, 8)
                        .frame(height: 28)
                        .background(Color(red: 0.20, green: 0.78, blue: 0.35).opacity(0.16))
                        .clipShape(Capsule())
                    }
                    .accessibilityLabel("Select SIM card for message")
                }
                .padding(.leading, 10)
                .padding(.trailing, 8)
                .padding(.vertical, 7)
                .background(Color(.secondarySystemBackground))
                .cornerRadius(20)

                Button {
                    let cleaned = EmergencyGuard.sanitizeSmsRecipient(activeAddress)
                    let trimmedDraft = draft.trimmingCharacters(in: .whitespacesAndNewlines)
                    guard !cleaned.isEmpty, !trimmedDraft.isEmpty else { return }
                    let body: String
                    if let replyMsg = replyingTo {
                        body = SmsReplyFormatter.formatQuotedSmsBody(
                            quotedText: replyMsg.body,
                            replyText: trimmedDraft
                        )
                    } else {
                        body = draft
                    }
                    draft = ""
                    replyingTo = nil
                    if resolvedAddress == nil && address == "__NEW__" {
                        resolvedAddress = cleaned
                    }
                    client.sendSms(to: cleaned, body: body, simSlot: messageSimSlot)
                } label: {
                    Image(systemName: "arrow.up.circle.fill")
                        .font(.system(size: 32))
                        .foregroundColor(Color(red: 0.20, green: 0.78, blue: 0.35))
                }
                .disabled(EmergencyGuard.sanitizeSmsRecipient(activeAddress).isEmpty || draft.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty)
            }
            .padding(.horizontal, 12)
            .padding(.vertical, 8)
            .background(Color(.systemBackground))

            if showEmojiTray {
                WhatsAppAndroidEmojiTray(
                    trayHeight: keyboardObserver.trayContentHeight,
                    onInsertEmoji: { emoji in
                        draft.append(emoji)
                    },
                    onBackspace: {
                        if !draft.isEmpty {
                            draft.removeLast()
                        }
                    }
                )
            }
        }
        .navigationTitle(isNewCompose ? "New Message" : (client.contactName(for: activeAddress) ?? activeAddress))
        .navigationBarTitleDisplayMode(.inline)
        .navigationBarBackButtonHidden(true)
        .background(DisableInteractivePopGesture())
        .toolbar {
            ToolbarItem(placement: .navigationBarLeading) {
                Button {
                    dismiss()
                } label: {
                    HStack(spacing: 4) {
                        Image(systemName: "chevron.left")
                            .font(.body.weight(.semibold))
                        Text("Messages")
                    }
                }
            }
            if !isNewCompose {
                ToolbarItemGroup(placement: .navigationBarTrailing) {
                    if isDialable {
                        Button {
                            CallHaptics.controlTap()
                            showCallConfirm = true
                        } label: {
                            Image(systemName: "phone.fill")
                                .font(.system(size: 16, weight: .semibold))
                                .frame(width: 30, height: 34)
                                .contentShape(Rectangle())
                        }
                        .disabled(!client.canPlaceCalls)
                        .accessibilityLabel("Call \(callDisplayName)")
                    }
                    Button {
                        CallHaptics.controlTap()
                        withAnimation(.easeOut(duration: 0.18)) {
                            showInChatSearch.toggle()
                        }
                        if showInChatSearch {
                            composerFocused = false
                            showEmojiTray = false
                            DispatchQueue.main.asyncAfter(deadline: .now() + 0.08) {
                                inChatSearchFocused = true
                            }
                        } else {
                            inChatSearchText = ""
                            currentSearchMatchIndex = 0
                            inChatSearchFocused = false
                        }
                    } label: {
                        Image(systemName: showInChatSearch ? "magnifyingglass.circle.fill" : "magnifyingglass")
                            .font(.system(size: 16, weight: .semibold))
                            .frame(width: 30, height: 34)
                            .contentShape(Rectangle())
                    }
                    .accessibilityLabel("Search in chat")
                    Menu {
                        if let first = threadMessages.first {
                            Button {
                                CallHaptics.controlTap()
                                pendingScrollAnchor = .top
                                pendingScrollTargetId = first.id
                            } label: {
                                Label("Go to First Message", systemImage: "arrow.up.to.line")
                            }
                            Divider()
                        }
                        let pinned = client.isThreadPinned(address: activeAddress)
                        let locked = client.isThreadLocked(address: activeAddress)
                        Button {
                            client.togglePinThread(address: activeAddress)
                        } label: {
                            Label(pinned ? "Unpin Chat" : "Pin Chat", systemImage: pinned ? "pin.slash" : "pin")
                        }
                        Button {
                            let nowLocked = client.toggleLockThread(address: activeAddress)
                            if nowLocked && !insideLockedFolder {
                                dismiss()
                            } else if !nowLocked && insideLockedFolder {
                                dismiss()
                            }
                        } label: {
                            Label(locked ? "Unlock Chat" : "Lock Chat", systemImage: locked ? "lock.open" : "lock")
                        }
                        let blocked = client.isBlocked(activeAddress)
                        Button(role: blocked ? nil : .destructive) {
                            if blocked {
                                client.unblockNumber(activeAddress)
                            } else {
                                client.blockNumber(activeAddress)
                            }
                        } label: {
                            Label(blocked ? "Unblock Sender" : "Block Spam Sender", systemImage: blocked ? "checkmark.shield" : "hand.raised.fill")
                        }
                    } label: {
                        Image(systemName: "ellipsis.circle")
                            .font(.system(size: 17, weight: .semibold))
                            .frame(width: 30, height: 34)
                            .contentShape(Rectangle())
                    }
                    .accessibilityLabel("Chat options")
                }
            }
        }
        .alert("Call \(callDisplayName)?", isPresented: $showCallConfirm) {
            Button("Cancel", role: .cancel) {}
            Button("Call") {
                client.placeCall(activeAddress)
            }
        } message: {
            if let name = client.contactName(for: activeAddress), !name.isEmpty {
                Text(activeAddress)
            } else {
                Text("Place a call using your Actual phone?")
            }
        }
    }
}

private struct DisableInteractivePopGesture: UIViewControllerRepresentable {
    func makeUIViewController(context: Context) -> Controller {
        Controller()
    }

    func updateUIViewController(_ uiViewController: Controller, context: Context) {
        uiViewController.disableSwipeBack()
    }

    final class Controller: UIViewController {
        override func viewWillAppear(_ animated: Bool) {
            super.viewWillAppear(animated)
            disableSwipeBack()
        }

        override func viewDidAppear(_ animated: Bool) {
            super.viewDidAppear(animated)
            disableSwipeBack()
        }

        override func viewWillDisappear(_ animated: Bool) {
            super.viewWillDisappear(animated)
            navigationController?.interactivePopGestureRecognizer?.isEnabled = true
        }

        func disableSwipeBack() {
            navigationController?.interactivePopGestureRecognizer?.isEnabled = false
        }
    }
}

/// WhatsApp-style right-swipe row for incoming SMS messages.
/// Only engages on clearly horizontal right drags so vertical scrolling remains smooth.
private struct SwipeToReplySmsRow<Content: View>: View {
    let enabled: Bool
    let onSwipeReply: () -> Void
    @ViewBuilder let content: () -> Content

    @State private var dragOffset: CGFloat = 0
    @State private var didTriggerHaptic: Bool = false

    private let triggerThreshold: CGFloat = 54
    private let maxDrag: CGFloat = 76

    var body: some View {
        ZStack(alignment: .leading) {
            if enabled && dragOffset > 8 {
                let progress = min(1.0, dragOffset / triggerThreshold)
                ZStack {
                    Circle()
                        .fill(progress >= 1.0 ? Color(red: 0.20, green: 0.78, blue: 0.35) : Color(.secondarySystemBackground))
                        .frame(width: 30, height: 30)
                    Image(systemName: "arrowshape.turn.up.left.fill")
                        .font(.system(size: 13, weight: .semibold))
                        .foregroundColor(progress >= 1.0 ? .white : .secondary)
                }
                .scaleEffect(0.65 + 0.35 * progress)
                .opacity(Double(progress))
                .padding(.leading, 4)
            }

            content()
                .offset(x: enabled ? dragOffset : 0)
        }
        .contentShape(Rectangle())
        .simultaneousGesture(
            DragGesture(minimumDistance: 24, coordinateSpace: .local)
                .onChanged { value in
                    guard enabled else { return }
                    let dx = value.translation.width
                    let dy = value.translation.height
                    // Strictly ignore vertical/diagonal scrolls and left swipes
                    guard dx > 0, dx > abs(dy) * 2.0 else {
                        if dragOffset > 0 && abs(dy) > abs(dx) {
                            withAnimation(.spring(response: 0.24, dampingFraction: 0.8)) {
                                dragOffset = 0
                            }
                            didTriggerHaptic = false
                        }
                        return
                    }
                    let resisted: CGFloat
                    if dx <= triggerThreshold {
                        resisted = dx
                    } else {
                        resisted = triggerThreshold + (dx - triggerThreshold) * 0.28
                    }
                    dragOffset = min(maxDrag, resisted)
                    if dragOffset >= triggerThreshold && !didTriggerHaptic {
                        didTriggerHaptic = true
                        CallHaptics.controlTap()
                    }
                }
                .onEnded { value in
                    guard enabled else { return }
                    let shouldReply = dragOffset >= triggerThreshold - 2 && value.translation.width > 0
                    withAnimation(.spring(response: 0.26, dampingFraction: 0.78)) {
                        dragOffset = 0
                    }
                    didTriggerHaptic = false
                    if shouldReply {
                        onSwipeReply()
                    }
                }
        )
    }
}
