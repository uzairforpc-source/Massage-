import Foundation
import CallKit
import AVFoundation

/// Integrates Apple's native CallKit UI so incoming calls from the paired Actual phone
/// pop up full-screen on the locked iPhone with Slide-to-Answer and the default iPhone ringtone.
/// Works locally over the paired Android phone's private Hotspot bridge without requiring PushKit entitlements.
@MainActor
final class CallKitManager: NSObject, CXProviderDelegate {
    static let shared = CallKitManager()

    var onAnswerCall: ((UUID) -> Void)?
    var onEndCall: ((UUID) -> Void)?
    var onSetMuted: ((UUID, Bool) -> Void)?
    var onSetHeld: ((UUID, Bool) -> Void)?
    var onSendDtmf: ((UUID, String) -> Void)?
    var onAudioSessionActivated: (() -> Void)?
    var onAudioSessionDeactivated: (() -> Void)?

    private let provider: CXProvider
    private let callController = CXCallController()
    private(set) var currentCallUUID: UUID?
    private var activeCalls: [UUID: Bool] = [:] // UUID -> isOutgoing
    private var isCallKitAudioActive = false
    var isSpeakerOn: Bool = false
    var aecEnabled: Bool = true
    var forceDefaultAudioMode: Bool = false

    private override init() {
        let config = CXProviderConfiguration()
        config.supportsVideo = false
        config.maximumCallsPerCallGroup = 2
        config.maximumCallGroups = 2
        config.supportedHandleTypes = [.phoneNumber, .generic]
        config.includesCallsInRecents = true
        // Leaving ringtoneSound nil uses the iPhone's default system ringtone.
        config.ringtoneSound = nil
        self.provider = CXProvider(configuration: config)
        super.init()
        self.provider.setDelegate(self, queue: .main)
    }

    var hasActiveCall: Bool {
        currentCallUUID != nil || !activeCalls.isEmpty
    }

    /// Updates CallKit's ringtone live using a sound filename located in Library/Sounds (or nil for iPhone default).
    func updateRingtoneSound(_ soundFileName: String?) {
        let config = CXProviderConfiguration()
        config.supportsVideo = false
        config.maximumCallsPerCallGroup = 2
        config.maximumCallGroups = 2
        config.supportedHandleTypes = [.phoneNumber, .generic]
        config.includesCallsInRecents = true
        config.ringtoneSound = soundFileName
        provider.configuration = config
    }

    func reportIncomingCall(
        uuid: UUID = UUID(),
        handle: String,
        displayName: String,
        completion: ((Error?) -> Void)? = nil
    ) {
        activeCalls[uuid] = false
        currentCallUUID = uuid

        let update = CXCallUpdate()
        let isPhone = handle.rangeOfCharacter(from: CharacterSet(charactersIn: "0123456789+")) != nil
        update.remoteHandle = CXHandle(type: isPhone ? .phoneNumber : .generic, value: handle.isEmpty ? "Unknown" : handle)
        update.localizedCallerName = displayName.isEmpty ? handle : displayName
        update.supportsGrouping = false
        update.supportsUngrouping = false
        update.supportsHolding = true
        update.supportsDTMF = true
        update.hasVideo = false

        provider.reportNewIncomingCall(with: uuid, update: update) { [weak self] error in
            Task { @MainActor in
                if error != nil, let self {
                    self.activeCalls.removeValue(forKey: uuid)
                    if self.currentCallUUID == uuid {
                        self.currentCallUUID = self.activeCalls.keys.first
                    }
                }
                completion?(error)
            }
        }
    }

    func reportOutgoingCallConnecting(uuid: UUID = UUID(), handle: String, displayName: String) {
        activeCalls[uuid] = true
        currentCallUUID = uuid

        let cxHandle = CXHandle(type: .phoneNumber, value: handle.isEmpty ? "Unknown" : handle)
        let action = CXStartCallAction(call: uuid, handle: cxHandle)
        action.contactIdentifier = displayName
        let transaction = CXTransaction(action: action)
        callController.request(transaction) { [weak self] error in
            Task { @MainActor in
                guard let self else { return }
                if error != nil {
                    self.activeCalls.removeValue(forKey: uuid)
                    if self.currentCallUUID == uuid {
                        self.currentCallUUID = self.activeCalls.keys.first
                    }
                } else {
                    self.provider.reportOutgoingCall(with: uuid, startedConnectingAt: Date())
                }
            }
        }
    }

    func reportOutgoingCallConnected() {
        guard let uuid = currentCallUUID else { return }
        provider.reportOutgoingCall(with: uuid, connectedAt: Date())
    }

    func reportCallConnectedFromRemote() {
        guard let uuid = currentCallUUID else { return }
        if activeCalls[uuid] == true {
            provider.reportOutgoingCall(with: uuid, connectedAt: Date())
        } else {
            let action = CXAnswerCallAction(call: uuid)
            let tx = CXTransaction(action: action)
            callController.request(tx) { _ in }
        }
    }

    func updateSpeakerRoute(_ speakerOn: Bool) {
        isSpeakerOn = speakerOn
        guard hasActiveCall || isCallKitAudioActive else { return }
        let session = AVAudioSession.sharedInstance()
        let externalOutput = Self.hasExternalOutputRoute(session)
        if !externalOutput {
            try? session.overrideOutputAudioPort(speakerOn ? .speaker : .none)
        }
    }

    func reportCallEnded(reason: CXCallEndedReason = .remoteEnded) {
        guard let uuid = currentCallUUID ?? activeCalls.keys.first else { return }
        activeCalls.removeValue(forKey: uuid)
        currentCallUUID = activeCalls.keys.first
        if activeCalls.isEmpty {
            isSpeakerOn = false
            forceDefaultAudioMode = false
        }
        provider.reportCall(with: uuid, endedAt: Date(), reason: reason)
    }

    func requestEndCallFromApp() {
        guard let uuid = currentCallUUID ?? activeCalls.keys.first else { return }
        let action = CXEndCallAction(call: uuid)
        let tx = CXTransaction(action: action)
        callController.request(tx) { [weak self] error in
            if error != nil {
                Task { @MainActor in
                    guard let self else { return }
                    self.activeCalls.removeValue(forKey: uuid)
                    if self.currentCallUUID == uuid {
                        self.currentCallUUID = self.activeCalls.keys.first
                    }
                    if self.activeCalls.isEmpty {
                        self.isSpeakerOn = false
                        self.forceDefaultAudioMode = false
                    }
                    self.provider.reportCall(with: uuid, endedAt: Date(), reason: .remoteEnded)
                }
            }
        }
    }

    func requestSetMutedFromApp(_ muted: Bool) {
        guard let uuid = currentCallUUID else { return }
        let action = CXSetMutedCallAction(call: uuid, muted: muted)
        callController.request(CXTransaction(action: action)) { _ in }
    }

    // MARK: - CXProviderDelegate

    nonisolated func providerDidReset(_ provider: CXProvider) {
        Task { @MainActor in
            self.activeCalls.removeAll()
            self.currentCallUUID = nil
            self.isCallKitAudioActive = false
            self.isSpeakerOn = false
            self.forceDefaultAudioMode = false
            self.onAudioSessionDeactivated?()
        }
    }

    nonisolated func provider(_ provider: CXProvider, perform action: CXAnswerCallAction) {
        let uuid = action.callUUID
        Task { @MainActor in
            self.activeCalls[uuid] = false
            self.currentCallUUID = uuid
            self.configureVoiceAudioSession()
            self.onAnswerCall?(uuid)
            action.fulfill()
        }
    }

    nonisolated func provider(_ provider: CXProvider, perform action: CXEndCallAction) {
        let uuid = action.callUUID
        Task { @MainActor in
            self.activeCalls.removeValue(forKey: uuid)
            if self.currentCallUUID == uuid {
                self.currentCallUUID = self.activeCalls.keys.first
            }
            if self.activeCalls.isEmpty {
                self.isSpeakerOn = false
                self.forceDefaultAudioMode = false
            }
            self.onEndCall?(uuid)
            action.fulfill()
        }
    }

    nonisolated func provider(_ provider: CXProvider, perform action: CXSetMutedCallAction) {
        let uuid = action.callUUID
        let isMuted = action.isMuted
        Task { @MainActor in
            self.onSetMuted?(uuid, isMuted)
            action.fulfill()
        }
    }

    nonisolated func provider(_ provider: CXProvider, perform action: CXSetHeldCallAction) {
        let uuid = action.callUUID
        let isHeld = action.isOnHold
        Task { @MainActor in
            self.onSetHeld?(uuid, isHeld)
            action.fulfill()
        }
    }

    nonisolated func provider(_ provider: CXProvider, perform action: CXPlayDTMFCallAction) {
        let uuid = action.callUUID
        let digits = action.digits
        Task { @MainActor in
            self.onSendDtmf?(uuid, digits)
            action.fulfill()
        }
    }

    nonisolated func provider(_ provider: CXProvider, perform action: CXStartCallAction) {
        Task { @MainActor in
            self.configureVoiceAudioSession()
            action.fulfill()
        }
    }

    nonisolated func provider(_ provider: CXProvider, didActivate audioSession: AVAudioSession) {
        Task { @MainActor in
            self.isCallKitAudioActive = true
            self.configureVoiceAudioSession()
            self.onAudioSessionActivated?()
        }
    }

    nonisolated func provider(_ provider: CXProvider, didDeactivate audioSession: AVAudioSession) {
        Task { @MainActor in
            self.isCallKitAudioActive = false
            self.onAudioSessionDeactivated?()
        }
    }

    private static func hasExternalOutputRoute(_ session: AVAudioSession) -> Bool {
        session.currentRoute.outputs.contains {
            $0.portType == .bluetoothA2DP ||
            $0.portType == .bluetoothHFP ||
            $0.portType == .bluetoothLE ||
            $0.portType == .headphones ||
            $0.portType == .usbAudio
        }
    }

    private func configureVoiceAudioSession(forcePortOverride: Bool = false) {
        let session = AVAudioSession.sharedInstance()
        let externalOutput = Self.hasExternalOutputRoute(session)
        // Respect user AEC setting and any silent-mic fallback to .default mode so CallKit
        // never re-locks a broken .voiceChat VoiceProcessingIO input bus.
        let desiredMode: AVAudioSession.Mode = (aecEnabled && !forceDefaultAudioMode) ? .voiceChat : .default
        // Never set .defaultToSpeaker on .voiceChat — keep category stable and toggle speaker purely via overrideOutputAudioPort.
        let options: AVAudioSession.CategoryOptions = [.allowBluetooth]
        if session.category != .playAndRecord || session.mode != desiredMode {
            do {
                try session.setCategory(.playAndRecord, mode: desiredMode, options: options)
            } catch {
                try? session.setCategory(.playAndRecord, mode: .default, options: options)
            }
        }
        try? session.setPreferredIOBufferDuration(0.02)
        if !externalOutput, session.currentRoute.inputs.isEmpty,
           let builtInMic = session.availableInputs?.first(where: { $0.portType == .builtInMic }) {
            try? session.setPreferredInput(builtInMic)
        }
        if forcePortOverride || !externalOutput {
            try? session.overrideOutputAudioPort(isSpeakerOn ? .speaker : .none)
        }
    }
}
