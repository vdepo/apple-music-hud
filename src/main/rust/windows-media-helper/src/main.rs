mod protocol;
#[cfg(windows)]
mod win_smtc;

use std::env;
use std::path::PathBuf;

fn main() {
    let art_path = env::args_os()
        .nth(1)
        .map(PathBuf::from)
        .unwrap_or_else(|| env::temp_dir().join("apple-music-hud-art.png"));

    #[cfg(windows)]
    {
        if let Err(err) = win_smtc::run(art_path) {
            eprintln!("{err}");
            std::process::exit(1);
        }
    }

    #[cfg(not(windows))]
    {
        let _ = art_path;
        eprintln!("windows-media-helper only runs on Windows");
        std::process::exit(1);
    }
}
