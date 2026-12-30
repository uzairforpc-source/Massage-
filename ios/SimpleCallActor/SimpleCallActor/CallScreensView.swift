import SwiftUI
import UIKit

struct GlassCallBackground: View {
    var body: some View {
        ZStack {
            LinearGradient(
                colors: [
                    Color(red: 0.08, green: 0.16, blue: 0.28),
                    Color(red: 0.06, green: 0.10, blue: 0.18),
                    Color(red: 0.11, green: 0.09, blue: 0.20)
                ],
                startPoint: .topLeading,
                endPoint: .bottomTrailing
            )

            Circle()
                .fill(Color(red: 0.15, green: 0.62, blue: 0.68).opacity(0.42))
                .frame(width: 340, height: 340)
                .offset(x: -110, y: -240)
                .blur(radius: 75)

            Circle()
                .fill(Color(red: 0.34, green: 0.42, blue: 0.88).opacity(0.38))
                .frame(width: 360, height: 360)
                .offset(x: 130, y: -90)
                .blur(radius: 85)

            Circle()
                .fill(Color(red: 0.16, green: 0.72, blue: 0.45).opacity(0.24))
                .frame(width: 300, height: 300)
                .offset(x: -80, y: 260)
                .blur(radius: 80)

            Rectangle()
                .fill(.ultraThinMaterial)
                .opacity(0.55)

            Color.black.opacity(0.18)
        }
        .ignoresSafeArea()
    }
}

private func callerInitials(for title: String) -> String {
    let words = title.split(separator: " ").prefix(2)
    let letters = words.compactMap { $0.first }.map { String($0).uppercased() }.joined()
    if !letters.isEmpty && letters.rangeOfCharacter(from: .letters) != nil {
        return letters
    }
    return "#"
}

struct IosIncomingCallScreen: View {
    @ObservedObject var client: ActorClient

    private var callerTitle: String {
        client.contactName(for: client.activeNumber) ?? (client.activeNumber.isEmpty ? "Unknown Caller" : client.activeNumber)
    }

    var body: some View {
        ZStack {
            GlassCallBackground()

            VStack {
                VStack(spacing: 14) {
                    Text("SIM \(client.selectedSimSlot + 1) · Incoming Call")
                        .font(.subheadline.weight(.medium))
                        .foregroundColor(.white.opacity(0.82))
                        .padding(.horizontal, 14)
                        .padding(.vertical, 6)
                        .background(.ultraThinMaterial, in: Capsule())
                        .overlay(Capsule().stroke(Color.white.opacity(0.18), lineWidth: 1))

                    Circle()
                        .fill(.ultraThinMaterial)
                        .frame(width: 94, height: 94)
                        .overlay(
                            Text(callerInitials(for: callerTitle))
                                .font(.system(size: 36, weight: .light))
                                .foregroundColor(.white)
                        )
                        .overlay(Circle().stroke(Color.white.opacity(0.25), lineWidth: 1))
                        .padding(.top, 6)

                    if let name = client.contactName(for: client.activeNumber) {
                        Text(name)
                            .font(.system(size: 38, weight: .regular))
                            .foregroundColor(.white)
                            .multilineTextAlignment(.center)
                        Text(client.activeNumber)
                            .font(.title3)
                            .foregroundColor(.white.opacity(0.75))
                    } else {
                        Text(callerTitle)
                            .font(.system(size: 38, weight: .regular))
                            .foregroundColor(.white)
                            .multilineTextAlignment(.center)
                    }
                }
                .padding(.top, 68)
                .padding(.horizontal, 24)

                Spacer()

                if client.isRingerSilenced {
                    Label("Ringtone Silenced", systemImage: "bell.slash.fill")
                        .font(.caption.weight(.semibold))
                        .foregroundColor(.white.opacity(0.9))
                        .padding(.horizontal, 14)
                        .padding(.vertical, 7)
                        .background(.ultraThinMaterial, in: Capsule())
                        .padding(.bottom, 18)
                } else {
                    Button {
                        client.silenceIncomingRinger(notifyPeer: true)
                    } label: {
                        Label("Silence (or press Volume)", systemImage: "speaker.slash.fill")
                            .font(.caption.weight(.medium))
                            .foregroundColor(.white.opacity(0.85))
                            .padding(.horizontal, 14)
                            .padding(.vertical, 7)
                            .background(.ultraThinMaterial, in: Capsule())
                    }
                    .buttonStyle(.plain)
                    .padding(.bottom, 18)
                }

                HStack(spacing: 72) {
                    VStack(spacing: 10) {
                        Button {
                            client.rejectIncomingCall()
                        } label: {
                            Image(systemName: "phone.down.fill")
                                .font(.system(size: 32))
                                .foregroundColor(.white)
                                .frame(width: 82, height: 82)
                                .background(Color(red: 1.0, green: 0.23, blue: 0.19).opacity(0.92))
                                .clipShape(Circle())
                                .shadow(color: Color.red.opacity(0.35), radius: 14, y: 6)
                        }
                        Text("Decline")
                            .font(.subheadline.weight(.medium))
                            .foregroundColor(.white.opacity(0.9))
                    }

                    VStack(spacing: 10) {
                        Button {
                            client.answerIncomingCall()
                        } label: {
                            Image(systemName: "phone.fill")
                                .font(.system(size: 32))
                                .foregroundColor(.white)
                                .frame(width: 82, height: 82)
                                .background(Color(red: 0.20, green: 0.78, blue: 0.35).opacity(0.94))
                                .clipShape(Circle())
                                .shadow(color: Color.green.opacity(0.35), radius: 14, y: 6)
                        }
                        Text("Accept")
                            .font(.subheadline.weight(.medium))
                            .foregroundColor(.white.opacity(0.9))
                    }
                }
                .padding(.bottom, 64)
            }
            .frame(maxWidth: .infinity, maxHeight: .infinity)
        }
    }
}


struct IosInCallScreen: View {
    @ObservedObject var client: ActorClient
    @State private var showKeypad = false
    @State private var dtmfDigits = ""

    private let keypadRows: [[String]] = [
        ["1", "2", "3"],
        ["4", "5", "6"],
        ["7", "8", "9"],
        ["*", "0", "#"]
    ]

    private var callerTitle: String {
        client.contactName(for: client.activeNumber) ?? (client.activeNumber.isEmpty ? "Calling..." : client.activeNumber)
    }

    var body: some View {
        ZStack {
            GlassCallBackground()

            VStack {
                HStack {
                    Button {
                        CallHaptics.controlTap()
                        withAnimation(.easeInOut(duration: 0.2)) {
                            client.isCallMinimized = true
                        }
                    } label: {
                        Image(systemName: "chevron.down")
                            .font(.system(size: 15, weight: .semibold))
                            .foregroundColor(.white.opacity(0.9))
                            .frame(width: 34, height: 34)
                            .background(.ultraThinMaterial, in: Circle())
                            .overlay(Circle().stroke(Color.white.opacity(0.18), lineWidth: 1))
                    }
                    .accessibilityLabel("Minimize Call")
                    Spacer()
                    Text("SIM \(client.selectedSimSlot + 1)")
                        .font(.caption.weight(.semibold))
                        .foregroundColor(.white.opacity(0.82))
                        .padding(.horizontal, 12)
                        .padding(.vertical, 5)
                        .background(.ultraThinMaterial, in: Capsule())
                        .overlay(Capsule().stroke(Color.white.opacity(0.18), lineWidth: 1))
                    Spacer()
                    Color.clear.frame(width: 34, height: 34)
                }
                .padding(.horizontal, 20)

                VStack(spacing: 8) {
                    if let name = client.contactName(for: client.activeNumber) {
                        Text(name)
                            .font(.system(size: 36, weight: .regular))
                            .foregroundColor(.white)
                            .multilineTextAlignment(.center)
                        Text(client.activeNumber)
                            .font(.subheadline)
                            .foregroundColor(.white.opacity(0.75))
                    } else {
                        Text(callerTitle)
                            .font(.system(size: 36, weight: .regular))
                            .foregroundColor(.white)
                            .multilineTextAlignment(.center)
                    }

                    if client.callState == .active {
                        // Connected section: status pill + reliable live mm:ss counter + optional REC pill
                        VStack(spacing: 8) {
                            HStack(spacing: 8) {
                                HStack(spacing: 6) {
                                    Circle()
                                        .fill(client.isOnHold ? Color.orange : Color(red: 0.20, green: 0.85, blue: 0.42))
                                        .frame(width: 8, height: 8)
                                    Text(client.isOnHold ? "On Hold" : "Connected")
                                        .font(.system(size: 14, weight: .semibold, design: .rounded))
                                        .foregroundColor(.white)
                                }
                                .padding(.horizontal, 12)
                                .padding(.vertical, 5)
                                .background(
                                    (client.isOnHold ? Color.orange : Color(red: 0.16, green: 0.72, blue: 0.35)).opacity(0.26),
                                    in: Capsule()
                                )
                                .overlay(
                                    Capsule().stroke(
                                        (client.isOnHold ? Color.orange : Color(red: 0.32, green: 0.90, blue: 0.48)).opacity(0.45),
                                        lineWidth: 1
                                    )
                                )

                                Text(connectedDurationText)
                                    .font(.system(size: 17, weight: .semibold, design: .rounded).monospacedDigit())
                                    .foregroundColor(.white)
                                    .padding(.horizontal, 12)
                                    .padding(.vertical, 4)
                                    .background(.ultraThinMaterial, in: Capsule())
                                    .overlay(Capsule().stroke(Color.white.opacity(0.22), lineWidth: 1))
                            }

                            if client.isRecording {
                                HStack(spacing: 6) {
                                    Circle()
                                        .fill(Color.red)
                                        .frame(width: 8, height: 8)
                                    Text("REC")
                                        .font(.caption.bold())
                                        .foregroundColor(.white)
                                }
                                .padding(.horizontal, 10)
                                .padding(.vertical, 3)
                                .background(Color.red.opacity(0.28), in: Capsule())
                            }
                        }
                        .padding(.top, 4)
                    } else if client.callState == .dialing || client.callState == .ringing {
                        // Before Connected section: no 00:00 timer yet
                        VStack(spacing: 4) {
                            HStack(spacing: 7) {
                                Circle()
                                    .fill(Color.yellow.opacity(0.92))
                                    .frame(width: 8, height: 8)
                                Text(beforeConnectedLabel)
                                    .font(.system(size: 16, weight: .medium, design: .rounded))
                                    .foregroundColor(.white.opacity(0.92))
                            }
                            .padding(.horizontal, 14)
                            .padding(.vertical, 6)
                            .background(.ultraThinMaterial, in: Capsule())
                            .overlay(Capsule().stroke(Color.white.opacity(0.20), lineWidth: 1))
                        }
                        .padding(.top, 4)
                    } else {
                        Text("Call ended")
                            .font(.system(size: 17, weight: .medium, design: .rounded))
                            .foregroundColor(.white.opacity(0.75))
                            .padding(.top, 4)
                    }

                    if let audioNote = client.audioStatusNote, !audioNote.isEmpty {
                        VStack(spacing: 8) {
                            Text(audioNote)
                                .font(.caption.weight(.medium))
                                .foregroundColor(.white.opacity(0.78))
                                .multilineTextAlignment(.center)
                                .padding(.horizontal, 12)
                                .padding(.vertical, 5)
                                .background(.ultraThinMaterial, in: Capsule())
                                .overlay(Capsule().stroke(Color.white.opacity(0.16), lineWidth: 1))
                            if client.micPermissionDenied {
                                Button {
                                    if let url = URL(string: UIApplication.openSettingsURLString) {
                                        UIApplication.shared.open(url)
                                    }
                                } label: {
                                    Label("Open Settings", systemImage: "gear")
                                        .font(.caption.bold())
                                        .foregroundColor(.black)
                                        .padding(.horizontal, 12)
                                        .padding(.vertical, 6)
                                        .background(Color(red: 0.20, green: 0.78, blue: 0.35), in: Capsule())
                                }
                                .buttonStyle(.plain)
                            }
                        }
                        .padding(.top, 4)
                    }
                }
                .padding(.top, 58)
                .padding(.horizontal, 24)

                Spacer()

                if let waiting = client.waitingNumber, !waiting.isEmpty {
                    HStack(spacing: 12) {
                        VStack(alignment: .leading, spacing: 2) {
                            Text("Call Waiting")
                                .font(.caption2.bold())
                                .foregroundColor(.white.opacity(0.78))
                            Text(client.contactName(for: waiting) ?? waiting)
                                .font(.subheadline.weight(.semibold))
                                .foregroundColor(.white)
                        }
                        Spacer()
                        Button("Decline") {
                            client.rejectWaitingCall()
                        }
                        .font(.caption.bold())
                        .padding(.horizontal, 12)
                        .padding(.vertical, 6)
                        .background(Color.red.opacity(0.85))
                        .foregroundColor(.white)
                        .clipShape(Capsule())
                        Button("Hold & Answer") {
                            client.swapCalls()
                        }
                        .font(.caption.bold())
                        .padding(.horizontal, 12)
                        .padding(.vertical, 6)
                        .background(Color.green.opacity(0.9))
                        .foregroundColor(.white)
                        .clipShape(Capsule())
                    }
                    .padding(12)
                    .background(.ultraThinMaterial, in: RoundedRectangle(cornerRadius: 16))
                    .padding(.horizontal, 20)
                    .padding(.bottom, 10)
                }

                if showKeypad {
                    VStack(spacing: 12) {
                        if !dtmfDigits.isEmpty {
                            Text(dtmfDigits)
                                .font(.title2.monospaced())
                                .foregroundColor(.white)
                                .lineLimit(1)
                                .padding(.bottom, 4)
                        }
                        ForEach(keypadRows, id: \.self) { row in
                            HStack(spacing: 26) {
                                ForEach(row, id: \.self) { digit in
                                    Button {
                                        dtmfDigits.append(digit)
                                        client.sendDtmf(digit)
                                    } label: {
                                        Text(digit)
                                            .font(.system(size: 28, weight: .regular))
                                            .foregroundColor(.white)
                                            .frame(width: 72, height: 72)
                                            .background(.ultraThinMaterial)
                                            .clipShape(Circle())
                                            .overlay(Circle().stroke(Color.white.opacity(0.20), lineWidth: 1))
                                    }
                                    .buttonStyle(.plain)
                                }
                            }
                        }
                    }
                    .padding(.bottom, 16)
                } else {
                    VStack(spacing: 20) {
                        HStack(spacing: 30) {
                            glassCallButton(
                                systemName: client.muted ? "mic.slash.fill" : "mic.fill",
                                label: "mute",
                                isActive: client.muted
                            ) {
                                client.toggleMute()
                            }

                            glassCallButton(
                                systemName: "circle.grid.3x3.fill",
                                label: "keypad",
                                isActive: false
                            ) {
                                withAnimation(.easeInOut(duration: 0.2)) {
                                    showKeypad = true
                                }
                            }

                            glassCallButton(
                                systemName: "speaker.wave.3.fill",
                                label: "speaker",
                                isActive: client.speakerOn
                            ) {
                                client.toggleSpeaker()
                            }
                        }
                        HStack(spacing: 30) {
                            glassCallButton(
                                systemName: client.isOnHold ? "play.fill" : "pause.fill",
                                label: client.isOnHold ? "resume" : "hold",
                                isActive: client.isOnHold
                            ) {
                                client.toggleHold()
                            }

                            glassCallButton(
                                systemName: client.isRecording ? "record.circle.fill" : "record.circle",
                                label: client.isRecording ? "recording" : "record",
                                isActive: client.isRecording
                            ) {
                                client.toggleRecording()
                            }

                            glassCallButton(
                                systemName: "arrow.triangle.swap",
                                label: "swap",
                                isActive: false
                            ) {
                                client.swapCalls()
                            }
                        }
                    }
                    .padding(.horizontal, 24)
                }

                Spacer()

                HStack(spacing: 48) {
                    if showKeypad {
                        Color.clear.frame(width: 64, height: 64)
                    }

                    Button {
                        client.hangupCall(bypassDebounce: true)
                    } label: {
                        Image(systemName: "phone.down.fill")
                            .font(.system(size: 32))
                            .foregroundColor(.white)
                            .frame(width: 82, height: 82)
                            .background(Color(red: 1.0, green: 0.23, blue: 0.19).opacity(0.94))
                            .clipShape(Circle())
                            .shadow(color: Color.red.opacity(0.35), radius: 14, y: 6)
                    }

                    if showKeypad {
                        Button("Hide") {
                            withAnimation(.easeInOut(duration: 0.2)) {
                                showKeypad = false
                            }
                        }
                        .font(.subheadline.weight(.semibold))
                        .foregroundColor(.white)
                        .frame(width: 64, height: 64)
                    }
                }
                .padding(.bottom, 54)
            }
            .frame(maxWidth: .infinity, maxHeight: .infinity)
        }
    }

    @ViewBuilder
    private func glassCallButton(systemName: String, label: String, isActive: Bool, action: @escaping () -> Void) -> some View {
        VStack(spacing: 8) {
            Button(action: action) {
                Image(systemName: systemName)
                    .font(.system(size: 26))
                    .foregroundColor(isActive ? .black : .white)
                    .frame(width: 76, height: 76)
                    .background(isActive ? AnyShapeStyle(Color.white.opacity(0.92)) : AnyShapeStyle(.ultraThinMaterial))
                    .clipShape(Circle())
                    .overlay(Circle().stroke(Color.white.opacity(isActive ? 0.5 : 0.22), lineWidth: 1))
            }
            .buttonStyle(.plain)
            Text(label)
                .font(.caption.weight(.medium))
                .foregroundColor(.white.opacity(0.9))
        }
    }

    private var beforeConnectedLabel: String {
        client.callState == .ringing ? "Ringing..." : "Calling..."
    }

    private var connectedDurationText: String {
        let mins = client.callDurationSec / 60
        let secs = client.callDurationSec % 60
        return String(format: "%02d:%02d", mins, secs)
    }
}

