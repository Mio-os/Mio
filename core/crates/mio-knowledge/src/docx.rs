//! 知识库文档正文提取器：
//! - 统一处理 `.docx`（有界读取 `word/document.xml` 防 Zip-Bomb，完整还原段落/换行/制表符及命名与数字 XML 实体）
//! - 兼容 `.html`/`.htm`（纯文本提取）与带 UTF-8 BOM 的纯文本/Markdown/代码文件
//! - 跨核读取 `knowledge_document_source` 时自动识别原始 `.docx` 字节流（`PK\x03\x04`）并解码为可读正文。

use std::io::Read;

/// `word/document.xml` 解压上限（32 MiB，防止恶意 DOCX Zip-Bomb 耗尽内存）。
const MAX_DOCX_XML_BYTES: u64 = 32 * 1024 * 1024;

/// 校验并提取上传文档的可见正文文本；拒绝 `.pdf`/`.xlsx`/`.pptx`/未知二进制文件。
pub fn extract_document_text(file_name: &str, mime: &str, bytes: &[u8]) -> Result<String, String> {
    let lower_name = file_name.trim().to_ascii_lowercase();
    let lower_mime = mime.trim().to_ascii_lowercase();
    let is_docx = lower_name.ends_with(".docx")
        || lower_mime.contains("wordprocessingml.document");
    if is_docx {
        return extract_docx_text(file_name, bytes);
    }

    let unsupported_ext = [
        ".pdf", ".xlsx", ".xls", ".pptx", ".ppt", ".doc", ".zip", ".png", ".jpg", ".jpeg", ".webp",
        ".mp4",
    ]
    .iter()
    .any(|ext| lower_name.ends_with(ext));
    let is_pdf_magic = bytes.starts_with(b"%PDF-");
    let is_zip_magic = bytes.starts_with(b"PK\x03\x04");
    if unsupported_ext || is_pdf_magic || is_zip_magic {
        return Err(format!(
            "暂不支持直接解析二进制文档「{file_name}」；当前原生支持 .txt / .md / .docx / .html / .json / .csv / 代码文本，请转换后再导入。"
        ));
    }

    let sample = &bytes[..bytes.len().min(8192)];
    if sample.contains(&0u8) {
        return Err(format!(
            "检测到二进制文件「{file_name}」（包含 NUL 字节），无法作为纯文本建立知识库索引。"
        ));
    }
    let stripped = bytes.strip_prefix(&[0xEF, 0xBB, 0xBF]).unwrap_or(bytes);
    let raw_text = std::str::from_utf8(stripped)
        .map(ToOwned::to_owned)
        .map_err(|_| {
            format!(
                "文档「{file_name}」不是有效的 UTF-8 文本，请转为 UTF-8 纯文本或 .docx 后再导入。"
            )
        })?;
    let trimmed = if lower_name.ends_with(".html")
        || lower_name.ends_with(".htm")
        || lower_mime.contains("text/html")
    {
        mio_tools::html_to_plain_text(&raw_text)
    } else {
        raw_text
    };
    if trimmed.trim().is_empty() {
        return Err(format!("文档「{file_name}」未提取到有效文本内容。"));
    }
    Ok(trimmed)
}

/// 读取 `knowledge_document_source` 落盘的原始字节（同时兼容 JVM 写入的原始 DOCX 字节流与纯文本字节流）。
pub fn decode_stored_source_bytes(file_name: &str, mime: &str, raw: &[u8]) -> String {
    let lower_name = file_name.trim().to_ascii_lowercase();
    let lower_mime = mime.trim().to_ascii_lowercase();
    let looks_docx = raw.starts_with(b"PK\x03\x04")
        || lower_name.ends_with(".docx")
        || lower_mime.contains("wordprocessingml.document");
    if looks_docx {
        if let Ok(text) = extract_docx_text(file_name, raw) {
            return text;
        }
    }
    let stripped = raw.strip_prefix(&[0xEF, 0xBB, 0xBF]).unwrap_or(raw);
    String::from_utf8_lossy(stripped).to_string()
}

pub fn extract_docx_text(file_name: &str, bytes: &[u8]) -> Result<String, String> {
    let cursor = std::io::Cursor::new(bytes);
    let mut archive = zip::ZipArchive::new(cursor)
        .map_err(|e| format!("DOCX 文件「{file_name}」损坏或非标准压缩包：{e}"))?;
    let entry = archive
        .by_name("word/document.xml")
        .map_err(|_| format!("DOCX 文件「{file_name}」缺少 word/document.xml 正文节。"))?;
    let mut xml_bytes = Vec::new();
    entry
        .take(MAX_DOCX_XML_BYTES + 1)
        .read_to_end(&mut xml_bytes)
        .map_err(|e| format!("读取 DOCX 正文 XML 失败：{e}"))?;
    if xml_bytes.len() as u64 > MAX_DOCX_XML_BYTES {
        return Err(format!(
            "DOCX 文件「{file_name}」正文 XML 超过 {} MiB 安全上限，已拒绝解压。",
            MAX_DOCX_XML_BYTES / (1024 * 1024)
        ));
    }
    let doc_xml = String::from_utf8_lossy(&xml_bytes);

    let mut out = String::new();
    let mut rest = doc_xml.as_ref();
    let mut del_depth: usize = 0;
    let mut instr_depth: usize = 0;
    while let Some(lt) = rest.find('<') {
        let after_lt = &rest[lt + 1..];
        if after_lt.starts_with("!--") {
            let Some(end) = after_lt.find("-->") else {
                break;
            };
            rest = &after_lt[end + 3..];
            continue;
        }
        if after_lt.starts_with("![CDATA[") {
            let Some(end) = after_lt.find("]]>") else {
                break;
            };
            rest = &after_lt[end + 3..];
            continue;
        }
        let Some(gt) = find_xml_tag_end(after_lt) else {
            break;
        };
        let tag = &after_lt[..gt];
        rest = &after_lt[gt + 1..];
        let trimmed_tag = tag.trim();
        let self_closing = trimmed_tag.ends_with('/');
        let tag_name = trimmed_tag
            .trim_end_matches('/')
            .split_whitespace()
            .next()
            .unwrap_or("");
        match tag_name {
            "w:del" if !self_closing => {
                del_depth += 1;
                continue;
            }
            "/w:del" => {
                del_depth = del_depth.saturating_sub(1);
                continue;
            }
            "w:instrText" if !self_closing => {
                instr_depth += 1;
                continue;
            }
            "/w:instrText" => {
                instr_depth = instr_depth.saturating_sub(1);
                continue;
            }
            _ => {}
        }
        if del_depth > 0 || instr_depth > 0 {
            continue;
        }
        if tag_name == "/w:p" || tag_name == "w:br" {
            if !out.ends_with('\n') && !out.is_empty() {
                out.push('\n');
            }
        } else if tag_name == "w:tab" {
            out.push('\t');
        } else if tag_name == "w:t" && !self_closing {
            if let Some(close) = rest.find("</w:t>") {
                out.push_str(&decode_xml_entities(&rest[..close]));
                rest = &rest[close + 6..];
            }
        }
    }
    let cleaned = out.trim().to_string();
    if cleaned.is_empty() {
        return Err(format!("DOCX 文件「{file_name}」中未提取到可见正文文字。"));
    }
    Ok(cleaned)
}

fn find_xml_tag_end(s: &str) -> Option<usize> {
    let mut quote: Option<u8> = None;
    for (idx, b) in s.bytes().enumerate() {
        match quote {
            Some(q) => {
                if b == q {
                    quote = None;
                }
            }
            None => match b {
                b'"' | b'\'' => quote = Some(b),
                b'>' => return Some(idx),
                _ => {}
            },
        }
    }
    None
}

fn decode_xml_entities(raw: &str) -> String {
    let mut out = String::with_capacity(raw.len());
    let mut rest = raw;
    while let Some(amp) = rest.find('&') {
        out.push_str(&rest[..amp]);
        let after = &rest[amp + 1..];
        if let Some(semi) = after.find(';').filter(|&idx| idx <= 12) {
            let entity = &after[..semi];
            let decoded = match entity {
                "amp" => Some('&'),
                "lt" => Some('<'),
                "gt" => Some('>'),
                "quot" => Some('"'),
                "apos" => Some('\''),
                _ if entity.starts_with("#x") || entity.starts_with("#X") => {
                    u32::from_str_radix(&entity[2..], 16)
                        .ok()
                        .and_then(char::from_u32)
                }
                _ if entity.starts_with('#') => entity[1..]
                    .parse::<u32>()
                    .ok()
                    .and_then(char::from_u32),
                _ => None,
            };
            if let Some(ch) = decoded {
                out.push(ch);
                rest = &after[semi + 1..];
                continue;
            }
        }
        out.push('&');
        rest = after;
    }
    out.push_str(rest);
    out
}

#[cfg(test)]
mod tests {
    use super::*;
    use std::io::Write;

    #[test]
    fn extracts_docx_entities_and_decodes_stored_docx_source() {
        let mut cursor = std::io::Cursor::new(Vec::new());
        {
            let mut zw = zip::ZipWriter::new(&mut cursor);
            let opts = zip::write::SimpleFileOptions::default();
            zw.start_file("word/document.xml", opts).unwrap();
            zw.write_all(
                br#"<?xml version="1.0"?><w:document><w:body><w:p><w:r><w:t>Hello &amp; &#65; &#x42;</w:t></w:r></w:p><w:p><w:r><w:t>Line 2</w:t></w:r></w:p></w:body></w:document>"#,
            )
            .unwrap();
            zw.finish().unwrap();
        }
        let docx = cursor.into_inner();
        let text = extract_document_text("spec.docx", "application/octet-stream", &docx).unwrap();
        assert!(text.contains("Hello & A B"), "got: {text}");
        assert!(text.contains("Line 2"));

        let decoded = decode_stored_source_bytes("spec.docx", "", &docx);
        assert!(decoded.contains("Hello & A B"));

        let bom_txt = b"\xEF\xBB\xBFhello bom";
        assert_eq!(
            extract_document_text("note.txt", "text/plain", bom_txt).unwrap(),
            "hello bom"
        );
        let pdf_err =
            extract_document_text("report.pdf", "application/pdf", b"%PDF-1.7\n...").unwrap_err();
        assert!(pdf_err.contains("暂不支持"));
    }

    #[test]
    fn docx_skips_tracked_deletions_instr_text_and_handles_gt_in_quoted_attributes() {
        let mut cursor = std::io::Cursor::new(Vec::new());
        {
            let mut zw = zip::ZipWriter::new(&mut cursor);
            let opts = zip::write::SimpleFileOptions::default();
            zw.start_file("word/document.xml", opts).unwrap();
            zw.write_all(
                br#"<?xml version="1.0"?>
                <w:document><w:body>
                  <w:p w:custom="a>b">
                    <w:r><w:t xml:space="preserve" w:attr="1>0">Visible </w:t></w:r>
                    <w:del w:id="1" w:author="Alice"><w:r><w:delText>DeletedText</w:delText><w:t>DeletedNestedT</w:t></w:r></w:del>
                    <w:r><w:instrText xml:space="preserve"> HYPERLINK "https://evil.example" </w:instrText></w:r>
                    <w:r><w:t>After</w:t></w:r>
                  </w:p>
                </w:body></w:document>"#,
            )
            .unwrap();
            zw.finish().unwrap();
        }
        let docx = cursor.into_inner();
        let text = extract_docx_text("tracked.docx", &docx).unwrap();
        assert_eq!(text, "Visible After");
        assert!(!text.contains("DeletedText"));
        assert!(!text.contains("DeletedNestedT"));
        assert!(!text.contains("HYPERLINK"));
        assert!(!text.contains("w:attr"));
    }
}
