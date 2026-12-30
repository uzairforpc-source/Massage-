import Foundation
import Darwin

/// Lightweight UDP broadcast listener that catches the Actual Android phone's
/// periodic presence beacon ("TRRN|<deviceId>|<ip>|<port>") in < 0.5 seconds.
final class UdpBeaconListener {
    private let port: UInt16
    private let onHostDiscovered: (String) -> Void
    private var sockFd: Int32 = -1
    private var readSource: DispatchSourceRead?
    private let queue = DispatchQueue(label: "com.trrn.relay.beacon", qos: .utility)

    init(port: UInt16, onHostDiscovered: @escaping (String) -> Void) {
        self.port = port
        self.onHostDiscovered = onHostDiscovered
    }

    func start() {
        stop()
        let fd = Darwin.socket(AF_INET, SOCK_DGRAM, IPPROTO_UDP)
        guard fd >= 0 else { return }

        var reuse: Int32 = 1
        Darwin.setsockopt(fd, SOL_SOCKET, SO_REUSEADDR, &reuse, socklen_t(MemoryLayout<Int32>.size))
        Darwin.setsockopt(fd, SOL_SOCKET, SO_REUSEPORT, &reuse, socklen_t(MemoryLayout<Int32>.size))

        let flags = Darwin.fcntl(fd, F_GETFL, 0)
        if flags >= 0 {
            _ = Darwin.fcntl(fd, F_SETFL, flags | O_NONBLOCK)
        }

        var addr = sockaddr_in()
        addr.sin_len = UInt8(MemoryLayout<sockaddr_in>.size)
        addr.sin_family = sa_family_t(AF_INET)
        addr.sin_port = port.bigEndian
        addr.sin_addr = in_addr(s_addr: INADDR_ANY.bigEndian)

        let bindResult = withUnsafePointer(to: &addr) {
            $0.withMemoryRebound(to: sockaddr.self, capacity: 1) {
                Darwin.bind(fd, $0, socklen_t(MemoryLayout<sockaddr_in>.size))
            }
        }
        guard bindResult == 0 else {
            Darwin.close(fd)
            return
        }

        self.sockFd = fd
        let source = DispatchSource.makeReadSource(fileDescriptor: fd, queue: queue)
        source.setEventHandler { [weak self] in
            self?.drainPackets()
        }
        source.setCancelHandler {
            Darwin.close(fd)
        }
        self.readSource = source
        source.resume()
    }

    func stop() {
        if let src = readSource {
            readSource = nil
            sockFd = -1
            src.cancel()
        } else if sockFd >= 0 {
            let fd = sockFd
            sockFd = -1
            Darwin.close(fd)
        }
    }

    private func drainPackets() {
        guard sockFd >= 0 else { return }
        let bufSize = 256
        var buffer = [UInt8](repeating: 0, count: bufSize)
        while true {
            var senderAddr = sockaddr_in()
            var senderLen = socklen_t(MemoryLayout<sockaddr_in>.size)
            let count: Int = buffer.withUnsafeMutableBytes { rawBuf in
                guard let baseAddress = rawBuf.baseAddress else { return -1 }
                let cap = rawBuf.count
                return withUnsafeMutablePointer(to: &senderAddr) { ptr in
                    ptr.withMemoryRebound(to: sockaddr.self, capacity: 1) { sockPtr in
                        Darwin.recvfrom(sockFd, baseAddress, cap, 0, sockPtr, &senderLen)
                    }
                }
            }
            if count <= 0 { break }
            let data = Data(buffer.prefix(count))
            guard let text = String(data: data, encoding: .utf8),
                  text.hasPrefix("TRRN|") else { continue }
            // Accept only direct private .1 Hotspot gateway senders (prevents LAN spoofing/redirects).
            let ipBufLen = socklen_t(INET_ADDRSTRLEN)
            var ipBuf = [CChar](repeating: 0, count: Int(ipBufLen))
            var sinAddr = senderAddr.sin_addr
            let senderIp: String
            if Darwin.inet_ntop(AF_INET, &sinAddr, &ipBuf, ipBufLen) != nil {
                senderIp = String(cString: ipBuf)
            } else {
                senderIp = ""
            }
            if Self.isHotspotGatewayIpv4(senderIp) {
                onHostDiscovered(senderIp)
            }
        }
    }

    static func isHotspotGatewayIpv4(_ ip: String) -> Bool {
        let parts = ip.split(separator: ".", omittingEmptySubsequences: false)
        guard parts.count == 4 else { return false }
        var octets: [Int] = []
        for p in parts {
            guard let v = Int(p), v >= 0 && v <= 255 else { return false }
            octets.append(v)
        }
        let isPrivate = (octets[0] == 192 && octets[1] == 168) ||
            (octets[0] == 10) ||
            (octets[0] == 172 && (16...31).contains(octets[1]))
        return isPrivate && octets[3] == 1
    }
}


/// Thread-safe TCP frame assembler for length-prefixed screen mirror packets.
final class MirrorTcpFrameBuffer: @unchecked Sendable {
    private let lock = UnfairLock()
    private var buf = Data()
    private var h264Active = false
    private var lastWidth = 0
    private var lastHeight = 0

    func clear(keepingCapacity: Bool) {
        lock.lock()
        buf.removeAll(keepingCapacity: keepingCapacity)
        h264Active = false
        lastWidth = 0
        lastHeight = 0
        lock.unlock()
    }

    func resetH264Meta() {
        lock.lock()
        h264Active = false
        lastWidth = 0
        lastHeight = 0
        lock.unlock()
    }

    func shouldNotifyH264Meta(width: Int, height: Int) -> Bool {
        lock.lock()
        defer { lock.unlock() }
        var changed = false
        if !h264Active {
            h264Active = true
            changed = true
        }
        if width > 0 && height > 0 && (lastWidth != width || lastHeight != height) {
            lastWidth = width
            lastHeight = height
            changed = true
        }
        return changed
    }

    func appendAndDrain(_ data: Data) -> (packets: [Data], invalid: Bool) {
        lock.lock()
        defer { lock.unlock() }
        buf.append(data)
        var packets: [Data] = []
        while buf.count >= 4 {
            let s = buf.startIndex
            let packetLen = (Int(buf[s]) << 24) | (Int(buf[s + 1]) << 16) | (Int(buf[s + 2]) << 8) | Int(buf[s + 3])
            if packetLen < 13 || packetLen > 4 * 1024 * 1024 {
                buf.removeAll()
                return (packets, true)
            }
            guard buf.count >= 4 + packetLen else { break }
            let pktStart = s + 4
            packets.append(buf.subdata(in: pktStart..<(pktStart + packetLen)))
            buf.removeSubrange(s..<(pktStart + packetLen))
        }
        return (packets, false)
    }
}

