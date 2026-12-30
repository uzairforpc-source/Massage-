import SwiftUI
import UIKit

struct IosScreenMirrorSheet: View {
    @ObservedObject var client: ActorClient
    @Binding var isPresented: Bool

    @State private var isLiveTouchDown: Bool = false
    @State private var lastSentNorm: CGPoint = .zero
    @State private var lastMoveSentAt: CFAbsoluteTime = 0
    @State private var touchIndicator: CGPoint? = nil
    @State private var indicatorHideTask: Task<Void, Never>? = nil

    private var accent: Color {
        client.appAccentTheme.color
    }

    private var aspectRatio: CGFloat {
        let w = client.mirrorResolution.width
        let h = client.mirrorResolution.height
        guard w > 0, h > 0 else { return 1080.0 / 2400.0 }
        return w / h
    }

    private func closeMirror() {
        CallHaptics.controlTap()
        client.stopScreenMirror()
        isPresented = false
    }

    var body: some View {
        VStack(spacing: 12) {
            // Inset rounded Android display frame kept comfortably above iPhone Home Indicator
            GeometryReader { geo in
                let fit = fittedFrame(in: geo.size, aspect: aspectRatio)
                ZStack {
                    if client.mirrorUsingH264 || client.mirrorFrame != nil {
                        ZStack(alignment: .topLeading) {
                            if client.mirrorUsingH264 {
                                H264MirrorRepresentable()
                                    .frame(width: fit.width, height: fit.height)
                            } else if let frameImage = client.mirrorFrame {
                                Image(uiImage: frameImage)
                                    .resizable()
                                    .interpolation(.medium)
                                    .frame(width: fit.width, height: fit.height)
                            }

                            if let pt = touchIndicator {
                                Circle()
                                    .fill(accent.opacity(0.42))
                                    .overlay(Circle().stroke(Color.white.opacity(0.9), lineWidth: 1.5))
                                    .frame(width: 22, height: 22)
                                    .position(x: pt.x * fit.width, y: pt.y * fit.height)
                                    .allowsHitTesting(false)
                            }
                        }
                        .frame(width: fit.width, height: fit.height)
                        .background(Color.black)
                        .clipShape(RoundedRectangle(cornerRadius: 20, style: .continuous))
                        .overlay(
                            RoundedRectangle(cornerRadius: 20, style: .continuous)
                                .stroke(Color.white.opacity(0.18), lineWidth: 1.2)
                        )
                        .contentShape(Rectangle())
                        .gesture(
                            DragGesture(minimumDistance: 0, coordinateSpace: .local)
                                .onChanged { value in
                                    let norm = CGPoint(
                                        x: max(0, min(1, value.location.x / max(1, fit.width))),
                                        y: max(0, min(1, value.location.y / max(1, fit.height)))
                                    )
                                    let now = CFAbsoluteTimeGetCurrent()
                                    if !isLiveTouchDown {
                                        isLiveTouchDown = true
                                        lastSentNorm = norm
                                        lastMoveSentAt = now
                                        touchIndicator = norm
                                        CallHaptics.controlTap()
                                        client.sendLiveTouch(phase: "down", point: norm)
                                    } else {
                                        touchIndicator = norm
                                        let dx = norm.x - lastSentNorm.x
                                        let dy = norm.y - lastSentNorm.y
                                        let dist = hypot(dx, dy)
                                        if dist >= 0.012 || ((now - lastMoveSentAt) >= 0.008 && dist >= 0.002) {
                                            lastSentNorm = norm
                                            lastMoveSentAt = now
                                            client.sendLiveTouch(phase: "move", point: norm)
                                        }
                                    }
                                }
                                .onEnded { value in
                                    let endNorm = CGPoint(
                                        x: max(0, min(1, value.location.x / max(1, fit.width))),
                                        y: max(0, min(1, value.location.y / max(1, fit.height)))
                                    )
                                    isLiveTouchDown = false
                                    lastSentNorm = endNorm
                                    touchIndicator = endNorm
                                    scheduleIndicatorHide()
                                    client.sendLiveTouch(phase: "up", point: endNorm)
                                }
                        )
                    } else {
                        RoundedRectangle(cornerRadius: 20, style: .continuous)
                            .fill(Color(white: 0.08))
                            .overlay(
                                VStack(spacing: 12) {
                                    ProgressView()
                                        .tint(.white)
                                        .scaleEffect(1.15)
                                    Text(client.mirrorStatusMessage ?? "Connecting to Android screen...")
                                        .font(.subheadline)
                                        .foregroundColor(.white.opacity(0.8))
                                        .multilineTextAlignment(.center)
                                        .padding(.horizontal, 24)
                                }
                            )
                            .frame(width: fit.width, height: fit.height)
                    }
                }
                .frame(maxWidth: .infinity, maxHeight: .infinity)
            }
            .padding(.top, 10)
            .padding(.horizontal, 12)

            // Safe bottom navigation bar (prevents accidental iOS Home Indicator app minimize)
            HStack(spacing: 12) {
                MirrorNavButton(icon: "chevron.backward", label: "Back") {
                    CallHaptics.controlTap()
                    client.sendScreenKey("back")
                }
                MirrorNavButton(icon: "circle", label: "Home") {
                    CallHaptics.controlTap()
                    client.sendScreenKey("home")
                }
                MirrorNavButton(icon: "square.on.square", label: "Recents") {
                    CallHaptics.controlTap()
                    client.sendScreenKey("recents")
                }
                MirrorNavButton(icon: "xmark", label: "Close", isDestructive: true) {
                    closeMirror()
                }
            }
            .padding(.horizontal, 18)
            .padding(.vertical, 10)
            .background(Color(white: 0.12), in: RoundedRectangle(cornerRadius: 18, style: .continuous))
            .overlay(
                RoundedRectangle(cornerRadius: 18, style: .continuous)
                    .stroke(Color.white.opacity(0.14), lineWidth: 1)
            )
            .padding(.horizontal, 18)
            .padding(.bottom, 10)
        }
        .background(Color.black.ignoresSafeArea())
        .preferredColorScheme(.dark)
        .defersSystemGestures(on: .bottom)
        .onAppear {
            UIApplication.shared.isIdleTimerDisabled = true
        }
        .onDisappear {
            UIApplication.shared.isIdleTimerDisabled = false
            indicatorHideTask?.cancel()
            if isLiveTouchDown {
                isLiveTouchDown = false
                client.sendLiveTouch(phase: "cancel", point: lastSentNorm)
            }
            client.stopScreenMirror()
        }
    }

    private func fittedFrame(in container: CGSize, aspect: CGFloat) -> CGSize {
        // Shrink slightly (~88%) so edges and bottom Android gesture area are easy to tap without hitting iOS edges
        let padW = max(120, container.width * 0.90)
        let padH = max(160, container.height * 0.94)
        let containerAspect = padW / padH
        if containerAspect > aspect {
            let h = padH
            return CGSize(width: h * aspect, height: h)
        } else {
            let w = padW
            return CGSize(width: w, height: w / max(0.2, aspect))
        }
    }

    private func scheduleIndicatorHide() {
        indicatorHideTask?.cancel()
        indicatorHideTask = Task {
            try? await Task.sleep(nanoseconds: 200_000_000)
            guard !Task.isCancelled else { return }
            await MainActor.run {
                touchIndicator = nil
            }
        }
    }
}

private struct MirrorNavButton: View {
    let icon: String
    let label: String
    var isDestructive: Bool = false
    let action: () -> Void

    var body: some View {
        Button(action: action) {
            VStack(spacing: 4) {
                Image(systemName: icon)
                    .font(.system(size: 16, weight: .semibold))
                Text(label)
                    .font(.system(size: 10, weight: .medium))
            }
            .foregroundColor(isDestructive ? .red : .white.opacity(0.92))
            .frame(maxWidth: .infinity)
            .padding(.vertical, 6)
            .contentShape(Rectangle())
        }
        .buttonStyle(.plain)
        .accessibilityLabel(label)
    }
}

struct AndroidWifiPickerSheet: View {
    @Environment(\.dismiss) private var dismiss
    @ObservedObject var client: ActorClient
    let accentGreen: Color

    @State private var selectedNetwork: WifiNetworkEntry? = nil
    @State private var passwordInput: String = ""
    @State private var showPasswordAlert: Bool = false

    private var dev: RemoteDeviceState { client.remoteDeviceState }
    private var isConnected: Bool { client.connectionState == .connected && client.isSocketAlive }

    var body: some View {
        NavigationStack {
            List {
                Section("Android Wi-Fi") {
                    Toggle(isOn: Binding(
                        get: { dev.wifiEnabled },
                        set: { next in
                            CallHaptics.controlTap()
                            client.sendDeviceControl(action: "wifi", value: next ? "true" : "false")
                            if next {
                                DispatchQueue.main.asyncAfter(deadline: .now() + 1.0) {
                                    client.scanAndroidWifi()
                                }
                            }
                        }
                    )) {
                        Label("Wi-Fi", systemImage: dev.wifiEnabled ? "wifi" : "wifi.slash")
                    }
                    .tint(accentGreen)
                    .disabled(!isConnected)

                    Toggle(isOn: Binding(
                        get: { dev.mobileDataEnabled },
                        set: { next in
                            CallHaptics.controlTap()
                            client.sendDeviceControl(action: "mobile_data", value: next ? "true" : "false")
                        }
                    )) {
                        Label("Mobile Data Fallback", systemImage: "antenna.radiowaves.left.and.right")
                    }
                    .tint(accentGreen)
                    .disabled(!isConnected)

                    if let currentSsid = dev.wifiSsid, !currentSsid.isEmpty {
                        HStack {
                            Label(currentSsid, systemImage: "checkmark.circle.fill")
                                .foregroundColor(accentGreen)
                            Spacer()
                            Button("Disconnect", role: .destructive) {
                                CallHaptics.controlTap()
                                client.disconnectAndroidWifi()
                            }
                            .font(.caption.weight(.semibold))
                            .buttonStyle(.borderless)
                        }
                    }
                }

                Section(
                    header: HStack {
                        Text("Nearby Networks")
                        Spacer()
                        if dev.wifiScanning {
                            ProgressView()
                                .scaleEffect(0.75)
                        }
                    }
                ) {
                    if !isConnected {
                        Text("Reconnect to scan Wi-Fi networks.")
                            .font(.caption)
                            .foregroundColor(.secondary)
                    } else if dev.wifiNetworks.isEmpty {
                        Text(dev.wifiScanning ? "Scanning..." : "No networks found. Tap Scan.")
                            .font(.caption)
                            .foregroundColor(.secondary)
                    } else {
                        ForEach(dev.wifiNetworks) { net in
                            Button {
                                CallHaptics.controlTap()
                                if net.connected {
                                    return
                                }
                                if net.secured && !net.saved {
                                    selectedNetwork = net
                                    passwordInput = ""
                                    showPasswordAlert = true
                                } else {
                                    client.connectAndroidWifi(
                                        ssid: net.ssid,
                                        password: nil,
                                        securityType: net.securityType
                                    )
                                }
                            } label: {
                                HStack(spacing: 10) {
                                    Image(systemName: wifiSignalSymbol(level: net.signalLevel))
                                        .foregroundColor(net.connected ? accentGreen : .primary)
                                        .frame(width: 22)

                                    VStack(alignment: .leading, spacing: 2) {
                                        Text(net.ssid)
                                            .font(.subheadline.weight(net.connected ? .semibold : .regular))
                                            .foregroundColor(.primary)
                                        HStack(spacing: 6) {
                                            if net.frequencyMhz >= 4900 {
                                                Text("5 GHz")
                                            } else if net.frequencyMhz > 0 {
                                                Text("2.4 GHz")
                                            }
                                            if net.connected {
                                                Text("Connected")
                                                    .foregroundColor(accentGreen)
                                            } else if net.saved {
                                                Text("Saved")
                                            }
                                        }
                                        .font(.caption2)
                                        .foregroundColor(.secondary)
                                    }

                                    Spacer()

                                    if net.secured {
                                        Image(systemName: "lock.fill")
                                            .font(.caption)
                                            .foregroundColor(.secondary)
                                    }
                                    if net.connected {
                                        Image(systemName: "checkmark")
                                            .font(.caption.weight(.bold))
                                            .foregroundColor(accentGreen)
                                    }
                                }
                            }
                        }
                    }
                }
            }
            .navigationTitle("Android Wi-Fi")
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .cancellationAction) {
                    Button("Done") { dismiss() }
                }
                ToolbarItem(placement: .primaryAction) {
                    Button {
                        CallHaptics.controlTap()
                        client.scanAndroidWifi()
                    } label: {
                        Label("Scan", systemImage: "arrow.clockwise")
                    }
                    .disabled(!isConnected || dev.wifiScanning)
                }
            }
            .onAppear {
                if isConnected {
                    client.scanAndroidWifi()
                }
            }
            .refreshable {
                if isConnected {
                    client.scanAndroidWifi()
                }
            }
            .alert(
                "Connect to \(selectedNetwork?.ssid ?? "Wi-Fi")",
                isPresented: $showPasswordAlert,
                presenting: selectedNetwork
            ) { net in
                SecureField("Password", text: $passwordInput)
                Button("Cancel", role: .cancel) {
                    passwordInput = ""
                }
                Button("Connect") {
                    client.connectAndroidWifi(
                        ssid: net.ssid,
                        password: passwordInput,
                        securityType: net.securityType
                    )
                    passwordInput = ""
                }
            } message: { _ in
                Text("Enter the Wi-Fi password.")
            }
        }
    }

    private func wifiSignalSymbol(level: Int) -> String {
        switch level {
        case 3...: return "wifi"
        case 2: return "wifi"
        case 1: return "wifi.exclamationmark"
        default: return "wifi.slash"
        }
    }
}
