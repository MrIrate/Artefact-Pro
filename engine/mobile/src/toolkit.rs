//! Offline power toolkit for Artefact Pro:
//! - Parallel ZIP create, list, and safe zip-slip-protected extraction (`zip` + `rayon`)
//! - Universal offline document cross-conversion (PDF, DOCX, RTF, HTML, XLSX, CSV, MD, TXT, Images -> PDF)
//! - Pure offline File <-> QR Pack (single static QR <= 1.6 KB, animated multi-QR <= 250 KB with CRC32)

use std::collections::HashMap;
use std::io::{Read, Write};
use std::path::{Path, PathBuf};

use base64::Engine as _;
use flate2::read::ZlibDecoder;
use flate2::write::ZlibEncoder;
use flate2::Compression;
use rayon::prelude::*;

use crate::office::OfficeDoc;
use crate::{MobileError, MobileSession};

/// Maximum decompressed bytes extracted from a ZIP archive (512 MB bomb guard).
const MAX_ZIP_EXTRACT_BYTES: u64 = 512 * 1024 * 1024;
/// Maximum file entries allowed in a single ZIP extract.
const MAX_ZIP_ENTRIES: usize = 10_000;

/// Offline QR pack protocol header prefix.
const QR_PREFIX: &str = "AFQ1";
/// Compressed payload size that comfortably fits in a single scannable QR code.
const QR_SINGLE_MAX_COMPRESSED: usize = 1_600;
/// Maximum compressed payload size allowed for animated multi-QR transfer (250 KB).
const QR_MAX_COMPRESSED_BYTES: usize = 250 * 1024;
/// Raw bytes per QR frame (multiple of 3 -> 1,120 Base64 chars, fast phone scanning).
const QR_CHUNK_RAW_BYTES: usize = 840;

#[derive(Debug, Clone, uniffi::Record)]
pub struct ZipEntryInfo {
    pub name: String,
    pub is_dir: bool,
    pub compressed_bytes: u64,
    pub uncompressed_bytes: u64,
}

#[derive(Debug, Clone, uniffi::Record)]
pub struct ZipReport {
    pub archive_path: String,
    pub entry_count: u32,
    pub total_bytes: u64,
    pub output_files: Vec<String>,
}

#[derive(Debug, Clone, uniffi::Record)]
pub struct QrPackResult {
    pub file_name: String,
    pub original_bytes: u64,
    pub compressed_bytes: u64,
    pub total_chunks: u32,
    pub is_single_qr: bool,
    pub image_optimized: bool,
    pub crc32_hex: String,
    pub chunks: Vec<String>,
}

#[derive(Debug, Clone, uniffi::Record)]
pub struct QrChunkMeta {
    pub session_id: String,
    pub index: u32,
    pub total: u32,
    pub file_name: Option<String>,
    pub is_valid: bool,
}

#[derive(Debug, Clone, uniffi::Record)]
pub struct QrUnpackResult {
    pub output_path: String,
    pub file_name: String,
    pub size_bytes: u64,
}

/// Create a `.zip` archive from one or more files/folders using Rayon parallel I/O.
#[uniffi::export]
pub fn zip_create(input_paths: Vec<String>, output_zip: String) -> Result<ZipReport, MobileError> {
    if input_paths.is_empty() {
        return Err(MobileError::Command("select at least one file or folder to zip".into()));
    }
    let mut work_items: Vec<(String, PathBuf)> = Vec::new();
    for raw in &input_paths {
        let p = Path::new(raw);
        if !p.exists() {
            return Err(MobileError::Open(format!("path not found: {raw}")));
        }
        let base_name = p
            .file_name()
            .map(|n| n.to_string_lossy().into_owned())
            .filter(|n| !n.is_empty())
            .unwrap_or_else(|| "item".to_string());
        if p.is_file() {
            work_items.push((base_name, p.to_path_buf()));
        } else if p.is_dir() {
            collect_dir_files(p, &base_name, &mut work_items)?;
        }
    }
    if work_items.is_empty() {
        return Err(MobileError::Command("no files found to add to the zip archive".into()));
    }

    // Parallel read of input files via rayon for maximum speed.
    let loaded: Vec<(String, Vec<u8>)> = work_items
        .into_par_iter()
        .map(|(arc_name, path)| {
            let data = std::fs::read(&path)
                .map_err(|e| MobileError::Open(format!("{}: {e}", path.display())))?;
            Ok((arc_name, data))
        })
        .collect::<Result<Vec<_>, MobileError>>()?;

    if let Some(parent) = Path::new(&output_zip).parent()
        && !parent.as_os_str().is_empty()
    {
        std::fs::create_dir_all(parent)
            .map_err(|e| MobileError::Command(format!("could not create folder: {e}")))?;
    }

    let out_file = std::fs::File::create(&output_zip)
        .map_err(|e| MobileError::Command(format!("{output_zip}: {e}")))?;
    let mut writer = zip::ZipWriter::new(out_file);
    let options = zip::write::SimpleFileOptions::default()
        .compression_method(zip::CompressionMethod::Deflated)
        .compression_level(Some(6));

    let mut total_bytes: u64 = 0;
    let mut written_names: Vec<String> = Vec::with_capacity(loaded.len());
    for (arc_name, data) in loaded {
        writer
            .start_file(&arc_name, options)
            .map_err(|e| MobileError::Command(format!("zip entry `{arc_name}`: {e}")))?;
        writer
            .write_all(&data)
            .map_err(|e| MobileError::Command(format!("zip write `{arc_name}`: {e}")))?;
        total_bytes = total_bytes.saturating_add(data.len() as u64);
        written_names.push(arc_name);
    }
    writer
        .finish()
        .map_err(|e| MobileError::Command(format!("zip finish failed: {e}")))?;

    Ok(ZipReport {
        archive_path: output_zip,
        entry_count: written_names.len() as u32,
        total_bytes,
        output_files: written_names,
    })
}

fn collect_dir_files(
    dir: &Path,
    prefix: &str,
    out: &mut Vec<(String, PathBuf)>,
) -> Result<(), MobileError> {
    let entries = std::fs::read_dir(dir)
        .map_err(|e| MobileError::Open(format!("{}: {e}", dir.display())))?;
    for entry in entries {
        let entry = entry.map_err(|e| MobileError::Open(e.to_string()))?;
        let path = entry.path();
        let name = entry.file_name().to_string_lossy().into_owned();
        let arc_path = format!("{prefix}/{name}");
        if path.is_dir() {
            collect_dir_files(&path, &arc_path, out)?;
        } else if path.is_file() {
            out.push((arc_path, path));
        }
    }
    Ok(())
}

/// List all entries inside a `.zip` archive without extracting it.
#[uniffi::export]
pub fn zip_list(zip_path: String) -> Result<Vec<ZipEntryInfo>, MobileError> {
    let file = std::fs::File::open(&zip_path)
        .map_err(|e| MobileError::Open(format!("{zip_path}: {e}")))?;
    let mut archive = zip::ZipArchive::new(file)
        .map_err(|e| MobileError::Open(format!("invalid zip `{zip_path}`: {e}")))?;

    let mut entries = Vec::with_capacity(archive.len());
    for i in 0..archive.len() {
        let item = archive
            .by_index(i)
            .map_err(|e| MobileError::Open(format!("zip read error: {e}")))?;
        entries.push(ZipEntryInfo {
            name: item.name().to_string(),
            is_dir: item.is_dir(),
            compressed_bytes: item.compressed_size(),
            uncompressed_bytes: item.size(),
        });
    }
    Ok(entries)
}

/// Safely extract a `.zip` archive into `dest_dir` with zip-slip & zip-bomb guards.
#[uniffi::export]
pub fn zip_extract(zip_path: String, dest_dir: String) -> Result<ZipReport, MobileError> {
    let file = std::fs::File::open(&zip_path)
        .map_err(|e| MobileError::Open(format!("{zip_path}: {e}")))?;
    let mut archive = zip::ZipArchive::new(file)
        .map_err(|e| MobileError::Open(format!("invalid zip `{zip_path}`: {e}")))?;

    if archive.len() > MAX_ZIP_ENTRIES {
        return Err(MobileError::Command(format!(
            "zip has too many entries ({}, max {MAX_ZIP_ENTRIES})",
            archive.len()
        )));
    }

    let dest = Path::new(&dest_dir);
    std::fs::create_dir_all(dest)
        .map_err(|e| MobileError::Command(format!("{dest_dir}: {e}")))?;

    let mut total_bytes: u64 = 0;
    let mut output_files: Vec<String> = Vec::new();

    for i in 0..archive.len() {
        let mut item = archive
            .by_index(i)
            .map_err(|e| MobileError::Open(format!("zip entry error: {e}")))?;
        let Some(rel_path) = item.enclosed_name() else {
            return Err(MobileError::Command(format!(
                "unsafe path in zip rejected: {}",
                item.name()
            )));
        };
        let target_path = dest.join(rel_path);

        if item.is_dir() {
            std::fs::create_dir_all(&target_path)
                .map_err(|e| MobileError::Command(format!("{}: {e}", target_path.display())))?;
            continue;
        }

        if let Some(parent) = target_path.parent() {
            std::fs::create_dir_all(parent)
                .map_err(|e| MobileError::Command(format!("{}: {e}", parent.display())))?;
        }

        let mut out_file = std::fs::File::create(&target_path)
            .map_err(|e| MobileError::Command(format!("{}: {e}", target_path.display())))?;

        let mut buf = [0u8; 32 * 1024];
        loop {
            let n = item
                .read(&mut buf)
                .map_err(|e| MobileError::Command(format!("extract read error: {e}")))?;
            if n == 0 {
                break;
            }
            total_bytes = total_bytes.saturating_add(n as u64);
            if total_bytes > MAX_ZIP_EXTRACT_BYTES {
                return Err(MobileError::Command(
                    "zip extract stopped: exceeds 512 MB safety limit".into(),
                ));
            }
            if let Some(slice) = buf.get(..n) {
                out_file
                    .write_all(slice)
                    .map_err(|e| MobileError::Command(format!("extract write error: {e}")))?;
            }
        }
        output_files.push(target_path.to_string_lossy().into_owned());
    }

    Ok(ZipReport {
        archive_path: zip_path,
        entry_count: output_files.len() as u32,
        total_bytes,
        output_files,
    })
}

/// Pack any file (Image, PDF, DOCX, XLSX, RTF, HTML, TXT, ZIP) into 100% offline QR chunks.
/// Large images are automatically downscaled/compressed so they stay within the 250 KB scan limit.
#[uniffi::export]
pub fn qr_pack_file(input_path: String) -> Result<QrPackResult, MobileError> {
    let raw_bytes = crate::office::read(&input_path)?;
    let original_bytes = raw_bytes.len() as u64;
    let file_name = sanitize_file_name(&crate::office::file_name(&input_path));
    let ext = file_ext(&input_path);

    let mut payload_bytes = raw_bytes;
    let mut final_name = file_name.clone();
    let mut image_optimized = false;

    let mut compressed = zlib_compress(&payload_bytes)?;
    if compressed.len() > QR_MAX_COMPRESSED_BYTES && is_image_ext(&ext) {
        if let Some(shrunk) = shrink_image_for_qr(&payload_bytes, QR_MAX_COMPRESSED_BYTES)? {
            payload_bytes = shrunk;
            let stem = Path::new(&file_name)
                .file_stem()
                .map(|s| s.to_string_lossy().into_owned())
                .filter(|s| !s.is_empty())
                .unwrap_or_else(|| "image".to_string());
            final_name = format!("{stem}.jpg");
            compressed = zlib_compress(&payload_bytes)?;
            image_optimized = true;
        }
    }

    if compressed.len() > QR_MAX_COMPRESSED_BYTES {
        let kb = compressed.len().div_ceil(1024);
        let max_kb = QR_MAX_COMPRESSED_BYTES / 1024;
        return Err(MobileError::Command(format!(
            "file is {kb} KB after compression (offline QR limit is {max_kb} KB so it scans reliably). Compress or split the file first."
        )));
    }

    let total_crc = crc32fast::hash(&compressed);
    let total_crc_hex = format!("{total_crc:08x}");
    let session_id = format!("{:08x}", crc32fast::hash(final_name.as_bytes()) ^ total_crc);
    let name_b64 = base64::engine::general_purpose::URL_SAFE_NO_PAD.encode(final_name.as_bytes());

    let is_single_qr = compressed.len() <= QR_SINGLE_MAX_COMPRESSED;
    let raw_slices: Vec<&[u8]> = if is_single_qr {
        vec![compressed.as_slice()]
    } else {
        compressed.chunks(QR_CHUNK_RAW_BYTES).collect()
    };
    let total_chunks = raw_slices.len() as u32;

    // Parallel Base64 + CRC32 chunk encoding using rayon.
    let chunks: Vec<String> = raw_slices
        .into_par_iter()
        .enumerate()
        .map(|(idx, slice)| {
            let chunk_crc = crc32fast::hash(slice);
            let b64 = base64::engine::general_purpose::URL_SAFE_NO_PAD.encode(slice);
            let name_slot = if idx == 0 { name_b64.as_str() } else { "" };
            format!(
                "{QR_PREFIX}|{session_id}|{idx}|{total_chunks}|{total_crc_hex}|{chunk_crc:08x}|{name_slot}|{b64}"
            )
        })
        .collect();

    Ok(QrPackResult {
        file_name: final_name,
        original_bytes,
        compressed_bytes: compressed.len() as u64,
        total_chunks,
        is_single_qr,
        image_optimized,
        crc32_hex: total_crc_hex,
        chunks,
    })
}

/// Inspect a scanned QR payload to check whether it is an Artefact offline file chunk.
#[uniffi::export]
pub fn qr_inspect_chunk(chunk_text: String) -> QrChunkMeta {
    match parse_qr_chunk(&chunk_text) {
        Ok(parsed) => QrChunkMeta {
            session_id: parsed.session_id,
            index: parsed.index,
            total: parsed.total,
            file_name: parsed.file_name,
            is_valid: true,
        },
        Err(_) => QrChunkMeta {
            session_id: String::new(),
            index: 0,
            total: 0,
            file_name: None,
            is_valid: false,
        },
    }
}

/// Reassemble scanned offline QR chunks, verify CRC32 integrity, decompress and save the file.
#[uniffi::export]
pub fn qr_unpack_chunks(
    chunks: Vec<String>,
    output_dir: String,
) -> Result<QrUnpackResult, MobileError> {
    if chunks.is_empty() {
        return Err(MobileError::Command("no QR chunks provided".into()));
    }

    let parsed: Vec<ParsedQrChunk> = chunks
        .into_par_iter()
        .map(|c| parse_qr_chunk(&c))
        .collect::<Result<Vec<_>, MobileError>>()?;

    let first = parsed
        .first()
        .ok_or_else(|| MobileError::Command("no QR chunks provided".into()))?;
    let session_id = first.session_id.clone();
    let total = first.total;
    let expected_crc = first.total_crc;

    let mut by_index: HashMap<u32, ParsedQrChunk> = HashMap::new();
    for item in parsed {
        if item.session_id != session_id || item.total != total || item.total_crc != expected_crc {
            return Err(MobileError::Command(
                "QR chunks belong to different files or sessions".into(),
            ));
        }
        by_index.insert(item.index, item);
    }

    if (by_index.len() as u32) < total {
        return Err(MobileError::Command(format!(
            "incomplete QR scan: got {} of {total} frames",
            by_index.len()
        )));
    }

    let mut compressed = Vec::new();
    let mut file_name = String::from("qr_file.bin");
    for idx in 0..total {
        let part = by_index
            .get(&idx)
            .ok_or_else(|| MobileError::Command(format!("missing QR frame {}", idx + 1)))?;
        if idx == 0
            && let Some(ref name) = part.file_name
            && !name.is_empty()
        {
            file_name = sanitize_file_name(name);
        }
        compressed.extend_from_slice(&part.data);
    }

    let actual_crc = crc32fast::hash(&compressed);
    if actual_crc != expected_crc {
        return Err(MobileError::Command(
            "QR checksum mismatch: data corrupted during scan".into(),
        ));
    }

    let raw = zlib_decompress(&compressed)?;
    let out_dir = Path::new(&output_dir);
    std::fs::create_dir_all(out_dir)
        .map_err(|e| MobileError::Command(format!("{output_dir}: {e}")))?;

    let out_path = unique_output_path(out_dir, &file_name);
    std::fs::write(&out_path, &raw)
        .map_err(|e| MobileError::Command(format!("{}: {e}", out_path.display())))?;

    Ok(QrUnpackResult {
        output_path: out_path.to_string_lossy().into_owned(),
        file_name,
        size_bytes: raw.len() as u64,
    })
}

struct ParsedQrChunk {
    session_id: String,
    index: u32,
    total: u32,
    total_crc: u32,
    file_name: Option<String>,
    data: Vec<u8>,
}

fn parse_qr_chunk(text: &str) -> Result<ParsedQrChunk, MobileError> {
    let parts: Vec<&str> = text.trim().split('|').collect();
    if parts.len() != 8 || parts.first().copied() != Some(QR_PREFIX) {
        return Err(MobileError::Command("not an offline Artefact QR file chunk".into()));
    }
    let session_id = parts.get(1).copied().unwrap_or_default().to_string();
    let index: u32 = parts
        .get(2)
        .copied()
        .unwrap_or_default()
        .parse()
        .map_err(|_| MobileError::Command("invalid QR chunk index".into()))?;
    let total: u32 = parts
        .get(3)
        .copied()
        .unwrap_or_default()
        .parse()
        .map_err(|_| MobileError::Command("invalid QR total count".into()))?;
    if total == 0 || index >= total {
        return Err(MobileError::Command("QR chunk index out of range".into()));
    }
    let total_crc = u32::from_str_radix(parts.get(4).copied().unwrap_or_default(), 16)
        .map_err(|_| MobileError::Command("invalid QR total CRC".into()))?;
    let chunk_crc = u32::from_str_radix(parts.get(5).copied().unwrap_or_default(), 16)
        .map_err(|_| MobileError::Command("invalid QR chunk CRC".into()))?;

    let name_slot = parts.get(6).copied().unwrap_or_default();
    let file_name = if name_slot.is_empty() {
        None
    } else {
        let name_bytes = base64::engine::general_purpose::URL_SAFE_NO_PAD
            .decode(name_slot)
            .map_err(|_| MobileError::Command("invalid QR filename encoding".into()))?;
        Some(String::from_utf8_lossy(&name_bytes).into_owned())
    };

    let b64_payload = parts.get(7).copied().unwrap_or_default();
    let data = base64::engine::general_purpose::URL_SAFE_NO_PAD
        .decode(b64_payload)
        .map_err(|_| MobileError::Command("invalid QR payload base64".into()))?;

    if crc32fast::hash(&data) != chunk_crc {
        return Err(MobileError::Command("QR chunk CRC check failed".into()));
    }

    Ok(ParsedQrChunk { session_id, index, total, total_crc, file_name, data })
}

fn zlib_compress(bytes: &[u8]) -> Result<Vec<u8>, MobileError> {
    let mut enc = ZlibEncoder::new(Vec::new(), Compression::best());
    enc.write_all(bytes)
        .map_err(|e| MobileError::Command(format!("compression failed: {e}")))?;
    enc.finish()
        .map_err(|e| MobileError::Command(format!("compression finish failed: {e}")))
}

fn zlib_decompress(bytes: &[u8]) -> Result<Vec<u8>, MobileError> {
    let mut dec = ZlibDecoder::new(bytes);
    let mut out = Vec::new();
    let mut buf = [0u8; 16 * 1024];
    loop {
        let n = dec
            .read(&mut buf)
            .map_err(|e| MobileError::Command(format!("decompression failed: {e}")))?;
        if n == 0 {
            break;
        }
        if out.len().saturating_add(n) > 32 * 1024 * 1024 {
            return Err(MobileError::Command(
                "QR payload exceeds 32 MB decompressed safety limit".into(),
            ));
        }
        if let Some(slice) = buf.get(..n) {
            out.extend_from_slice(slice);
        }
    }
    Ok(out)
}

fn shrink_image_for_qr(bytes: &[u8], max_compressed: usize) -> Result<Option<Vec<u8>>, MobileError> {
    let img = image::load_from_memory(bytes)
        .map_err(|e| MobileError::Open(format!("could not decode image: {e}")))?;
    let presets: &[(u32, u8)] = &[
        (1280, 80),
        (1080, 72),
        (900, 65),
        (720, 58),
        (560, 50),
        (420, 42),
    ];
    for &(max_side, quality) in presets {
        let resized = if img.width() > max_side || img.height() > max_side {
            img.resize(max_side, max_side, image::imageops::FilterType::Lanczos3)
        } else {
            img.clone()
        };
        let rgb = resized.to_rgb8();
        let mut jpeg = Vec::new();
        let mut enc = image::codecs::jpeg::JpegEncoder::new_with_quality(&mut jpeg, quality);
        enc.encode(
            rgb.as_raw(),
            rgb.width(),
            rgb.height(),
            image::ExtendedColorType::Rgb8,
        )
        .map_err(|e| MobileError::Command(format!("image encode failed: {e}")))?;

        let comp = zlib_compress(&jpeg)?;
        if comp.len() <= max_compressed {
            return Ok(Some(jpeg));
        }
    }
    Ok(None)
}

/// Supported target formats for offline cross-conversion.
#[uniffi::export]
pub fn supported_convert_targets(input_path: String) -> Vec<String> {
    let ext = file_ext(&input_path);
    if is_image_ext(&ext) {
        return vec!["pdf".into()];
    }
    let all = ["pdf", "docx", "xlsx", "rtf", "html", "csv", "md", "txt"];
    all.into_iter()
        .filter(|f| *f != ext.as_str())
        .map(String::from)
        .collect()
}

/// Offline universal document cross-converter wired through `MobileSession`.
pub(crate) fn convert_file_with_session(
    session: &MobileSession,
    input_path: &str,
    target_format: &str,
    output_path: &str,
) -> Result<String, MobileError> {
    let target = target_format.trim().trim_start_matches('.').to_ascii_lowercase();
    let src_ext = file_ext(input_path);
    let raw_bytes = crate::office::read(input_path)?;

    let out_bytes: Vec<u8> = if is_image_ext(&src_ext) {
        if target != "pdf" {
            return Err(MobileError::Command(format!(
                "images can be converted to pdf (not `{target}`)"
            )));
        }
        image_bytes_to_pdf(&raw_bytes)?
    } else if src_ext == "pdf" || raw_bytes.starts_with(b"%PDF-") {
        convert_pdf_via_session(session, input_path, &target)?
    } else if matches!(src_ext.as_str(), "html" | "htm") {
        convert_html_bytes(&raw_bytes, &target)?
    } else if matches!(
        src_ext.as_str(),
        "xlsx" | "xlsm" | "xltx" | "xltm" | "xlsb" | "xls" | "xlt" | "ods" | "csv" | "tsv"
    ) {
        convert_sheet_bytes(input_path, &src_ext, &raw_bytes, &target)?
    } else if matches!(
        src_ext.as_str(),
        "docx" | "docm" | "dotx" | "dotm" | "doc" | "dot" | "odt" | "ott" | "rtf" | "md" | "markdown" | "txt"
    ) {
        convert_word_bytes(input_path, &src_ext, &raw_bytes, &target)?
    } else if matches!(src_ext.as_str(), "pptx" | "pptm" | "ppsx" | "ppt") && target == "pdf" {
        if src_ext == "ppt" {
            crate::slides::SlideDeck::open_ppt(input_path, &raw_bytes)?.export("pdf")?
        } else {
            crate::slides::SlideDeck::open(input_path, &raw_bytes, None)?.export("pdf")?
        }
    } else {
        return Err(MobileError::Command(format!(
            "unsupported conversion from `.{src_ext}` to `.{target}`"
        )));
    };

    if let Some(parent) = Path::new(output_path).parent()
        && !parent.as_os_str().is_empty()
    {
        std::fs::create_dir_all(parent)
            .map_err(|e| MobileError::Command(format!("could not create output folder: {e}")))?;
    }
    std::fs::write(output_path, out_bytes)
        .map_err(|e| MobileError::Command(format!("{output_path}: {e}")))?;
    Ok(output_path.to_string())
}

fn convert_pdf_via_session(
    session: &MobileSession,
    input_path: &str,
    target: &str,
) -> Result<Vec<u8>, MobileError> {
    if target == "pdf" {
        return crate::office::read(input_path);
    }
    let info = session.open(input_path.to_string(), None)?;
    let mut pages_text: Vec<String> = Vec::with_capacity(info.pages.len());
    for page_idx in 0..info.pages.len() {
        let text = session.page_plain_text(info.id, page_idx as u32)?;
        pages_text.push(text);
    }
    let _ = session.close(info.id, true);

    let full_text = pages_text.join("\n\n");
    if target == "txt" {
        return Ok(full_text.into_bytes());
    }
    if target == "csv" {
        return Ok(plain_text_to_csv(&full_text).into_bytes());
    }
    if target == "xlsx" {
        let csv = plain_text_to_csv(&full_text);
        return csv_to_xlsx(csv.as_bytes());
    }

    let mut md = String::new();
    for (idx, page) in pages_text.iter().enumerate() {
        if pages_text.len() > 1 {
            md.push_str(&format!("## Page {}\n\n", idx + 1));
        }
        md.push_str(page.trim());
        md.push_str("\n\n");
    }
    if target == "md" {
        return Ok(md.into_bytes());
    }
    markdown_to_word_format(&md, target)
}

fn convert_word_bytes(
    path: &str,
    ext: &str,
    bytes: &[u8],
    target: &str,
) -> Result<Vec<u8>, MobileError> {
    let region = wordcraft_engine::Region::from_locale_vars(|_| None, || None);
    let stem = file_stem(path);
    let (doc, _) = wordcraft_engine::io::open_bytes_in(
        &format!("{stem}.{ext}"),
        bytes,
        None,
        &region,
    )
    .map_err(MobileError::Open)?;

    match target {
        "pdf" | "docx" | "odt" | "rtf" | "html" | "md" | "txt" => {
            wordcraft_engine::io::save_bytes(&format!("document.{target}"), &doc)
                .map_err(MobileError::Command)
        }
        "csv" => {
            let txt = wordcraft_engine::io::save_bytes("document.txt", &doc)
                .map_err(MobileError::Command)?;
            let text_str = String::from_utf8_lossy(&txt);
            Ok(plain_text_to_csv(&text_str).into_bytes())
        }
        "xlsx" => {
            let txt = wordcraft_engine::io::save_bytes("document.txt", &doc)
                .map_err(MobileError::Command)?;
            let text_str = String::from_utf8_lossy(&txt);
            let csv = plain_text_to_csv(&text_str);
            csv_to_xlsx(csv.as_bytes())
        }
        _ => Err(MobileError::Command(format!(
            "cannot convert `.{ext}` to `.{target}`"
        ))),
    }
}

fn convert_sheet_bytes(
    path: &str,
    ext: &str,
    bytes: &[u8],
    target: &str,
) -> Result<Vec<u8>, MobileError> {
    let book = crate::sheets::SheetBook::open(path, ext, bytes, None)?;
    match target {
        "pdf" | "xlsx" | "csv" => book.export(target),
        "html" => {
            let csv = book.export("csv")?;
            let csv_str = String::from_utf8_lossy(&csv);
            Ok(csv_to_html(&csv_str).into_bytes())
        }
        "docx" | "rtf" | "md" | "txt" => {
            let csv = book.export("csv")?;
            let csv_str = String::from_utf8_lossy(&csv);
            if target == "txt" {
                return Ok(csv_str.into_owned().into_bytes());
            }
            let md = csv_to_markdown(&csv_str);
            if target == "md" {
                return Ok(md.into_bytes());
            }
            markdown_to_word_format(&md, target)
        }
        _ => Err(MobileError::Command(format!(
            "cannot convert `.{ext}` to `.{target}`"
        ))),
    }
}

fn convert_html_bytes(bytes: &[u8], target: &str) -> Result<Vec<u8>, MobileError> {
    if target == "html" {
        return Ok(bytes.to_vec());
    }
    let md = html_bytes_to_markdown(bytes);
    match target {
        "md" => Ok(md.into_bytes()),
        "txt" => Ok(html_bytes_to_plain_text(bytes).into_bytes()),
        "csv" => Ok(html_bytes_to_csv(bytes).into_bytes()),
        "xlsx" => {
            let csv = html_bytes_to_csv(bytes);
            csv_to_xlsx(csv.as_bytes())
        }
        "pdf" | "docx" | "odt" | "rtf" => markdown_to_word_format(&md, target),
        _ => Err(MobileError::Command(format!(
            "cannot convert `.html` to `.{target}`"
        ))),
    }
}

fn markdown_to_word_format(markdown: &str, target: &str) -> Result<Vec<u8>, MobileError> {
    let region = wordcraft_engine::Region::from_locale_vars(|_| None, || None);
    let safe_md = if markdown.trim().is_empty() { " " } else { markdown };
    let (doc, _) =
        wordcraft_engine::io::open_bytes_in("converted.md", safe_md.as_bytes(), None, &region)
            .map_err(MobileError::Open)?;
    wordcraft_engine::io::save_bytes(&format!("document.{target}"), &doc)
        .map_err(MobileError::Command)
}

fn csv_to_xlsx(csv_bytes: &[u8]) -> Result<Vec<u8>, MobileError> {
    let (wb, _warnings) =
        gridcraft_engine::io::open_bytes_with_password("converted.csv", csv_bytes, None)
            .map_err(|e| MobileError::Open(e.to_string()))?;
    gridcraft_engine::io::save_bytes(&wb, "workbook.xlsx")
        .map_err(|e| MobileError::Command(e.to_string()))
}

/// Convert raw HTML bytes into clean GFM Markdown so Artefact's Word engine renders
/// headings, paragraphs, lists, and tables natively offline.
pub(crate) fn html_bytes_to_markdown(bytes: &[u8]) -> String {
    let src = String::from_utf8_lossy(bytes);
    let cleaned = strip_html_block(&strip_html_block(&src, "script"), "style");

    let mut out = String::new();
    let mut in_table = false;
    let mut table_rows: Vec<Vec<String>> = Vec::new();
    let mut cur_row: Vec<String> = Vec::new();
    let mut cur_cell = String::new();
    let mut in_cell = false;

    let chars: Vec<char> = cleaned.chars().collect();
    let mut i = 0;
    while i < chars.len() {
        let ch = chars.get(i).copied().unwrap_or(' ');
        if ch == '<' {
            let start = i + 1;
            let mut end = start;
            while end < chars.len() && chars.get(end).copied() != Some('>') {
                end += 1;
            }
            let raw_tag: String = chars.get(start..end).unwrap_or(&[]).iter().collect();
            let tag = raw_tag
                .split_whitespace()
                .next()
                .unwrap_or_default()
                .trim_matches('/')
                .to_ascii_lowercase();
            let is_close = raw_tag.trim_start().starts_with('/');

            match (tag.as_str(), is_close) {
                ("table", false) => {
                    in_table = true;
                    table_rows.clear();
                }
                ("table", true) => {
                    if in_cell {
                        cur_row.push(clean_inline_ws(&cur_cell));
                        cur_cell.clear();
                        in_cell = false;
                    }
                    if !cur_row.is_empty() {
                        table_rows.push(std::mem::take(&mut cur_row));
                    }
                    if !table_rows.is_empty() {
                        out.push('\n');
                        out.push_str(&rows_to_markdown_table(&table_rows));
                        out.push('\n');
                    }
                    in_table = false;
                    table_rows.clear();
                }
                ("tr", false) if in_table => {
                    cur_row.clear();
                }
                ("tr", true) if in_table => {
                    if in_cell {
                        cur_row.push(clean_inline_ws(&cur_cell));
                        cur_cell.clear();
                        in_cell = false;
                    }
                    if !cur_row.is_empty() {
                        table_rows.push(std::mem::take(&mut cur_row));
                    }
                }
                ("td" | "th", false) if in_table => {
                    in_cell = true;
                    cur_cell.clear();
                }
                ("td" | "th", true) if in_table => {
                    cur_row.push(clean_inline_ws(&cur_cell));
                    cur_cell.clear();
                    in_cell = false;
                }
                ("h1", false) => out.push_str("\n\n# "),
                ("h2", false) => out.push_str("\n\n## "),
                ("h3", false) => out.push_str("\n\n### "),
                ("h4", false) => out.push_str("\n\n#### "),
                ("h5", false) => out.push_str("\n\n##### "),
                ("h6", false) => out.push_str("\n\n###### "),
                ("h1" | "h2" | "h3" | "h4" | "h5" | "h6", true) => out.push_str("\n\n"),
                ("p" | "div" | "section" | "article" | "blockquote", false) if !in_table => {
                    out.push_str("\n\n");
                }
                ("p" | "div", true) if !in_table => out.push('\n'),
                ("br", _) => {
                    if in_cell {
                        cur_cell.push(' ');
                    } else {
                        out.push('\n');
                    }
                }
                ("li", false) if !in_table => out.push_str("\n- "),
                ("hr", _) if !in_table => out.push_str("\n\n---\n\n"),
                _ => {}
            }
            i = if end < chars.len() { end + 1 } else { end };
        } else {
            let start = i;
            while i < chars.len() && chars.get(i).copied() != Some('<') {
                i += 1;
            }
            let chunk: String = chars.get(start..i).unwrap_or(&[]).iter().collect();
            let decoded = decode_html_entities(&chunk);
            if in_cell {
                cur_cell.push_str(&decoded);
            } else if !in_table {
                out.push_str(&decoded);
            }
        }
    }

    collapse_blank_lines(&out)
}

fn html_bytes_to_plain_text(bytes: &[u8]) -> String {
    html_bytes_to_markdown(bytes)
        .lines()
        .map(|l| l.trim_start_matches('#').trim())
        .collect::<Vec<_>>()
        .join("\n")
}

fn html_bytes_to_csv(bytes: &[u8]) -> String {
    let src = String::from_utf8_lossy(bytes);
    let cleaned = strip_html_block(&strip_html_block(&src, "script"), "style");
    let lower = cleaned.to_ascii_lowercase();
    if lower.contains("<table") && (lower.contains("<td") || lower.contains("<th")) {
        let mut rows: Vec<Vec<String>> = Vec::new();
        let mut cur_row: Vec<String> = Vec::new();
        let mut cur_cell = String::new();
        let mut in_cell = false;
        let chars: Vec<char> = cleaned.chars().collect();
        let mut i = 0;
        while i < chars.len() {
            if chars.get(i).copied() == Some('<') {
                let start = i + 1;
                let mut end = start;
                while end < chars.len() && chars.get(end).copied() != Some('>') {
                    end += 1;
                }
                let raw_tag: String = chars.get(start..end).unwrap_or(&[]).iter().collect();
                let tag = raw_tag
                    .split_whitespace()
                    .next()
                    .unwrap_or_default()
                    .trim_matches('/')
                    .to_ascii_lowercase();
                let is_close = raw_tag.trim_start().starts_with('/');
                match (tag.as_str(), is_close) {
                    ("tr", false) => cur_row.clear(),
                    ("tr", true) => {
                        if in_cell {
                            cur_row.push(clean_inline_ws(&cur_cell));
                            cur_cell.clear();
                            in_cell = false;
                        }
                        if !cur_row.is_empty() {
                            rows.push(std::mem::take(&mut cur_row));
                        }
                    }
                    ("td" | "th", false) => {
                        in_cell = true;
                        cur_cell.clear();
                    }
                    ("td" | "th", true) => {
                        cur_row.push(clean_inline_ws(&cur_cell));
                        cur_cell.clear();
                        in_cell = false;
                    }
                    _ => {}
                }
                i = if end < chars.len() { end + 1 } else { end };
            } else {
                let start = i;
                while i < chars.len() && chars.get(i).copied() != Some('<') {
                    i += 1;
                }
                if in_cell {
                    let chunk: String = chars.get(start..i).unwrap_or(&[]).iter().collect();
                    cur_cell.push_str(&decode_html_entities(&chunk));
                }
            }
        }
        if !rows.is_empty() {
            return rows_to_csv(&rows);
        }
    }
    let plain = html_bytes_to_plain_text(bytes);
    plain_text_to_csv(&plain)
}

fn strip_html_block(input: &str, tag: &str) -> String {
    let open_pat = format!("<{tag}");
    let close_pat = format!("</{tag}>");
    let mut result = String::with_capacity(input.len());
    let mut rest = input;
    loop {
        let lower = rest.to_ascii_lowercase();
        let Some(start) = lower.find(&open_pat) else {
            result.push_str(rest);
            break;
        };
        if let Some(before) = rest.get(..start) {
            result.push_str(before);
        }
        let after_open = lower.get(start..).unwrap_or_default();
        if let Some(close_rel) = after_open.find(&close_pat) {
            let resume = start + close_rel + close_pat.len();
            rest = rest.get(resume..).unwrap_or_default();
        } else {
            break;
        }
    }
    result
}

fn decode_html_entities(s: &str) -> String {
    s.replace("&nbsp;", " ")
        .replace("&amp;", "&")
        .replace("&lt;", "<")
        .replace("&gt;", ">")
        .replace("&quot;", "\"")
        .replace("&#39;", "'")
        .replace("&apos;", "'")
}

fn clean_inline_ws(s: &str) -> String {
    s.split_whitespace().collect::<Vec<_>>().join(" ")
}

fn collapse_blank_lines(s: &str) -> String {
    let mut out = String::new();
    let mut blank_run = 0u32;
    for line in s.lines() {
        let trimmed = line.trim_end();
        if trimmed.trim().is_empty() {
            blank_run += 1;
            if blank_run <= 1 && !out.is_empty() {
                out.push('\n');
            }
        } else {
            blank_run = 0;
            out.push_str(trimmed);
            out.push('\n');
        }
    }
    out
}

fn parse_csv(csv: &str) -> Vec<Vec<String>> {
    let mut rows: Vec<Vec<String>> = Vec::new();
    let mut row: Vec<String> = Vec::new();
    let mut field = String::new();
    let mut in_quotes = false;
    let chars: Vec<char> = csv.chars().collect();
    let mut i = 0;
    while i < chars.len() {
        let c = chars.get(i).copied().unwrap_or('\0');
        if in_quotes {
            if c == '"' {
                if chars.get(i + 1).copied() == Some('"') {
                    field.push('"');
                    i += 1;
                } else {
                    in_quotes = false;
                }
            } else {
                field.push(c);
            }
        } else {
            match c {
                '"' => in_quotes = true,
                ',' => {
                    row.push(std::mem::take(&mut field));
                }
                '\n' => {
                    row.push(std::mem::take(&mut field));
                    rows.push(std::mem::take(&mut row));
                }
                '\r' => {}
                _ => field.push(c),
            }
        }
        i += 1;
    }
    if !field.is_empty() || !row.is_empty() {
        row.push(field);
        rows.push(row);
    }
    rows
}

fn rows_to_markdown_table(rows: &[Vec<String>]) -> String {
    let max_cols = rows.iter().map(Vec::len).max().unwrap_or(0);
    if max_cols == 0 {
        return String::new();
    }
    let mut out = String::new();
    for (r_idx, row) in rows.iter().enumerate() {
        out.push('|');
        for c in 0..max_cols {
            let cell = row
                .get(c)
                .map(String::as_str)
                .unwrap_or("")
                .replace('|', "\\|")
                .replace('\n', " ");
            out.push(' ');
            out.push_str(cell.trim());
            out.push_str(" |");
        }
        out.push('\n');
        if r_idx == 0 {
            out.push('|');
            for _ in 0..max_cols {
                out.push_str(" --- |");
            }
            out.push('\n');
        }
    }
    out
}

fn csv_to_markdown(csv: &str) -> String {
    let rows = parse_csv(csv);
    rows_to_markdown_table(&rows)
}

fn csv_to_html(csv: &str) -> String {
    let rows = parse_csv(csv);
    let mut out = String::from(
        "<!DOCTYPE html><html><head><meta charset=\"utf-8\"><style>body{font-family:sans-serif;padding:16px}table{border-collapse:collapse;width:100%}th,td{border:1px solid #cbd5e1;padding:6px 10px;text-align:left}th{background:#f1f5f9}</style></head><body><table>\n",
    );
    for (r_idx, row) in rows.iter().enumerate() {
        out.push_str("<tr>");
        let tag = if r_idx == 0 { "th" } else { "td" };
        for cell in row {
            let esc = cell
                .replace('&', "&amp;")
                .replace('<', "&lt;")
                .replace('>', "&gt;");
            out.push_str(&format!("<{tag}>{esc}</{tag}>"));
        }
        out.push_str("</tr>\n");
    }
    out.push_str("</table></body></html>\n");
    out
}

fn plain_text_to_csv(text: &str) -> String {
    let mut rows: Vec<Vec<String>> = Vec::new();
    for line in text.lines() {
        let trimmed = line.trim();
        if trimmed.is_empty() {
            continue;
        }
        let cols: Vec<String> = if trimmed.contains('\t') {
            trimmed.split('\t').map(|s| s.trim().to_string()).collect()
        } else if trimmed.contains("  ") {
            let mut parts = Vec::new();
            let mut cur = String::new();
            let mut spaces = 0u32;
            for ch in trimmed.chars() {
                if ch == ' ' {
                    spaces += 1;
                } else {
                    if spaces >= 2 {
                        parts.push(cur.trim().to_string());
                        cur.clear();
                    } else if spaces == 1 {
                        cur.push(' ');
                    }
                    spaces = 0;
                    cur.push(ch);
                }
            }
            if !cur.trim().is_empty() {
                parts.push(cur.trim().to_string());
            }
            parts
        } else {
            vec![trimmed.to_string()]
        };
        rows.push(cols);
    }
    rows_to_csv(&rows)
}

fn rows_to_csv(rows: &[Vec<String>]) -> String {
    let mut out = String::new();
    for row in rows {
        for (idx, cell) in row.iter().enumerate() {
            if idx > 0 {
                out.push(',');
            }
            if cell.contains(',') || cell.contains('"') || cell.contains('\n') {
                out.push('"');
                out.push_str(&cell.replace('"', "\"\""));
                out.push('"');
            } else {
                out.push_str(cell);
            }
        }
        out.push('\n');
    }
    out
}

/// Pure-Rust zero-dependency ISO PDF 1.7 generator that embeds any decoded image as a crisp JPEG page.
fn image_bytes_to_pdf(bytes: &[u8]) -> Result<Vec<u8>, MobileError> {
    let img = image::load_from_memory(bytes)
        .map_err(|e| MobileError::Open(format!("could not decode image: {e}")))?;
    let rgb = img.to_rgb8();
    let (w, h) = (rgb.width().max(1), rgb.height().max(1));

    let mut jpeg = Vec::new();
    let mut enc = image::codecs::jpeg::JpegEncoder::new_with_quality(&mut jpeg, 88);
    enc.encode(rgb.as_raw(), w, h, image::ExtendedColorType::Rgb8)
        .map_err(|e| MobileError::Command(format!("image JPEG encode failed: {e}")))?;

    let page_w: f64 = 595.0;
    let page_h: f64 = (page_w * f64::from(h) / f64::from(w)).clamp(120.0, 14_400.0);
    let content = format!("q\n{page_w:.2} 0 0 {page_h:.2} 0 0 cm\n/Im0 Do\nQ\n");

    let mut pdf: Vec<u8> = Vec::with_capacity(jpeg.len() + 1024);
    pdf.extend_from_slice(b"%PDF-1.7\n%\xE2\xE3\xCF\xD3\n");

    let mut offsets: Vec<usize> = Vec::with_capacity(6);
    offsets.push(0);

    // 1: Catalog
    offsets.push(pdf.len());
    pdf.extend_from_slice(b"1 0 obj\n<< /Type /Catalog /Pages 2 0 R >>\nendobj\n");

    // 2: Pages
    offsets.push(pdf.len());
    pdf.extend_from_slice(b"2 0 obj\n<< /Type /Pages /Kids [3 0 R] /Count 1 >>\nendobj\n");

    // 3: Page
    offsets.push(pdf.len());
    pdf.extend_from_slice(
        format!(
            "3 0 obj\n<< /Type /Page /Parent 2 0 R /MediaBox [0 0 {page_w:.2} {page_h:.2}] /Resources << /XObject << /Im0 4 0 R >> >> /Contents 5 0 R >>\nendobj\n"
        )
        .as_bytes(),
    );

    // 4: Image XObject
    offsets.push(pdf.len());
    pdf.extend_from_slice(
        format!(
            "4 0 obj\n<< /Type /XObject /Subtype /Image /Width {w} /Height {h} /ColorSpace /DeviceRGB /BitsPerComponent 8 /Filter /DCTDecode /Length {} >>\nstream\n",
            jpeg.len()
        )
        .as_bytes(),
    );
    pdf.extend_from_slice(&jpeg);
    pdf.extend_from_slice(b"\nendstream\nendobj\n");

    // 5: Content stream
    offsets.push(pdf.len());
    pdf.extend_from_slice(
        format!(
            "5 0 obj\n<< /Length {} >>\nstream\n{content}endstream\nendobj\n",
            content.len()
        )
        .as_bytes(),
    );

    let xref_offset = pdf.len();
    pdf.extend_from_slice(format!("xref\n0 {}\n", offsets.len()).as_bytes());
    pdf.extend_from_slice(b"0000000000 65535 f \n");
    for off in offsets.iter().skip(1) {
        pdf.extend_from_slice(format!("{off:010} 00000 n \n").as_bytes());
    }
    pdf.extend_from_slice(
        format!(
            "trailer\n<< /Size {} /Root 1 0 R >>\nstartxref\n{xref_offset}\n%%EOF\n",
            offsets.len()
        )
        .as_bytes(),
    );
    Ok(pdf)
}

fn file_ext(path: &str) -> String {
    Path::new(path)
        .extension()
        .and_then(|e| e.to_str())
        .map(str::to_ascii_lowercase)
        .unwrap_or_default()
}

fn file_stem(path: &str) -> String {
    Path::new(path)
        .file_stem()
        .map(|s| s.to_string_lossy().into_owned())
        .filter(|s| !s.is_empty())
        .unwrap_or_else(|| "document".to_string())
}

fn is_image_ext(ext: &str) -> bool {
    matches!(ext, "jpg" | "jpeg" | "png" | "webp" | "bmp" | "gif")
}

fn sanitize_file_name(name: &str) -> String {
    let cleaned: String = name
        .chars()
        .map(|c| {
            if c.is_ascii_alphanumeric() || matches!(c, '.' | '-' | '_' | ' ') {
                c
            } else {
                '_'
            }
        })
        .collect();
    let trimmed = cleaned.trim().trim_start_matches('.');
    if trimmed.is_empty() {
        "file.bin".to_string()
    } else {
        trimmed.to_string()
    }
}

fn unique_output_path(dir: &Path, name: &str) -> PathBuf {
    let candidate = dir.join(name);
    if !candidate.exists() {
        return candidate;
    }
    let stem = Path::new(name)
        .file_stem()
        .map(|s| s.to_string_lossy().into_owned())
        .unwrap_or_else(|| "file".to_string());
    let ext = Path::new(name)
        .extension()
        .map(|e| format!(".{}", e.to_string_lossy()))
        .unwrap_or_default();
    for n in 1u32..10_000 {
        let next = dir.join(format!("{stem}_{n}{ext}"));
        if !next.exists() {
            return next;
        }
    }
    dir.join(format!("{stem}_copy{ext}"))
}

#[cfg(test)]
mod tests {
    use super::*;

    fn temp_test_dir(tag: &str) -> Result<PathBuf, String> {
        let dir = std::env::temp_dir().join(format!(
            "artefact_toolkit_{tag}_{}",
            std::process::id()
        ));
        if dir.exists() {
            let _ = std::fs::remove_dir_all(&dir);
        }
        std::fs::create_dir_all(&dir).map_err(|e| e.to_string())?;
        Ok(dir)
    }

    #[test]
    fn zip_create_list_extract_roundtrip() -> Result<(), String> {
        let dir = temp_test_dir("zip")?;
        let f1 = dir.join("hello.txt");
        let f2 = dir.join("page.html");
        std::fs::write(&f1, b"Hello Artefact Pro").map_err(|e| e.to_string())?;
        std::fs::write(&f2, b"<h1>Title</h1><p>Body</p>").map_err(|e| e.to_string())?;

        let zip_path = dir.join("bundle.zip");
        let report = zip_create(
            vec![
                f1.to_string_lossy().into_owned(),
                f2.to_string_lossy().into_owned(),
            ],
            zip_path.to_string_lossy().into_owned(),
        )
        .map_err(|e| e.to_string())?;
        assert_eq!(report.entry_count, 2);

        let entries = zip_list(zip_path.to_string_lossy().into_owned()).map_err(|e| e.to_string())?;
        assert_eq!(entries.len(), 2);

        let out_dir = dir.join("extracted");
        let ext_report = zip_extract(
            zip_path.to_string_lossy().into_owned(),
            out_dir.to_string_lossy().into_owned(),
        )
        .map_err(|e| e.to_string())?;
        assert_eq!(ext_report.entry_count, 2);
        assert_eq!(
            std::fs::read(out_dir.join("hello.txt")).map_err(|e| e.to_string())?,
            b"Hello Artefact Pro"
        );
        let _ = std::fs::remove_dir_all(&dir);
        Ok(())
    }

    #[test]
    fn qr_pack_and_unpack_single_and_multi() -> Result<(), String> {
        let dir = temp_test_dir("qr")?;
        let small = dir.join("note.txt");
        std::fs::write(&small, b"Offline QR single chunk test!").map_err(|e| e.to_string())?;
        let packed = qr_pack_file(small.to_string_lossy().into_owned()).map_err(|e| e.to_string())?;
        assert!(packed.is_single_qr);
        assert_eq!(packed.total_chunks, 1);

        let meta = qr_inspect_chunk(packed.chunks.first().cloned().unwrap_or_default());
        assert!(meta.is_valid);
        assert_eq!(meta.file_name.as_deref(), Some("note.txt"));

        let out_dir = dir.join("out");
        let unpacked = qr_unpack_chunks(packed.chunks, out_dir.to_string_lossy().into_owned())
            .map_err(|e| e.to_string())?;
        assert_eq!(
            std::fs::read(&unpacked.output_path).map_err(|e| e.to_string())?,
            b"Offline QR single chunk test!"
        );

        // Multi-chunk test with incompressible pseudo-random bytes (~4 KB)
        let multi = dir.join("multi.bin");
        let mut payload = Vec::with_capacity(4_096);
        let mut x: u32 = 0x1234_5678;
        for _ in 0..4_096 {
            x = x.wrapping_mul(1_664_525).wrapping_add(1_013_904_223);
            payload.push((x >> 24) as u8);
        }
        std::fs::write(&multi, &payload).map_err(|e| e.to_string())?;
        let m_packed = qr_pack_file(multi.to_string_lossy().into_owned()).map_err(|e| e.to_string())?;
        assert!(!m_packed.is_single_qr);
        assert!(m_packed.total_chunks >= 2);
        let m_unpacked = qr_unpack_chunks(m_packed.chunks, out_dir.to_string_lossy().into_owned())
            .map_err(|e| e.to_string())?;
        assert_eq!(
            std::fs::read(&m_unpacked.output_path).map_err(|e| e.to_string())?,
            payload
        );
        let _ = std::fs::remove_dir_all(&dir);
        Ok(())
    }

    #[test]
    fn cross_convert_html_docx_rtf_xlsx_pdf() -> Result<(), String> {
        let dir = temp_test_dir("conv")?;
        let html_path = dir.join("report.html");
        std::fs::write(
            &html_path,
            b"<html><body><h1>Sales</h1><table><tr><th>Item</th><th>Qty</th></tr><tr><td>Apple</td><td>10</td></tr></table></body></html>",
        )
        .map_err(|e| e.to_string())?;

        let session = MobileSession::new();
        let docx_path = dir.join("report.docx");
        let rtf_path = dir.join("report.rtf");
        let xlsx_path = dir.join("report.xlsx");
        let pdf_path = dir.join("report.pdf");
        let back_docx = dir.join("from_pdf.docx");

        session
            .convert_file(
                html_path.to_string_lossy().into_owned(),
                "docx".into(),
                docx_path.to_string_lossy().into_owned(),
            )
            .map_err(|e| e.to_string())?;
        assert!(std::fs::read(&docx_path).map_err(|e| e.to_string())?.starts_with(b"PK\x03\x04"));

        session
            .convert_file(
                docx_path.to_string_lossy().into_owned(),
                "rtf".into(),
                rtf_path.to_string_lossy().into_owned(),
            )
            .map_err(|e| e.to_string())?;
        assert!(std::fs::read(&rtf_path).map_err(|e| e.to_string())?.starts_with(b"{\\rtf"));

        session
            .convert_file(
                html_path.to_string_lossy().into_owned(),
                "xlsx".into(),
                xlsx_path.to_string_lossy().into_owned(),
            )
            .map_err(|e| e.to_string())?;
        assert!(std::fs::read(&xlsx_path).map_err(|e| e.to_string())?.starts_with(b"PK\x03\x04"));

        session
            .convert_file(
                xlsx_path.to_string_lossy().into_owned(),
                "pdf".into(),
                pdf_path.to_string_lossy().into_owned(),
            )
            .map_err(|e| e.to_string())?;
        assert!(std::fs::read(&pdf_path).map_err(|e| e.to_string())?.starts_with(b"%PDF-"));

        session
            .convert_file(
                pdf_path.to_string_lossy().into_owned(),
                "docx".into(),
                back_docx.to_string_lossy().into_owned(),
            )
            .map_err(|e| e.to_string())?;
        assert!(std::fs::read(&back_docx).map_err(|e| e.to_string())?.starts_with(b"PK\x03\x04"));

        let _ = std::fs::remove_dir_all(&dir);
        Ok(())
    }
}
