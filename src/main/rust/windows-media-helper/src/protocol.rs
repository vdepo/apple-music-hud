pub const UNIT_SEP: &str = "\u{001F}";

#[derive(Debug, PartialEq)]
pub enum Command {
    Sync,
    PlayPause,
    Next,
    Prev,
    Seek(f64),
}

pub fn sanitize(input: &str) -> String {
    input
        .replace(UNIT_SEP, " ")
        .replace(['\r', '\n'], " ")
        .trim()
        .to_string()
}

pub fn format_seconds(val: f64) -> String {
    if !val.is_finite() || val < 0.0 {
        "0".to_string()
    } else {
        format!("{:.3}", val)
    }
}

#[cfg_attr(not(windows), allow(dead_code))]
pub fn make_track_key(app_id: &str, title: &str, artist: &str) -> String {
    format!("{}:{}:{}", sanitize(app_id), sanitize(title), sanitize(artist))
}

pub fn format_track_line(
    is_playing: bool,
    track_key: &str,
    title: &str,
    artist: &str,
    duration_sec: f64,
    position_sec: f64,
) -> String {
    let kind = if is_playing { "playing" } else { "paused" };
    [
        kind,
        track_key,
        &sanitize(title),
        &sanitize(artist),
        &format_seconds(duration_sec),
        &format_seconds(position_sec),
    ]
    .join(UNIT_SEP)
}

#[cfg_attr(not(windows), allow(dead_code))]
pub fn format_pos_line(track_key: &str, position_sec: f64) -> String {
    ["pos", track_key, &format_seconds(position_sec)].join(UNIT_SEP)
}

pub fn parse_command(line: &str) -> Option<Command> {
    let mut parts = line.split(UNIT_SEP);
    let cmd = parts.next()?.trim();
    match cmd {
        "sync" => Some(Command::Sync),
        "playpause" => Some(Command::PlayPause),
        "next" => Some(Command::Next),
        "prev" => Some(Command::Prev),
        "seek" => {
            let sec = parts.next()?.trim().parse::<f64>().ok()?;
            if sec.is_finite() && sec >= 0.0 {
                Some(Command::Seek(sec))
            } else {
                None
            }
        }
        _ => None,
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn sanitizes_control_and_newlines() {
        assert_eq!(sanitize("Hello\nWorld\u{001F}Test"), "Hello World Test");
    }

    #[test]
    fn formats_track_line_with_unit_sep() {
        let line = format_track_line(true, "spotify:Song:Artist", "Song", "Artist", 180.5, 12.25);
        let parts: Vec<&str> = line.split(UNIT_SEP).collect();
        assert_eq!(parts, vec!["playing", "spotify:Song:Artist", "Song", "Artist", "180.500", "12.250"]);
    }

    #[test]
    fn formats_negative_or_nan_as_zero() {
        assert_eq!(format_seconds(-1.0), "0");
        assert_eq!(format_seconds(f64::NAN), "0");
    }

    #[test]
    fn parses_core_commands() {
        assert_eq!(parse_command("sync"), Some(Command::Sync));
        assert_eq!(parse_command("playpause"), Some(Command::PlayPause));
        assert_eq!(parse_command("next"), Some(Command::Next));
        assert_eq!(parse_command("prev"), Some(Command::Prev));
        assert_eq!(parse_command(&format!("seek{}42.5", UNIT_SEP)), Some(Command::Seek(42.5)));
        assert_eq!(parse_command(&format!("seek{}-1", UNIT_SEP)), None);
        assert_eq!(parse_command(&format!("seek{}NaN", UNIT_SEP)), None);
        assert_eq!(parse_command("seek"), None);
        assert_eq!(parse_command("unknown"), None);
    }
}
