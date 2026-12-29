package main

import (
	"bufio"
	"bytes"
	"encoding/base64"
	"fmt"
	"image"
	"image/draw"
	_ "image/jpeg"
	"image/png"
	"io"
	"math"
	"net/http"
	"net/url"
	"os"
	"path/filepath"
	"strconv"
	"strings"
	"sync"
	"time"

	"github.com/godbus/dbus/v5"
	_ "golang.org/x/image/webp"
)

const (
	unitSep        = "\u001F"
	mprisPrefix    = "org.mpris.MediaPlayer2."
	mprisPath      = dbus.ObjectPath("/org/mpris/MediaPlayer2")
	mprisPlayerIface = "org.mpris.MediaPlayer2.Player"
	propsIface     = "org.freedesktop.DBus.Properties"
	maxArtBytes    = 5 << 20
	artSize        = 64
	artCacheLimit  = 16
)

type playerSnapshot struct {
	busName  string
	status   string // "Playing", "Paused", "Stopped"
	trackKey string
	title    string
	artist   string
	duration float64
	position float64
	artURL   string
	volume   int // -1 if unavailable
}

type helper struct {
	conn       *dbus.Conn
	artPngPath string
	httpClient *http.Client

	outMu sync.Mutex
	out   io.Writer

	stateMu        sync.Mutex
	activeBus      string
	lastTrackKey   string
	lastArtKey     string
	lastArtURL     string
	lastEmittedKey string
	lastStatus     string
	artCache       map[string][]byte
	artCacheOrder  []string
}

func newHelper(conn *dbus.Conn, artPngPath string, out io.Writer) *helper {
	return &helper{
		conn:       conn,
		artPngPath: artPngPath,
		httpClient: &http.Client{Timeout: 5 * time.Second},
		out:        out,
		artCache:   make(map[string][]byte, artCacheLimit),
	}
}

func (h *helper) emit(line string) {
	h.outMu.Lock()
	defer h.outMu.Unlock()
	_, _ = io.WriteString(h.out, line+"\n")
}

func sanitize(s string) string {
	s = strings.ReplaceAll(s, unitSep, " ")
	s = strings.ReplaceAll(s, "\r", " ")
	s = strings.ReplaceAll(s, "\n", " ")
	return strings.TrimSpace(s)
}

func formatFloat(v float64) string {
	if math.IsNaN(v) || math.IsInf(v, 0) || v < 0 {
		return "0"
	}
	return strconv.FormatFloat(v, 'f', 3, 64)
}

func parseMetadata(busName string, meta map[string]dbus.Variant) (trackKey, title, artist string, duration float64, artURL string) {
	if meta == nil {
		return "", "", "", 0, ""
	}
	if v, ok := meta["xesam:title"]; ok {
		if s, ok := v.Value().(string); ok {
			title = sanitize(s)
		}
	}
	if v, ok := meta["xesam:artist"]; ok {
		switch a := v.Value().(type) {
		case []string:
			artist = sanitize(strings.Join(a, ", "))
		case string:
			artist = sanitize(a)
		}
	}
	if v, ok := meta["mpris:length"]; ok {
		switch l := v.Value().(type) {
		case int64:
			duration = float64(l) / 1_000_000.0
		case uint64:
			duration = float64(l) / 1_000_000.0
		case int32:
			duration = float64(l) / 1_000_000.0
		case float64:
			duration = l / 1_000_000.0
		}
	}
	if v, ok := meta["mpris:artUrl"]; ok {
		if s, ok := v.Value().(string); ok {
			artURL = strings.TrimSpace(s)
		}
	}
	var rawID string
	if v, ok := meta["mpris:trackid"]; ok {
		switch id := v.Value().(type) {
		case dbus.ObjectPath:
			rawID = string(id)
		case string:
			rawID = id
		}
	}
	rawID = sanitize(rawID)
	if title == "" {
		return "", "", artist, duration, artURL
	}
	if rawID != "" && rawID != "/org/mpris/MediaPlayer2/TrackList/NoTrack" {
		trackKey = sanitize(busName) + ":" + rawID + ":" + title
	} else {
		trackKey = sanitize(busName) + ":" + title + ":" + artist
	}
	return trackKey, title, artist, duration, artURL
}

func (h *helper) listPlayers() []string {
	var names []string
	if err := h.conn.BusObject().Call("org.freedesktop.DBus.ListNames", 0).Store(&names); err != nil {
		return nil
	}
	var players []string
	for _, n := range names {
		if strings.HasPrefix(n, mprisPrefix) {
			players = append(players, n)
		}
	}
	return players
}

func (h *helper) queryPlayer(busName string) (playerSnapshot, bool) {
	obj := h.conn.Object(busName, mprisPath)
	var props map[string]dbus.Variant
	if err := obj.Call(propsIface+".GetAll", 0, mprisPlayerIface).Store(&props); err != nil {
		return playerSnapshot{}, false
	}

	snap := playerSnapshot{
		busName: busName,
		status:  "Stopped",
		volume:  -1,
	}
	if v, ok := props["PlaybackStatus"]; ok {
		if s, ok := v.Value().(string); ok {
			snap.status = s
		}
	}
	if v, ok := props["Metadata"]; ok {
		if meta, ok := v.Value().(map[string]dbus.Variant); ok {
			snap.trackKey, snap.title, snap.artist, snap.duration, snap.artURL = parseMetadata(busName, meta)
		}
	}
	if v, ok := props["Position"]; ok {
		switch p := v.Value().(type) {
		case int64:
			snap.position = float64(p) / 1_000_000.0
		case uint64:
			snap.position = float64(p) / 1_000_000.0
		}
	}
	if v, ok := props["Volume"]; ok {
		if f, ok := v.Value().(float64); ok && !math.IsNaN(f) {
			vol := int(math.Round(math.Max(0, math.Min(1, f)) * 100.0))
			snap.volume = vol
		}
	}
	return snap, true
}

func selectBestSnapshot(snaps []playerSnapshot, preferredBus string) (playerSnapshot, bool) {
	if len(snaps) == 0 {
		return playerSnapshot{}, false
	}
	// 1. Prefer preferredBus if it is actively playing
	for _, s := range snaps {
		if s.busName == preferredBus && s.status == "Playing" && s.title != "" {
			return s, true
		}
	}
	// 2. Any actively playing player
	for _, s := range snaps {
		if s.status == "Playing" && s.title != "" {
			return s, true
		}
	}
	// 3. Preferred bus if paused with a track
	for _, s := range snaps {
		if s.busName == preferredBus && s.status == "Paused" && s.title != "" {
			return s, true
		}
	}
	// 4. Any paused player with a track
	for _, s := range snaps {
		if s.status == "Paused" && s.title != "" {
			return s, true
		}
	}
	return playerSnapshot{}, false
}

func (h *helper) syncState() {
	players := h.listPlayers()
	var snaps []playerSnapshot
	for _, p := range players {
		if snap, ok := h.queryPlayer(p); ok {
			snaps = append(snaps, snap)
		}
	}

	h.stateMu.Lock()
	preferred := h.activeBus
	h.stateMu.Unlock()

	best, ok := selectBestSnapshot(snaps, preferred)
	if !ok {
		h.stateMu.Lock()
		wasActive := h.lastStatus != "" && h.lastStatus != "stopped"
		h.lastStatus = "stopped"
		h.lastTrackKey = ""
		h.stateMu.Unlock()
		if wasActive {
			h.emit("stopped")
		}
		return
	}

	kind := "paused"
	if best.status == "Playing" {
		kind = "playing"
	}

	h.stateMu.Lock()
	h.activeBus = best.busName
	needArt := best.trackKey != h.lastArtKey || best.artURL != h.lastArtURL
	h.lastTrackKey = best.trackKey
	h.lastStatus = kind
	if needArt {
		h.lastArtKey = best.trackKey
		h.lastArtURL = best.artURL
	}
	h.stateMu.Unlock()

	h.emit(strings.Join([]string{
		kind,
		best.trackKey,
		best.title,
		best.artist,
		formatFloat(best.duration),
		formatFloat(best.position),
	}, unitSep))

	if best.volume >= 0 {
		h.emit("vol" + unitSep + strconv.Itoa(best.volume))
	}
	if needArt {
		go h.fetchAndEmitArtwork(best.trackKey, best.artURL)
	}
}

func (h *helper) activePlayerBus() string {
	h.stateMu.Lock()
	bus := h.activeBus
	h.stateMu.Unlock()
	if bus != "" {
		return bus
	}
	players := h.listPlayers()
	if len(players) > 0 {
		return players[0]
	}
	return ""
}

func (h *helper) callPlayerMethod(method string) {
	bus := h.activePlayerBus()
	if bus == "" {
		return
	}
	obj := h.conn.Object(bus, mprisPath)
	_ = obj.Call(mprisPlayerIface+"."+method, 0).Err
}

func (h *helper) emitVolume() {
	bus := h.activePlayerBus()
	if bus == "" {
		return
	}
	if snap, ok := h.queryPlayer(bus); ok && snap.volume >= 0 {
		h.emit("vol" + unitSep + strconv.Itoa(snap.volume))
	}
}

func (h *helper) setVolume(raw int) {
	bus := h.activePlayerBus()
	if bus == "" {
		return
	}
	clamped := math.Max(0, math.Min(100, float64(raw))) / 100.0
	obj := h.conn.Object(bus, mprisPath)
	_ = obj.SetProperty(mprisPlayerIface+".Volume", dbus.MakeVariant(clamped))
}

func (h *helper) seekTo(seconds float64) {
	if math.IsNaN(seconds) || math.IsInf(seconds, 0) {
		return
	}
	if seconds < 0 {
		seconds = 0
	}
	bus := h.activePlayerBus()
	if bus == "" {
		return
	}
	obj := h.conn.Object(bus, mprisPath)
	var props map[string]dbus.Variant
	if err := obj.Call(propsIface+".GetAll", 0, mprisPlayerIface).Store(&props); err != nil {
		return
	}
	targetMicros := int64(math.Round(seconds * 1_000_000.0))

	var trackPath dbus.ObjectPath
	if v, ok := props["Metadata"]; ok {
		if meta, ok := v.Value().(map[string]dbus.Variant); ok {
			if tid, ok := meta["mpris:trackid"]; ok {
				switch id := tid.Value().(type) {
				case dbus.ObjectPath:
					trackPath = id
				case string:
					if strings.HasPrefix(id, "/") {
						trackPath = dbus.ObjectPath(id)
					}
				}
			}
		}
	}

	if trackPath != "" && trackPath != "/org/mpris/MediaPlayer2/TrackList/NoTrack" {
		if err := obj.Call(mprisPlayerIface+".SetPosition", 0, trackPath, targetMicros).Err; err == nil {
			return
		}
	}

	var curMicros int64
	if v, ok := props["Position"]; ok {
		switch p := v.Value().(type) {
		case int64:
			curMicros = p
		case uint64:
			curMicros = int64(p)
		}
	}
	_ = obj.Call(mprisPlayerIface+".Seek", 0, targetMicros-curMicros).Err
}

func (h *helper) fetchAndEmitArtwork(trackKey, artURL string) {
	if artURL == "" {
		h.emit("noart" + unitSep + trackKey)
		return
	}

	h.stateMu.Lock()
	cached, hit := h.artCache[artURL]
	h.stateMu.Unlock()

	var pngBytes []byte
	if hit {
		pngBytes = cached
	} else {
		raw, err := h.downloadArtwork(artURL)
		if err != nil || len(raw) == 0 {
			h.emit("noart" + unitSep + trackKey)
			return
		}
		pngBytes, err = encodeScaledPNG(raw, artSize)
		if err != nil || len(pngBytes) == 0 {
			h.emit("noart" + unitSep + trackKey)
			return
		}
		h.cachePut(artURL, pngBytes)
	}

	if err := writeAtomic(h.artPngPath, pngBytes); err != nil {
		h.emit("noart" + unitSep + trackKey)
		return
	}
	h.emit("art" + unitSep + trackKey)
}

func (h *helper) cachePut(urlKey string, data []byte) {
	h.stateMu.Lock()
	defer h.stateMu.Unlock()
	if _, exists := h.artCache[urlKey]; !exists {
		if len(h.artCacheOrder) >= artCacheLimit {
			oldest := h.artCacheOrder[0]
			h.artCacheOrder = h.artCacheOrder[1:]
			delete(h.artCache, oldest)
		}
		h.artCacheOrder = append(h.artCacheOrder, urlKey)
	}
	h.artCache[urlKey] = data
}

func (h *helper) downloadArtwork(artURL string) ([]byte, error) {
	if strings.HasPrefix(artURL, "file://") {
		u, err := url.Parse(artURL)
		if err != nil {
			return nil, err
		}
		p, err := url.PathUnescape(u.Path)
		if err != nil {
			p = u.Path
		}
		f, err := os.Open(p)
		if err != nil {
			return nil, err
		}
		defer f.Close()
		return io.ReadAll(io.LimitReader(f, maxArtBytes))
	}
	if strings.HasPrefix(artURL, "data:") {
		idx := strings.Index(artURL, ",")
		if idx < 0 {
			return nil, fmt.Errorf("invalid data uri")
		}
		return base64.StdEncoding.DecodeString(artURL[idx+1:])
	}
	if strings.HasPrefix(artURL, "http://") || strings.HasPrefix(artURL, "https://") {
		resp, err := h.httpClient.Get(artURL)
		if err != nil {
			return nil, err
		}
		defer resp.Body.Close()
		if resp.StatusCode != http.StatusOK {
			return nil, fmt.Errorf("http status %d", resp.StatusCode)
		}
		return io.ReadAll(io.LimitReader(resp.Body, maxArtBytes))
	}
	return nil, fmt.Errorf("unsupported art url scheme")
}

func encodeScaledPNG(raw []byte, size int) ([]byte, error) {
	src, _, err := image.Decode(bytes.NewReader(raw))
	if err != nil {
		return nil, err
	}
	b := src.Bounds()
	w, h := b.Dx(), b.Dy()
	if w <= 0 || h <= 0 {
		return nil, fmt.Errorf("empty image")
	}
	dst := image.NewRGBA(image.Rect(0, 0, size, size))
	if w == size && h == size {
		draw.Draw(dst, dst.Bounds(), src, b.Min, draw.Src)
	} else {
		// Simple box/nearest downscale (zero external resize dependency)
		for y := 0; y < size; y++ {
			sy := b.Min.Y + (y * h / size)
			for x := 0; x < size; x++ {
				sx := b.Min.X + (x * w / size)
				dst.Set(x, y, src.At(sx, sy))
			}
		}
	}
	var buf bytes.Buffer
	if err := png.Encode(&buf, dst); err != nil {
		return nil, err
	}
	return buf.Bytes(), nil
}

func writeAtomic(dest string, data []byte) error {
	dir := filepath.Dir(dest)
	tmp, err := os.CreateTemp(dir, ".art-*.tmp")
	if err != nil {
		return err
	}
	tmpName := tmp.Name()
	if _, err := tmp.Write(data); err != nil {
		_ = tmp.Close()
		_ = os.Remove(tmpName)
		return err
	}
	if err := tmp.Close(); err != nil {
		_ = os.Remove(tmpName)
		return err
	}
	return os.Rename(tmpName, dest)
}

func (h *helper) handleCommand(line string) {
	parts := strings.Split(line, unitSep)
	if len(parts) == 0 {
		return
	}
	switch parts[0] {
	case "sync":
		h.syncState()
	case "playpause":
		h.callPlayerMethod("PlayPause")
	case "next":
		h.callPlayerMethod("Next")
	case "prev":
		h.callPlayerMethod("Previous")
	case "get_volume":
		h.emitVolume()
	case "set_volume":
		if len(parts) >= 2 {
			if vol, err := strconv.Atoi(strings.TrimSpace(parts[1])); err == nil {
				h.setVolume(vol)
			}
		}
	case "seek":
		if len(parts) >= 2 {
			if sec, err := strconv.ParseFloat(strings.TrimSpace(parts[1]), 64); err == nil {
				h.seekTo(sec)
			}
		}
	}
}

func (h *helper) handleSignal(sig *dbus.Signal) {
	if sig == nil {
		return
	}
	switch sig.Name {
	case propsIface + ".PropertiesChanged":
		if len(sig.Body) >= 1 {
			if iface, ok := sig.Body[0].(string); ok && iface == mprisPlayerIface {
				h.syncState()
			}
		}
	case mprisPlayerIface + ".Seeked":
		if len(sig.Body) >= 1 {
			var posSec float64
			switch p := sig.Body[0].(type) {
			case int64:
				posSec = float64(p) / 1_000_000.0
			case uint64:
				posSec = float64(p) / 1_000_000.0
			}
			h.stateMu.Lock()
			tk := h.lastTrackKey
			h.stateMu.Unlock()
			if tk != "" {
				h.emit("pos" + unitSep + tk + unitSep + formatFloat(posSec))
			}
		}
	case "org.freedesktop.DBus.NameOwnerChanged":
		if len(sig.Body) >= 1 {
			if name, ok := sig.Body[0].(string); ok && strings.HasPrefix(name, mprisPrefix) {
				h.syncState()
			}
		}
	}
}

func (h *helper) subscribeSignals() (chan *dbus.Signal, error) {
	if err := h.conn.AddMatchSignal(
		dbus.WithMatchObjectPath(mprisPath),
		dbus.WithMatchInterface(propsIface),
		dbus.WithMatchMember("PropertiesChanged"),
	); err != nil {
		return nil, err
	}
	if err := h.conn.AddMatchSignal(
		dbus.WithMatchObjectPath(mprisPath),
		dbus.WithMatchInterface(mprisPlayerIface),
		dbus.WithMatchMember("Seeked"),
	); err != nil {
		return nil, err
	}
	if err := h.conn.AddMatchSignal(
		dbus.WithMatchInterface("org.freedesktop.DBus"),
		dbus.WithMatchMember("NameOwnerChanged"),
	); err != nil {
		return nil, err
	}
	ch := make(chan *dbus.Signal, 32)
	h.conn.Signal(ch)
	return ch, nil
}

func main() {
	artPath := filepath.Join(os.TempDir(), "apple-music-hud-art.png")
	if len(os.Args) > 1 && strings.TrimSpace(os.Args[1]) != "" {
		artPath = os.Args[1]
	}

	conn, err := dbus.SessionBus()
	if err != nil {
		// Keep process alive only until stdin closes? No, exit non-zero so poller logs it cleanly.
		fmt.Fprintf(os.Stderr, "dbus session connect failed: %v\n", err)
		os.Exit(1)
	}
	defer conn.Close()

	h := newHelper(conn, artPath, os.Stdout)
	sigCh, err := h.subscribeSignals()
	if err != nil {
		fmt.Fprintf(os.Stderr, "dbus subscribe failed: %v\n", err)
		os.Exit(1)
	}

	// Event-driven D-Bus loop (0% CPU in idle)
	go func() {
		for sig := range sigCh {
			h.handleSignal(sig)
		}
	}()

	// Initial state sync
	h.syncState()

	// Blocking stdin command loop; exits cleanly on EOF
	scanner := bufio.NewScanner(os.Stdin)
	for scanner.Scan() {
		h.handleCommand(scanner.Text())
	}
}
