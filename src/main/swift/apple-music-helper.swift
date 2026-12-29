import Foundation
import AppKit
import ImageIO
import UniformTypeIdentifiers

let sep = "\u{001F}"
let artPngPath: String = CommandLine.arguments.count > 1
    ? CommandLine.arguments[1]
    : (NSTemporaryDirectory() as NSString).appendingPathComponent("apple-music-hud-art.png")

let outLock = NSLock()
func emit(_ line: String) {
    outLock.lock()
    defer { outLock.unlock() }
    if let data = (line + "\n").data(using: .utf8) {
        FileHandle.standardOutput.write(data)
    }
}

func isMusicRunning() -> Bool {
    return NSWorkspace.shared.runningApplications.contains { $0.bundleIdentifier == "com.apple.Music" }
}

// Pre-compiled NSAppleScript objects (zero fork/exec, zero recompile overhead)
let initScript = NSAppleScript(source: """
tell application "Music"
    if player state is playing or player state is paused then
        set stateName to "paused"
        if player state is playing then set stateName to "playing"
        set t to current track
        set s to character id 31
        set tid to ""
        try
            set tid to (persistent ID of t) as string
        end try
        set tname to ""
        try
            set tname to (name of t) as string
        end try
        set tartist to ""
        try
            set tartist to (artist of t) as string
        end try
        set tdur to "0"
        try
            set tdur to (duration of t) as string
        end try
        set tpos to "0"
        try
            set tpos to (player position) as string
        end try
        return stateName & s & tid & s & tname & s & tartist & s & tdur & s & tpos
    else
        return "stopped"
    end if
end tell
""")!

let posScript = NSAppleScript(source: """
tell application "Music"
    try
        return (player position) as string
    on error
        return "0"
    end try
end tell
""")!

let artScript = NSAppleScript(source: """
tell application "Music"
    try
        if (count of artworks of current track) > 0 then
            return raw data of artwork 1 of current track
        end if
    end try
    return ""
end tell
""")!

let playPauseScript = NSAppleScript(source: "tell application \"Music\" to playpause")!
let nextScript = NSAppleScript(source: "tell application \"Music\" to next track")!
let prevScript = NSAppleScript(source: "tell application \"Music\" to previous track")!
let getVolumeScript = NSAppleScript(source: """
tell application "Music"
    try
        return (sound volume) as integer
    on error
        return "-1"
    end try
end tell
""")!

let playlistsScript = NSAppleScript(source: """
tell application "Music"
    set pls to user playlists
    set n to count of pls
    if n is 0 then return ""
    set s to character id 31
    if n is 1 then
        set p to item 1 of pls
        set cls to (class of p) as string
        if cls does not contain "folder" then
            return ((persistent ID of p) as string) & s & ((name of p) as string)
        end if
        return ""
    end if
    set pids to persistent ID of user playlists
    set pnames to name of user playlists
    set pclasses to class of user playlists
    set outList to {}
    repeat with i from 1 to count of pids
        set cls to (item i of pclasses) as string
        if cls does not contain "folder" then
            set end of outList to ((item i of pids) as string) & s & ((item i of pnames) as string)
        end if
    end repeat
    set AppleScript's text item delimiters to linefeed
    return outList as string
end tell
""")!

let albumsScript = NSAppleScript(source: """
tell application "Music"
    set lib to library playlist 1
    set n to count of tracks of lib
    if n is 0 then return ""
    set s to character id 31
    if n is 1 then
        set t to track 1 of lib
        set al to (album of t) as string
        if al is "" then return ""
        set ar to (album artist of t) as string
        if ar is "" then set ar to (artist of t) as string
        return al & s & ar
    end if
    set albs to album of tracks of lib
    set aarts to album artist of tracks of lib
    set tarts to artist of tracks of lib
    set outList to {}
    repeat with i from 1 to count of albs
        set al to (item i of albs) as string
        if al is not "" then
            set ar to (item i of aarts) as string
            if ar is "" then set ar to (item i of tarts) as string
            set end of outList to al & s & ar
        end if
    end repeat
    set AppleScript's text item delimiters to linefeed
    return outList as string
end tell
""")!

let allTracksScript = NSAppleScript(source: """
tell application "Music"
    set lib to library playlist 1
    set n to count of tracks of lib
    if n is 0 then return ""
    set s to character id 31
    if n is 1 then
        set t to track 1 of lib
        return ((persistent ID of t) as string) & s & ((name of t) as string) & s & ((artist of t) as string) & s & ((album of t) as string) & s & ((duration of t) as string)
    end if
    set tids to persistent ID of tracks of lib
    set tnames to name of tracks of lib
    set tarts to artist of tracks of lib
    set talbs to album of tracks of lib
    set tdurs to duration of tracks of lib
    set outList to {}
    repeat with i from 1 to count of tids
        set end of outList to ((item i of tids) as string) & s & ((item i of tnames) as string) & s & ((item i of tarts) as string) & s & ((item i of talbs) as string) & s & ((item i of tdurs) as string)
    end repeat
    set AppleScript's text item delimiters to linefeed
    return outList as string
end tell
""")!

// ALL NSAppleScript calls MUST run on DispatchQueue.main (NSAppleScript/OSA is not thread-safe!).
// Pure CoreGraphics PNG scaling runs off-main on artworkEncodeQueue.
let artworkEncodeQueue = DispatchQueue(label: "apple-music-hud.art-encode", qos: .utility)

var currentTrackKey = ""
var lastArtTrackKey = ""
var artworkGeneration: Int = 0
var artworkCache: [String: Data] = [:]
var artworkCacheOrder: [String] = []
let maxArtworkCache = 20
var pendingVolume: Int? = nil
var volumeFlushScheduled = false
var albumTrackIdsCache: [String: [String]] = [:]
var albumQueue: [String] = []
var albumQueueIndex: Int = -1
var pendingStateSync: DispatchWorkItem? = nil

func normalizePersistentId(_ raw: Any?) -> String {
    if let num = raw as? NSNumber {
        let bits = UInt64(bitPattern: num.int64Value)
        return String(format: "%016llX", bits)
    }
    if let str = raw as? String {
        let trimmed = str.trimmingCharacters(in: .whitespacesAndNewlines)
        if let signed = Int64(trimmed) {
            return String(format: "%016llX", UInt64(bitPattern: signed))
        }
        return sanitize(trimmed).uppercased()
    }
    return ""
}

func scheduleStateSync(delay: Double = 0.25) {
    dispatchPrecondition(condition: .onQueue(.main))
    pendingStateSync?.cancel()
    let item = DispatchWorkItem {
        pendingStateSync = nil
        queryCurrentState(includeVolume: false)
    }
    pendingStateSync = item
    DispatchQueue.main.asyncAfter(deadline: .now() + delay, execute: item)
}

func emitVolume() {
    dispatchPrecondition(condition: .onQueue(.main))
    guard isMusicRunning() else { return }
    var err: NSDictionary?
    let res = getVolumeScript.executeAndReturnError(&err)
    guard err == nil else { return }
    let vol = Int(res.int32Value)
    if vol >= 0 && vol <= 100 {
        emit("vol" + sep + String(vol))
    }
}

func setVolumeCoalesced(_ raw: Int) {
    dispatchPrecondition(condition: .onQueue(.main))
    guard isMusicRunning() else { return }
    pendingVolume = max(0, min(100, raw))
    guard !volumeFlushScheduled else { return }
    volumeFlushScheduled = true
    DispatchQueue.main.asyncAfter(deadline: .now() + 0.03) {
        volumeFlushScheduled = false
        guard let target = pendingVolume else { return }
        pendingVolume = nil
        guard isMusicRunning() else { return }
        let script = NSAppleScript(source: "tell application \"Music\" to set sound volume to \(target)")
        var err: NSDictionary?
        script?.executeAndReturnError(&err)
    }
}

func seekTo(_ rawSeconds: Double) {
    dispatchPrecondition(condition: .onQueue(.main))
    guard isMusicRunning(), rawSeconds.isFinite else { return }
    let clamped = max(0.0, rawSeconds)
    let formatted = String(format: "%.3f", clamped)
    let script = NSAppleScript(source: "tell application \"Music\" to set player position to \(formatted)")
    var err: NSDictionary?
    script?.executeAndReturnError(&err)
    scheduleStateSync(delay: 0.15)
}

struct LibArtReq {
    let playlistId: String
    let trackId: String
    let artKey: String
}
var libArtCache: [String: String] = [:]
var libArtCacheOrder: [String] = []
let maxLibArtCache = 64
var libArtPending: [LibArtReq] = []
var libArtInFlight = false

func escapeAppleScript(_ s: String) -> String {
    return s.replacingOccurrences(of: "\\", with: "\\\\")
        .replacingOccurrences(of: "\"", with: "\\\"")
}

func sanitize(_ s: String) -> String {
    return s.replacingOccurrences(of: "\n", with: " ")
        .replacingOccurrences(of: "\r", with: " ")
        .replacingOccurrences(of: sep, with: " ")
}

func safeHexId(_ s: String) -> String {
    return String(s.filter { $0.isHexDigit })
}

func fetchPlaylists() {
    dispatchPrecondition(condition: .onQueue(.main))
    guard isMusicRunning() else {
        emit("pl_closed")
        return
    }
    var err: NSDictionary?
    let res = playlistsScript.executeAndReturnError(&err)
    emit("pl_begin")
    if err == nil, let str = res.stringValue, !str.isEmpty {
        for rawLine in str.components(separatedBy: "\n") {
            let parts = rawLine.components(separatedBy: sep)
            if parts.count >= 2 {
                let pid = safeHexId(parts[0])
                let name = sanitize(parts[1])
                if !pid.isEmpty && !name.isEmpty {
                    emit(["pl", pid, name].joined(separator: sep))
                }
            }
        }
    }
    emit("pl_end")
}

func fetchTracks(playlistId rawId: String) {
    dispatchPrecondition(condition: .onQueue(.main))
    let pid = safeHexId(rawId)
    guard !pid.isEmpty else { return }
    guard isMusicRunning() else {
        emit("pl_closed")
        return
    }
    let src = """
    tell application "Music"
        set pl to first user playlist whose persistent ID is "\(pid)"
        set n to count of tracks of pl
        if n is 0 then return ""
        set s to character id 31
        if n is 1 then
            set t to track 1 of pl
            return ((persistent ID of t) as string) & s & ((name of t) as string) & s & ((artist of t) as string) & s & ((album of t) as string) & s & ((duration of t) as string)
        end if
        set tids to persistent ID of tracks of pl
        set tnames to name of tracks of pl
        set tartists to artist of tracks of pl
        set talbums to album of tracks of pl
        set tdurs to duration of tracks of pl
        set outList to {}
        repeat with i from 1 to count of tids
            set end of outList to ((item i of tids) as string) & s & ((item i of tnames) as string) & s & ((item i of tartists) as string) & s & ((item i of talbums) as string) & s & ((item i of tdurs) as string)
        end repeat
        set AppleScript's text item delimiters to linefeed
        return outList as string
    end tell
    """
    var err: NSDictionary?
    let script = NSAppleScript(source: src)
    let res = script?.executeAndReturnError(&err)
    emit(["tr_begin", pid].joined(separator: sep))
    if err == nil, let str = res?.stringValue, !str.isEmpty {
        for rawLine in str.components(separatedBy: "\n") {
            let parts = rawLine.components(separatedBy: sep)
            if parts.count >= 5 {
                let tid = safeHexId(parts[0])
                let title = sanitize(parts[1])
                let artist = sanitize(parts[2])
                let album = sanitize(parts[3])
                let dur = parseDouble(parts[4])
                if !tid.isEmpty && !title.isEmpty {
                    emit(["tr", pid, tid, title, artist, album, String(dur)].joined(separator: sep))
                }
            }
        }
    }
    emit(["tr_end", pid].joined(separator: sep))
}

func fetchAlbums() {
    dispatchPrecondition(condition: .onQueue(.main))
    guard isMusicRunning() else {
        emit("pl_closed")
        return
    }
    var err: NSDictionary?
    let res = albumsScript.executeAndReturnError(&err)
    emit("alb_begin")
    if err == nil, let str = res.stringValue, !str.isEmpty {
        var seen = Set<String>()
        var albums: [(String, String)] = []
        for rawLine in str.components(separatedBy: "\n") {
            let parts = rawLine.components(separatedBy: sep)
            if parts.count >= 2 {
                let name = sanitize(parts[0])
                let artist = sanitize(parts[1])
                if !name.isEmpty && seen.insert(name).inserted {
                    albums.append((name, artist))
                }
            }
        }
        albums.sort { $0.0.localizedCaseInsensitiveCompare($1.0) == .orderedAscending }
        for (name, artist) in albums {
            emit(["alb", name, artist].joined(separator: sep))
        }
    }
    emit("alb_end")
}

func fetchAllTracks() {
    dispatchPrecondition(condition: .onQueue(.main))
    guard isMusicRunning() else {
        emit("pl_closed")
        return
    }
    var err: NSDictionary?
    let res = allTracksScript.executeAndReturnError(&err)
    emit("alltr_begin")
    if err == nil, let str = res.stringValue, !str.isEmpty {
        for rawLine in str.components(separatedBy: "\n") {
            let parts = rawLine.components(separatedBy: sep)
            if parts.count >= 5 {
                let tid = safeHexId(parts[0])
                let title = sanitize(parts[1])
                let artist = sanitize(parts[2])
                let album = sanitize(parts[3])
                let dur = parseDouble(parts[4])
                if !tid.isEmpty && !title.isEmpty {
                    emit(["alltr", tid, title, artist, album, String(dur)].joined(separator: sep))
                }
            }
        }
    }
    emit("alltr_end")
}

func fetchAlbumTracks(albumName rawName: String) {
    dispatchPrecondition(condition: .onQueue(.main))
    let albumName = sanitize(rawName)
    guard !albumName.isEmpty else { return }
    guard isMusicRunning() else {
        emit("pl_closed")
        return
    }
    let esc = escapeAppleScript(albumName)
    let src = """
    tell application "Music"
        set lib to library playlist 1
        set trs to (every track of lib whose album is "\(esc)")
        set n to count of trs
        if n is 0 then return ""
        set s to character id 31
        set outList to {}
        repeat with i from 1 to n
            set t to item i of trs
            set end of outList to ((persistent ID of t) as string) & s & ((name of t) as string) & s & ((artist of t) as string) & s & ((album of t) as string) & s & ((duration of t) as string)
        end repeat
        set AppleScript's text item delimiters to linefeed
        return outList as string
    end tell
    """
    var err: NSDictionary?
    let res = NSAppleScript(source: src)?.executeAndReturnError(&err)
    emit(["atr_begin", albumName].joined(separator: sep))
    var ids: [String] = []
    if err == nil, let str = res?.stringValue, !str.isEmpty {
        for rawLine in str.components(separatedBy: "\n") {
            let parts = rawLine.components(separatedBy: sep)
            if parts.count >= 5 {
                let tid = safeHexId(parts[0])
                let title = sanitize(parts[1])
                let artist = sanitize(parts[2])
                let album = sanitize(parts[3])
                let dur = parseDouble(parts[4])
                if !tid.isEmpty && !title.isEmpty {
                    ids.append(tid)
                    emit(["atr", albumName, tid, title, artist, album, String(dur)].joined(separator: sep))
                }
            }
        }
    }
    if !ids.isEmpty {
        albumTrackIdsCache[albumName] = ids
    }
    emit(["atr_end", albumName].joined(separator: sep))
}

func fetchAlbumTrackIdsSync(_ albumName: String) -> [String] {
    if let cached = albumTrackIdsCache[albumName], !cached.isEmpty {
        return cached
    }
    let esc = escapeAppleScript(albumName)
    let src = """
    tell application "Music"
        set trs to (every track of library playlist 1 whose album is "\(esc)")
        set outList to {}
        repeat with t in trs
            set end of outList to (persistent ID of t) as string
        end repeat
        set AppleScript's text item delimiters to linefeed
        return outList as string
    end tell
    """
    var err: NSDictionary?
    let res = NSAppleScript(source: src)?.executeAndReturnError(&err)
    var ids: [String] = []
    if err == nil, let str = res?.stringValue, !str.isEmpty {
        for rawLine in str.components(separatedBy: "\n") {
            let tid = safeHexId(rawLine)
            if !tid.isEmpty {
                ids.append(tid)
            }
        }
    }
    if !ids.isEmpty {
        albumTrackIdsCache[albumName] = ids
    }
    return ids
}

func playLibraryTrackById(_ tid: String) {
    dispatchPrecondition(condition: .onQueue(.main))
    guard !tid.isEmpty, isMusicRunning() else { return }
    let src = """
    tell application "Music"
        play (first track of library playlist 1 whose persistent ID is "\(tid)")
    end tell
    """
    var err: NSDictionary?
    NSAppleScript(source: src)?.executeAndReturnError(&err)
    scheduleStateSync(delay: 0.25)
}

func playAlbum(albumName rawName: String, shuffle: Bool) {
    dispatchPrecondition(condition: .onQueue(.main))
    let albumName = sanitize(rawName)
    guard !albumName.isEmpty, isMusicRunning() else { return }
    var ids = fetchAlbumTrackIdsSync(albumName)
    if ids.isEmpty {
        return
    }
    if shuffle {
        ids.shuffle()
    }
    albumQueue = ids
    albumQueueIndex = 0
    playLibraryTrackById(ids[0])
}

func playLibraryTrack(trackId rawTid: String, albumName rawAlbum: String = "") {
    dispatchPrecondition(condition: .onQueue(.main))
    let tid = safeHexId(rawTid)
    guard !tid.isEmpty, isMusicRunning() else { return }
    let albumName = sanitize(rawAlbum)
    if !albumName.isEmpty {
        let ids = fetchAlbumTrackIdsSync(albumName)
        if !ids.isEmpty, let idx = ids.firstIndex(of: tid) {
            albumQueue = ids
            albumQueueIndex = idx
        } else {
            albumQueue = []
            albumQueueIndex = -1
        }
    } else {
        albumQueue = []
        albumQueueIndex = -1
    }
    playLibraryTrackById(tid)
}

func libArtCachePut(_ key: String, _ b64: String) {
    if libArtCache[key] == nil {
        libArtCacheOrder.append(key)
        if libArtCacheOrder.count > maxLibArtCache {
            let oldest = libArtCacheOrder.removeFirst()
            libArtCache.removeValue(forKey: oldest)
        }
    }
    libArtCache[key] = b64
}

func enqueueTrackArtwork(playlistId rawPid: String, trackId rawTid: String, artKey rawKey: String) {
    dispatchPrecondition(condition: .onQueue(.main))
    let key = sanitize(rawKey)
    let tid = safeHexId(rawTid)
    let pid = safeHexId(rawPid)
    guard !key.isEmpty, !tid.isEmpty else { return }

    if let cached = libArtCache[key] {
        emit(["libart", key, cached].joined(separator: sep))
        return
    }
    if libArtPending.contains(where: { $0.artKey == key }) {
        return
    }
    // Cap queue to 10 most recent visible rows so fast scrolling never builds backlog
    if libArtPending.count >= 10 {
        libArtPending.removeFirst()
    }
    libArtPending.append(LibArtReq(playlistId: pid, trackId: tid, artKey: key))
    processNextLibArt()
}

func processNextLibArt() {
    dispatchPrecondition(condition: .onQueue(.main))
    guard !libArtInFlight, !libArtPending.isEmpty else { return }
    guard isMusicRunning() else {
        libArtPending.removeAll()
        return
    }
    libArtInFlight = true
    let req = libArtPending.removeFirst()

    if let cached = libArtCache[req.artKey] {
        emit(["libart", req.artKey, cached].joined(separator: sep))
        libArtInFlight = false
        processNextLibArt()
        return
    }

    let lookupLine = req.playlistId.isEmpty
        ? "set t to first track of library playlist 1 whose persistent ID is \"\(req.trackId)\""
        : "set t to first track of (first user playlist whose persistent ID is \"\(req.playlistId)\") whose persistent ID is \"\(req.trackId)\""
    let src = """
    tell application "Music"
        try
            \(lookupLine)
            if (count of artworks of t) > 0 then
                return raw data of artwork 1 of t
            end if
        end try
        return ""
    end tell
    """
    var err: NSDictionary?
    let res = NSAppleScript(source: src)?.executeAndReturnError(&err)
    let rawData = res?.data ?? Data()
    if err != nil || rawData.count <= 16 {
        emit(["nolibart", req.artKey].joined(separator: sep))
        DispatchQueue.main.asyncAfter(deadline: .now() + 0.015) {
            libArtInFlight = false
            processNextLibArt()
        }
        return
    }

    artworkEncodeQueue.async {
        let pngData = encodeScaledPng(rawData, size: 48)
        let b64 = pngData?.base64EncodedString()
        DispatchQueue.main.async {
            if let b64 = b64, !b64.isEmpty {
                libArtCachePut(req.artKey, b64)
                emit(["libart", req.artKey, b64].joined(separator: sep))
            } else {
                emit(["nolibart", req.artKey].joined(separator: sep))
            }
            DispatchQueue.main.asyncAfter(deadline: .now() + 0.015) {
                libArtInFlight = false
                processNextLibArt()
            }
        }
    }
}

func playPlaylist(id rawId: String, shuffle: Bool) {
    dispatchPrecondition(condition: .onQueue(.main))
    let pid = safeHexId(rawId)
    guard !pid.isEmpty, isMusicRunning() else { return }
    albumQueue = []
    albumQueueIndex = -1
    let shuffleLine = shuffle ? "set shuffle enabled to true" : "set shuffle enabled to false"
    let src = """
    tell application "Music"
        \(shuffleLine)
        play (first user playlist whose persistent ID is "\(pid)")
    end tell
    """
    var err: NSDictionary?
    NSAppleScript(source: src)?.executeAndReturnError(&err)
    scheduleStateSync(delay: 0.25)
}

func playTrack(playlistId rawPid: String, trackId rawTid: String) {
    dispatchPrecondition(condition: .onQueue(.main))
    let pid = safeHexId(rawPid)
    let tid = safeHexId(rawTid)
    guard !pid.isEmpty, !tid.isEmpty, isMusicRunning() else { return }
    albumQueue = []
    albumQueueIndex = -1
    let src = """
    tell application "Music"
        set pl to first user playlist whose persistent ID is "\(pid)"
        play (first track of pl whose persistent ID is "\(tid)")
    end tell
    """
    var err: NSDictionary?
    NSAppleScript(source: src)?.executeAndReturnError(&err)
}

func launchMusicApp() {
    dispatchPrecondition(condition: .onQueue(.main))
    if isMusicRunning() {
        queryCurrentState()
        fetchPlaylists()
        return
    }
    guard let appUrl = NSWorkspace.shared.urlForApplication(withBundleIdentifier: "com.apple.Music") else {
        emit("pl_closed")
        return
    }
    let conf = NSWorkspace.OpenConfiguration()
    conf.activates = false
    conf.hides = true
    NSWorkspace.shared.openApplication(at: appUrl, configuration: conf) { _, _ in
        DispatchQueue.main.asyncAfter(deadline: .now() + 1.2) {
            queryCurrentState()
            fetchPlaylists()
        }
    }
}

func parseDouble(_ s: String?) -> Double {
    guard let raw = s?.trimmingCharacters(in: .whitespacesAndNewlines), !raw.isEmpty else {
        return 0.0
    }
    return Double(raw.replacingOccurrences(of: ",", with: ".")) ?? 0.0
}

func encodeScaledPng(_ rawData: Data, size: Int = 64) -> Data? {
    guard let src = CGImageSourceCreateWithData(rawData as CFData, nil),
          let img = CGImageSourceCreateImageAtIndex(src, 0, nil) else {
        return nil
    }
    let colorSpace = CGColorSpaceCreateDeviceRGB()
    guard let ctx = CGContext(
        data: nil,
        width: size,
        height: size,
        bitsPerComponent: 8,
        bytesPerRow: 0,
        space: colorSpace,
        bitmapInfo: CGImageAlphaInfo.premultipliedLast.rawValue
    ) else {
        return nil
    }
    ctx.interpolationQuality = .high
    ctx.draw(img, in: CGRect(x: 0, y: 0, width: size, height: size))
    guard let scaled = ctx.makeImage() else {
        return nil
    }
    let outData = NSMutableData()
    guard let dest = CGImageDestinationCreateWithData(outData, UTType.png.identifier as CFString, 1, nil) else {
        return nil
    }
    CGImageDestinationAddImage(dest, scaled, nil)
    guard CGImageDestinationFinalize(dest) else {
        return nil
    }
    return outData as Data
}

func cachePut(_ key: String, _ png: Data) {
    if artworkCache[key] == nil {
        artworkCacheOrder.append(key)
        if artworkCacheOrder.count > maxArtworkCache {
            let oldest = artworkCacheOrder.removeFirst()
            artworkCache.removeValue(forKey: oldest)
        }
    }
    artworkCache[key] = png
}

func scheduleArtworkFetch(trackKey: String) {
    dispatchPrecondition(condition: .onQueue(.main))
    if trackKey == lastArtTrackKey {
        return
    }
    lastArtTrackKey = trackKey
    artworkGeneration += 1
    let gen = artworkGeneration

    // Instant cache hit (e.g. pressing Previous / replaying recent track)
    if let cachedPng = artworkCache[trackKey] {
        if (try? cachedPng.write(to: URL(fileURLWithPath: artPngPath), options: .atomic)) != nil {
            emit("art" + sep + trackKey)
            return
        }
    }

    // Small 80ms debounce so rapid skipping (next, next, next) only queries artwork for the final track
    DispatchQueue.main.asyncAfter(deadline: .now() + 0.08) {
        guard gen == artworkGeneration, isMusicRunning() else { return }
        var err: NSDictionary?
        let res = artScript.executeAndReturnError(&err)
        let rawData = res.data
        guard err == nil, rawData.count > 16 else {
            emit("noart" + sep + trackKey)
            return
        }
        artworkEncodeQueue.async {
            guard let pngData = encodeScaledPng(rawData) else {
                emit("noart" + sep + trackKey)
                return
            }
            DispatchQueue.main.async {
                cachePut(trackKey, pngData)
                guard gen == artworkGeneration else { return }
                if (try? pngData.write(to: URL(fileURLWithPath: artPngPath), options: .atomic)) != nil {
                    emit("art" + sep + trackKey)
                } else {
                    emit("noart" + sep + trackKey)
                }
            }
        }
    }
}

func queryCurrentState(includeVolume: Bool = true) {
    dispatchPrecondition(condition: .onQueue(.main))
    guard isMusicRunning() else {
        currentTrackKey = ""
        lastArtTrackKey = ""
        emit("stopped")
        return
    }
    var err: NSDictionary?
    let res = initScript.executeAndReturnError(&err)
    guard err == nil, let str = res.stringValue, !str.isEmpty else {
        return
    }
    let parts = str.components(separatedBy: sep)
    if parts.count >= 6 && (parts[0] == "playing" || parts[0] == "paused") && !parts[2].isEmpty {
        let tid = parts[1].trimmingCharacters(in: .whitespacesAndNewlines).uppercased()
        let title = sanitize(parts[2])
        let artist = sanitize(parts[3])
        let dur = parseDouble(parts[4])
        let pos = parseDouble(parts[5])
        let trackKey = tid.isEmpty ? (title + "|" + artist) : tid
        currentTrackKey = trackKey
        emit([parts[0], trackKey, title, artist, String(dur), String(pos)].joined(separator: sep))
        scheduleArtworkFetch(trackKey: trackKey)
    } else {
        currentTrackKey = ""
        lastArtTrackKey = ""
        emit("stopped")
    }
    if includeVolume {
        emitVolume()
    }
}

// Observe Music.app playerInfo events on main queue (0% CPU when idle, <1ms metadata emit!)
DistributedNotificationCenter.default().addObserver(
    forName: NSNotification.Name("com.apple.Music.playerInfo"),
    object: nil,
    queue: .main
) { notification in
    let info = notification.userInfo ?? [:]
    let rawState = (info["Player State"] as? String ?? "").lowercased()
    if rawState != "playing" && rawState != "paused" {
        currentTrackKey = ""
        lastArtTrackKey = ""
        artworkGeneration += 1
        emit("stopped")
        return
    }
    let title = sanitize(info["Name"] as? String ?? "")
    if title.isEmpty {
        emit("stopped")
        return
    }
    let artist = sanitize(info["Artist"] as? String ?? "")
    let totalMs = (info["Total Time"] as? NSNumber)?.doubleValue ?? 0.0
    let durationSec = totalMs / 1000.0
    let persistentId = normalizePersistentId(info["PersistentID"])
    let trackKey = persistentId.isEmpty ? (title + "|" + artist) : persistentId

    let isSameTrack = (trackKey == currentTrackKey)
    currentTrackKey = trackKey

    // 1. Emit metadata immediately (<1ms)
    let initialPos = isSameTrack ? "-1" : "0"
    emit([rawState, trackKey, title, artist, String(durationSec), initialPos].joined(separator: sep))

    // 2. Sync exact player position shortly after transition so Music.app has updated player position
    DispatchQueue.main.asyncAfter(deadline: .now() + 0.15) {
        guard trackKey == currentTrackKey, isMusicRunning() else { return }
        var err: NSDictionary?
        let posRes = posScript.executeAndReturnError(&err)
        if err == nil {
            let pos = parseDouble(posRes.stringValue)
            emit(["pos", trackKey, String(pos)].joined(separator: sep))
        }
    }

    // 3. Debounced artwork fetch + off-main PNG scaling
    scheduleArtworkFetch(trackKey: trackKey)
}

// Observe Music.app termination
NSWorkspace.shared.notificationCenter.addObserver(
    forName: NSWorkspace.didTerminateApplicationNotification,
    object: nil,
    queue: .main
) { notification in
    if let app = notification.userInfo?[NSWorkspace.applicationUserInfoKey] as? NSRunningApplication,
       app.bundleIdentifier == "com.apple.Music" {
        currentTrackKey = ""
        lastArtTrackKey = ""
        artworkGeneration += 1
        emit("stopped")
    }
}

// Read commands from stdin; dispatch AppleScript execution to main queue (100% thread-safe)
DispatchQueue.global(qos: .userInteractive).async {
    while let line = readLine() {
        let cmd = line.trimmingCharacters(in: .whitespacesAndNewlines)
        if cmd.isEmpty { continue }
        DispatchQueue.main.async {
            let parts = cmd.components(separatedBy: sep)
            let op = parts[0]
            switch op {
            case "sync":
                queryCurrentState()
            case "playpause":
                var err: NSDictionary?
                playPauseScript.executeAndReturnError(&err)
            case "next":
                guard isMusicRunning() else { return }
                if !albumQueue.isEmpty && albumQueueIndex >= 0 {
                    albumQueueIndex = (albumQueueIndex + 1) % albumQueue.count
                    playLibraryTrackById(albumQueue[albumQueueIndex])
                } else {
                    var err: NSDictionary?
                    nextScript.executeAndReturnError(&err)
                    scheduleStateSync(delay: 0.25)
                }
            case "prev":
                guard isMusicRunning() else { return }
                if !albumQueue.isEmpty && albumQueueIndex >= 0 {
                    var posErr: NSDictionary?
                    let posRes = posScript.executeAndReturnError(&posErr)
                    let pos = posErr == nil ? parseDouble(posRes.stringValue) : 0.0
                    if pos > 3.0 {
                        let rewind = NSAppleScript(source: "tell application \"Music\" to set player position to 0")
                        var rErr: NSDictionary?
                        rewind?.executeAndReturnError(&rErr)
                        scheduleStateSync(delay: 0.2)
                    } else {
                        albumQueueIndex = albumQueueIndex > 0 ? albumQueueIndex - 1 : albumQueue.count - 1
                        playLibraryTrackById(albumQueue[albumQueueIndex])
                    }
                } else {
                    var err: NSDictionary?
                    prevScript.executeAndReturnError(&err)
                    scheduleStateSync(delay: 0.25)
                }
            case "launch":
                launchMusicApp()
            case "playlists":
                fetchPlaylists()
            case "tracks":
                if parts.count >= 2 {
                    fetchTracks(playlistId: parts[1])
                }
            case "play_playlist":
                if parts.count >= 2 {
                    playPlaylist(id: parts[1], shuffle: false)
                }
            case "play_playlist_shuffle":
                if parts.count >= 2 {
                    playPlaylist(id: parts[1], shuffle: true)
                }
            case "play_track":
                if parts.count >= 3 {
                    playTrack(playlistId: parts[1], trackId: parts[2])
                }
            case "albums":
                fetchAlbums()
            case "all_tracks":
                fetchAllTracks()
            case "album_tracks":
                if parts.count >= 2 {
                    fetchAlbumTracks(albumName: parts[1])
                }
            case "play_album":
                if parts.count >= 2 {
                    playAlbum(albumName: parts[1], shuffle: false)
                }
            case "play_album_shuffle":
                if parts.count >= 2 {
                    playAlbum(albumName: parts[1], shuffle: true)
                }
            case "play_lib_track":
                if parts.count >= 2 {
                    let alb = parts.count >= 3 ? parts[2] : ""
                    playLibraryTrack(trackId: parts[1], albumName: alb)
                }
            case "track_art":
                if parts.count >= 4 {
                    enqueueTrackArtwork(playlistId: parts[1], trackId: parts[2], artKey: parts[3])
                }
            case "get_volume":
                emitVolume()
            case "set_volume":
                if parts.count >= 2, let vol = Int(parts[1]) {
                    setVolumeCoalesced(vol)
                }
            case "seek":
                if parts.count >= 2 {
                    seekTo(parseDouble(parts[1]))
                }
            default:
                break
            }
        }
    }
    exit(0)
}

// Pre-compile scripts once on main queue and query initial state
DispatchQueue.main.async {
    var err: NSDictionary?
    _ = playPauseScript.compileAndReturnError(&err)
    _ = nextScript.compileAndReturnError(&err)
    _ = prevScript.compileAndReturnError(&err)
    _ = posScript.compileAndReturnError(&err)
    _ = getVolumeScript.compileAndReturnError(&err)
    _ = playlistsScript.compileAndReturnError(&err)
    _ = albumsScript.compileAndReturnError(&err)
    _ = allTracksScript.compileAndReturnError(&err)
    queryCurrentState()
}

RunLoop.main.run()
