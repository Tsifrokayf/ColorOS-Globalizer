use std::fs::{self, File};
use std::io;
use std::path::Path;
use std::time::Duration;

use crate::catalog::APP_VERSION_NAME;

pub fn http_get_string(url: &str, timeout_secs: u64) -> Result<String, String> {
    let agent = ureq::AgentBuilder::new()
        .timeout_connect(Duration::from_secs(10))
        .timeout_read(Duration::from_secs(timeout_secs))
        .build();
    let resp = agent
        .get(url)
        .set("User-Agent", &format!("ColorOS-Globalizer-Rust/{APP_VERSION_NAME}"))
        .set("Cache-Control", "no-cache")
        .call()
        .map_err(|e| format!("HTTP error: {e}"))?;
    resp.into_string().map_err(|e| format!("Read error: {e}"))
}

pub fn http_download_to_path(url: &str, dest: &Path, timeout_secs: u64) -> Result<u64, String> {
    if let Some(parent) = dest.parent() {
        fs::create_dir_all(parent).map_err(|e| format!("mkdir failed: {e}"))?;
    }
    let tmp = dest.with_extension(format!(
        "{}.part",
        dest.extension().and_then(|s| s.to_str()).unwrap_or("bin")
    ));
    let agent = ureq::AgentBuilder::new()
        .timeout_connect(Duration::from_secs(15))
        .timeout_read(Duration::from_secs(timeout_secs))
        .build();
    let resp = agent
        .get(url)
        .set("User-Agent", &format!("ColorOS-Globalizer-Rust/{APP_VERSION_NAME}"))
        .call()
        .map_err(|e| format!("HTTP error: {e}"))?;
    let mut reader = resp.into_reader();
    let mut out = File::create(&tmp).map_err(|e| format!("create tmp failed: {e}"))?;
    let written = io::copy(&mut reader, &mut out).map_err(|e| {
        let _ = fs::remove_file(&tmp);
        format!("download copy failed: {e}")
    })?;
    drop(out);
    if written <= 100 {
        let _ = fs::remove_file(&tmp);
        return Err("Скачанный файл слишком мал".into());
    }
    fs::rename(&tmp, dest).map_err(|e| format!("rename failed: {e}"))?;
    Ok(written)
}
