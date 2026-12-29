#[cfg(windows)]
use std::fs;
use std::io::{self, BufRead, Write};
use std::path::{Path, PathBuf};
use std::sync::{Arc, Mutex};

use windows::Foundation::TypedEventHandler;
use windows::Graphics::Imaging::{BitmapDecoder, BitmapEncoder, BitmapInterpolationMode};
use windows::Media::Control::{
    GlobalSystemMediaTransportControlsSession as Session,
    GlobalSystemMediaTransportControlsSessionManager as SessionManager,
    GlobalSystemMediaTransportControlsSessionPlaybackStatus as PlaybackStatus,
};
use windows::Storage::Streams::{DataReader, InMemoryRandomAccessStream};
use windows::Win32::System::Com::{CoInitializeEx, COINIT_MULTITHREADED};

use crate::protocol::{
    format_pos_line, format_track_line, make_track_key, parse_command, sanitize, Command, UNIT_SEP,
};

const ART_SIZE: u32 = 64;
const TICKS_PER_SEC: f64 = 10_000_000.0;

struct SharedState {
    art_path: PathBuf,
    out: Mutex<()>,
    inner: Mutex<InnerState>,
}

#[derive(Default)]
struct InnerState {
    session: Option<Session>,
    last_track_key: String,
    last_art_key: String,
    was_active: bool,
}

impl SharedState {
    fn emit(&self, line: &str) {
        let _guard = self.out.lock().unwrap();
        let mut stdout = io::stdout().lock();
        let _ = writeln!(stdout, "{}", line);
        let _ = stdout.flush();
    }
}

fn attach_session_events(state: Arc<SharedState>, session: &Session) {
    let s1 = Arc::clone(&state);
    let _ = session.MediaPropertiesChanged(&TypedEventHandler::new(move |sess: &Option<Session>, _| {
        if let Some(sess) = sess {
            sync_session(&s1, sess, true);
        }
        Ok(())
    }));

    let s2 = Arc::clone(&state);
    let _ = session.PlaybackInfoChanged(&TypedEventHandler::new(move |sess: &Option<Session>, _| {
        if let Some(sess) = sess {
            sync_session(&s2, sess, false);
        }
        Ok(())
    }));

    let s3 = Arc::clone(&state);
    let _ = session.TimelinePropertiesChanged(&TypedEventHandler::new(move |sess: &Option<Session>, _| {
        if let Some(sess) = sess {
            emit_timeline_only(&s3, sess);
        }
        Ok(())
    }));
}

fn emit_timeline_only(state: &SharedState, session: &Session) {
    let Ok(tl) = session.GetTimelineProperties() else {
        return;
    };
    let Ok(pos) = tl.Position() else {
        return;
    };
    let start = tl.StartTime().map(|t| t.Duration).unwrap_or(0);
    let pos_sec = ((pos.Duration - start) as f64 / TICKS_PER_SEC).max(0.0);
    let track_key = {
        let guard = state.inner.lock().unwrap();
        if !guard.was_active || guard.last_track_key.is_empty() {
            return;
        }
        guard.last_track_key.clone()
    };
    state.emit(&format_pos_line(&track_key, pos_sec));
}

fn sync_session(state: &Arc<SharedState>, session: &Session, force_art: bool) {
    let Ok(info) = session.GetPlaybackInfo() else {
        emit_stopped_if_needed(state);
        return;
    };
    let Ok(status) = info.PlaybackStatus() else {
        emit_stopped_if_needed(state);
        return;
    };
    let is_playing = match status {
        PlaybackStatus::Playing => true,
        PlaybackStatus::Paused => false,
        _ => {
            emit_stopped_if_needed(state);
            return;
        }
    };

    let Ok(props_op) = session.TryGetMediaPropertiesAsync() else {
        return;
    };
    let Ok(props) = props_op.get() else {
        return;
    };

    let title = sanitize(&props.Title().map(|s| s.to_string_lossy()).unwrap_or_default());
    if title.is_empty() {
        emit_stopped_if_needed(state);
        return;
    }
    let artist = sanitize(&props.Artist().map(|s| s.to_string_lossy()).unwrap_or_default());
    let app_id = session
        .SourceAppUserModelId()
        .map(|s| s.to_string_lossy())
        .unwrap_or_default();
    let track_key = make_track_key(&app_id, &title, &artist);

    let (duration_sec, position_sec) = match session.GetTimelineProperties() {
        Ok(tl) => {
            let start = tl.StartTime().map(|t| t.Duration).unwrap_or(0);
            let end = tl.EndTime().map(|t| t.Duration).unwrap_or(0);
            let pos = tl.Position().map(|t| t.Duration).unwrap_or(0);
            let dur = ((end - start) as f64 / TICKS_PER_SEC).max(0.0);
            let p = ((pos - start) as f64 / TICKS_PER_SEC).max(0.0);
            (dur, p)
        }
        Err(_) => (0.0, 0.0),
    };

    let need_art = {
        let mut guard = state.inner.lock().unwrap();
        let changed = force_art || guard.last_art_key != track_key;
        guard.last_track_key = track_key.clone();
        guard.was_active = true;
        if changed {
            guard.last_art_key = track_key.clone();
        }
        changed
    };

    state.emit(&format_track_line(
        is_playing,
        &track_key,
        &title,
        &artist,
        duration_sec,
        position_sec,
    ));

    if need_art {
        let thumb = props.Thumbnail().ok();
        match thumb.and_then(|t| decode_and_save_png(&t, &state.art_path).ok()) {
            Some(()) => state.emit(&format!("art{}{}", UNIT_SEP, track_key)),
            None => state.emit(&format!("noart{}{}", UNIT_SEP, track_key)),
        }
    }
}

fn emit_stopped_if_needed(state: &SharedState) {
    let emit = {
        let mut guard = state.inner.lock().unwrap();
        let prev = guard.was_active;
        guard.was_active = false;
        guard.last_track_key.clear();
        prev
    };
    if emit {
        state.emit("stopped");
    }
}

fn decode_and_save_png(
    thumb: &windows::Storage::Streams::IRandomAccessStreamReference,
    dest: &Path,
) -> windows::core::Result<()> {
    let stream = thumb.OpenReadAsync()?.get()?;
    let decoder = BitmapDecoder::CreateAsync(&stream)?.get()?;

    // Re-encode to 64x64 PNG via WIC
    let png_stream = InMemoryRandomAccessStream::new()?;
    let png_encoder = BitmapEncoder::CreateAsync(BitmapEncoder::PngEncoderId()?, &png_stream)?.get()?;
    let pixel_data = decoder.GetPixelDataAsync()?.get()?;
    let pixels = pixel_data.DetachPixelData()?;
    png_encoder.SetPixelData(
        decoder.BitmapPixelFormat()?,
        decoder.BitmapAlphaMode()?,
        decoder.OrientedPixelWidth()?,
        decoder.OrientedPixelHeight()?,
        decoder.DpiX()?,
        decoder.DpiY()?,
        &pixels,
    )?;
    let transform = png_encoder.BitmapTransform()?;
    transform.SetScaledWidth(ART_SIZE)?;
    transform.SetScaledHeight(ART_SIZE)?;
    transform.SetInterpolationMode(BitmapInterpolationMode::Fant)?;
    png_encoder.FlushAsync()?.get()?;

    let size = png_stream.Size()? as u32;
    let input = png_stream.GetInputStreamAt(0)?;
    let reader = DataReader::CreateDataReader(&input)?;
    reader.LoadAsync(size)?.get()?;
    let mut buf = vec![0u8; size as usize];
    reader.ReadBytes(&mut buf)?;

    let tmp = dest.with_extension("png.tmp");
    let _ = fs::write(&tmp, &buf);
    let _ = fs::rename(&tmp, dest);
    Ok(())
}

fn update_current_session(state: &Arc<SharedState>, manager: &SessionManager) {
    match manager.GetCurrentSession() {
        Ok(session) => {
            {
                let mut guard = state.inner.lock().unwrap();
                guard.session = Some(session.clone());
            }
            attach_session_events(Arc::clone(state), &session);
            sync_session(state, &session, true);
        }
        Err(_) => {
            {
                let mut guard = state.inner.lock().unwrap();
                guard.session = None;
            }
            emit_stopped_if_needed(state);
        }
    }
}

pub fn run(art_path: PathBuf) -> Result<(), String> {
    let _ = unsafe { CoInitializeEx(None, COINIT_MULTITHREADED) };

    let manager = SessionManager::RequestAsync()
        .map_err(|e| format!("SMTC RequestAsync failed: {e}"))?
        .get()
        .map_err(|e| format!("SMTC manager init failed: {e}"))?;

    let state = Arc::new(SharedState {
        art_path,
        out: Mutex::new(()),
        inner: Mutex::new(InnerState::default()),
    });

    let state_ev = Arc::clone(&state);
    let _ = manager.CurrentSessionChanged(&TypedEventHandler::new(
        move |mgr: &Option<SessionManager>, _| {
            if let Some(mgr) = mgr {
                update_current_session(&state_ev, mgr);
            }
            Ok(())
        },
    ));

    // Initial state sync
    update_current_session(&state, &manager);

    // Event-driven idle: stdin blocks at ~0% CPU and exits cleanly on EOF
    let stdin = io::stdin();
    for line in stdin.lock().lines().map_while(Result::ok) {
        let Some(cmd) = parse_command(&line) else {
            continue;
        };
        let session = state.inner.lock().unwrap().session.clone();
        match cmd {
            Command::Sync => {
                if let Some(s) = session {
                    sync_session(&state, &s, false);
                } else {
                    update_current_session(&state, &manager);
                }
            }
            Command::PlayPause => {
                if let Some(s) = session {
                    let _ = s.TryTogglePlayPauseAsync();
                }
            }
            Command::Next => {
                if let Some(s) = session {
                    let _ = s.TrySkipNextAsync();
                }
            }
            Command::Prev => {
                if let Some(s) = session {
                    let _ = s.TrySkipPreviousAsync();
                }
            }
            Command::Seek(seconds) => {
                if let Some(s) = session {
                    let start_ticks = s
                        .GetTimelineProperties()
                        .ok()
                        .and_then(|tl| tl.StartTime().ok())
                        .map(|t| t.Duration)
                        .unwrap_or(0);
                    let target_ticks =
                        start_ticks.saturating_add((seconds * TICKS_PER_SEC).round() as i64);
                    let _ = s.TryChangePlaybackPositionAsync(target_ticks);
                }
            }
        }
    }

    Ok(())
}
