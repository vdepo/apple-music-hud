package main

import (
	"bytes"
	"image"
	"image/color"
	"image/png"
	"os"
	"path/filepath"
	"strings"
	"sync"
	"testing"
	"time"

	"github.com/godbus/dbus/v5"
	"github.com/godbus/dbus/v5/prop"
)

func TestParseMetadata(t *testing.T) {
	meta := map[string]dbus.Variant{
		"xesam:title":   dbus.MakeVariant("Nightcall\nRemix"),
		"xesam:artist":  dbus.MakeVariant([]string{"Kavinsky", "Angèle"}),
		"mpris:length":  dbus.MakeVariant(int64(258_000_000)),
		"mpris:trackid": dbus.MakeVariant(dbus.ObjectPath("/com/spotify/track/123")),
		"mpris:artUrl":  dbus.MakeVariant("https://example.com/art.jpg"),
	}
	key, title, artist, dur, artURL := parseMetadata("org.mpris.MediaPlayer2.spotify", meta)
	if title != "Nightcall Remix" {
		t.Fatalf("unexpected title: %q", title)
	}
	if artist != "Kavinsky, Angèle" {
		t.Fatalf("unexpected artist: %q", artist)
	}
	if dur != 258.0 {
		t.Fatalf("unexpected duration: %v", dur)
	}
	if artURL != "https://example.com/art.jpg" {
		t.Fatalf("unexpected artURL: %q", artURL)
	}
	if !strings.Contains(key, "/com/spotify/track/123") {
		t.Fatalf("unexpected trackKey: %q", key)
	}
}

func TestSelectBestSnapshot(t *testing.T) {
	snaps := []playerSnapshot{
		{busName: "org.mpris.MediaPlayer2.firefox", status: "Paused", title: "Video"},
		{busName: "org.mpris.MediaPlayer2.spotify", status: "Playing", title: "Song"},
	}
	best, ok := selectBestSnapshot(snaps, "org.mpris.MediaPlayer2.firefox")
	if !ok || best.busName != "org.mpris.MediaPlayer2.spotify" {
		t.Fatalf("expected Playing spotify over Paused firefox, got %+v (ok=%v)", best, ok)
	}
}

func TestEncodeScaledPNG(t *testing.T) {
	img := image.NewRGBA(image.Rect(0, 0, 128, 128))
	img.Set(0, 0, color.RGBA{R: 255, G: 0, B: 0, A: 255})
	var raw bytes.Buffer
	if err := png.Encode(&raw, img); err != nil {
		t.Fatal(err)
	}
	scaled, err := encodeScaledPNG(raw.Bytes(), 64)
	if err != nil {
		t.Fatal(err)
	}
	decoded, err := png.Decode(bytes.NewReader(scaled))
	if err != nil {
		t.Fatal(err)
	}
	if decoded.Bounds().Dx() != 64 || decoded.Bounds().Dy() != 64 {
		t.Fatalf("expected 64x64, got %v", decoded.Bounds())
	}
}

type mockPlayer struct {
	mu          sync.Mutex
	playPaused  int
	nextCalled  int
	prevCalled  int
}

func (m *mockPlayer) PlayPause() *dbus.Error {
	m.mu.Lock()
	m.playPaused++
	m.mu.Unlock()
	return nil
}

func (m *mockPlayer) Next() *dbus.Error {
	m.mu.Lock()
	m.nextCalled++
	m.mu.Unlock()
	return nil
}

func (m *mockPlayer) Previous() *dbus.Error {
	m.mu.Lock()
	m.prevCalled++
	m.mu.Unlock()
	return nil
}

func TestMPRISIntegration(t *testing.T) {
	if os.Getenv("DBUS_SESSION_BUS_ADDRESS") == "" {
		t.Skip("DBUS_SESSION_BUS_ADDRESS not set; run under dbus-run-session on Linux")
	}

	srvConn, err := dbus.SessionBusPrivate()
	if err != nil {
		t.Fatalf("server session bus connect failed: %v", err)
	}
	defer srvConn.Close()
	if err := srvConn.Auth(nil); err != nil {
		t.Fatal(err)
	}
	if err := srvConn.Hello(); err != nil {
		t.Fatal(err)
	}

	busName := "org.mpris.MediaPlayer2.mocktest"
	reply, err := srvConn.RequestName(busName, dbus.NameFlagDoNotQueue)
	if err != nil || reply != dbus.RequestNameReplyPrimaryOwner {
		t.Fatalf("failed to request bus name: err=%v reply=%v", err, reply)
	}

	// Create a local test artwork PNG
	tmpDir := t.TempDir()
	srcArt := filepath.Join(tmpDir, "src.png")
	dstArt := filepath.Join(tmpDir, "out.png")
	img := image.NewRGBA(image.Rect(0, 0, 16, 16))
	var raw bytes.Buffer
	_ = png.Encode(&raw, img)
	if err := os.WriteFile(srcArt, raw.Bytes(), 0644); err != nil {
		t.Fatal(err)
	}

	mp := &mockPlayer{}
	if err := srvConn.Export(mp, mprisPath, mprisPlayerIface); err != nil {
		t.Fatal(err)
	}
	propsSpec := map[string]map[string]*prop.Prop{
		mprisPlayerIface: {
			"PlaybackStatus": {Value: "Playing", Writable: false, Emit: prop.EmitTrue},
			"Position":       {Value: int64(12_500_000), Writable: false, Emit: prop.EmitFalse},
			"Volume":         {Value: 0.75, Writable: true, Emit: prop.EmitTrue},
			"Metadata": {
				Value: map[string]dbus.Variant{
					"xesam:title":   dbus.MakeVariant("Test Track"),
					"xesam:artist":  dbus.MakeVariant([]string{"Test Artist"}),
					"mpris:length":  dbus.MakeVariant(int64(180_000_000)),
					"mpris:trackid": dbus.MakeVariant(dbus.ObjectPath("/track/1")),
					"mpris:artUrl":  dbus.MakeVariant("file://" + srcArt),
				},
				Writable: false,
				Emit:     prop.EmitTrue,
			},
		},
	}
	if _, err := prop.Export(srvConn, mprisPath, propsSpec); err != nil {
		t.Fatal(err)
	}

	clientConn, err := dbus.SessionBus()
	if err != nil {
		t.Fatal(err)
	}
	out := &syncBuffer{}
	h := newHelper(clientConn, dstArt, out)
	h.syncState()
	h.handleCommand("playpause")
	h.handleCommand("next")
	h.handleCommand("prev")
	h.handleCommand("set_volume" + unitSep + "50")

	// Wait for async artwork fetch to finish before t.TempDir() cleanup
	deadline := time.Now().Add(2 * time.Second)
	for time.Now().Before(deadline) {
		if strings.Contains(out.String(), "art"+unitSep) {
			break
		}
		time.Sleep(10 * time.Millisecond)
	}

	lines := out.String()
	if !strings.Contains(lines, "playing"+unitSep) || !strings.Contains(lines, "Test Track") {
		t.Fatalf("expected playing line in output, got:\n%s", lines)
	}
	if !strings.Contains(lines, "vol"+unitSep+"75") {
		t.Fatalf("expected vol 75 in output, got:\n%s", lines)
	}
	if !strings.Contains(lines, "art"+unitSep) {
		t.Fatalf("expected art line in output, got:\n%s", lines)
	}
	mp.mu.Lock()
	defer mp.mu.Unlock()
	if mp.playPaused != 1 || mp.nextCalled != 1 || mp.prevCalled != 1 {
		t.Fatalf("expected player calls 1/1/1, got %d/%d/%d", mp.playPaused, mp.nextCalled, mp.prevCalled)
	}
}

type syncBuffer struct {
	mu  sync.Mutex
	buf bytes.Buffer
}

func (s *syncBuffer) Write(p []byte) (int, error) {
	s.mu.Lock()
	defer s.mu.Unlock()
	return s.buf.Write(p)
}

func (s *syncBuffer) String() string {
	s.mu.Lock()
	defer s.mu.Unlock()
	return s.buf.String()
}
