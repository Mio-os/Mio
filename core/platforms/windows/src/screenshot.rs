//! 原生 Win32 GDI BitBlt 物理像素截屏 + 等比 JPEG 缩放落盘（零外部进程，~15ms）。

#[cfg(target_os = "windows")]
mod imp {
    use crate::dpi::primary_screen_size;
    use image::codecs::jpeg::JpegEncoder;
    use image::imageops::FilterType;
    use image::RgbImage;
    use mio_tools::DeviceScreenshot;
    use std::fs::{self, File};
    use std::io::{BufWriter, Write};
    use std::path::Path;
    use std::time::{SystemTime, UNIX_EPOCH};
    use windows::Win32::Graphics::Gdi::{
        BitBlt, CreateCompatibleBitmap, CreateCompatibleDC, DeleteDC, DeleteObject, GetDC,
        GetDIBits, ReleaseDC, SelectObject, BITMAPINFO, BITMAPINFOHEADER, BI_RGB, DIB_RGB_COLORS,
        HBITMAP, HDC, HGDIOBJ, SRCCOPY,
    };

    const MAX_EDGE: u32 = 1280;
    const MAX_CAPTURE_PIXELS: usize = 64_000_000;
    pub(crate) const MAX_KEEP: usize = 16;

    struct DcGuard(HDC);
    impl Drop for DcGuard {
        fn drop(&mut self) {
            unsafe {
                let _ = ReleaseDC(None, self.0);
            }
        }
    }

    struct MemDcGuard(HDC);
    impl Drop for MemDcGuard {
        fn drop(&mut self) {
            unsafe {
                let _ = DeleteDC(self.0);
            }
        }
    }

    struct BitmapGuard(HBITMAP);
    impl Drop for BitmapGuard {
        fn drop(&mut self) {
            unsafe {
                let _ = DeleteObject(HGDIOBJ(self.0 .0));
            }
        }
    }

    pub fn capture_screen_jpeg(shot_dir: &Path) -> Result<DeviceScreenshot, String> {
        fs::create_dir_all(shot_dir)
            .map_err(|e| format!("无法创建截图目录 {}: {e}", shot_dir.display()))?;
        let (w_i32, h_i32) = primary_screen_size()?;
        if w_i32 <= 0 || h_i32 <= 0 || w_i32 > 16_384 || h_i32 > 16_384 {
            return Err(format!("屏幕尺寸非法或超出截屏上限：{w_i32}x{h_i32}"));
        }
        let pixel_count = (w_i32 as usize)
            .checked_mul(h_i32 as usize)
            .ok_or_else(|| format!("屏幕像素总数溢出：{w_i32}x{h_i32}"))?;
        if pixel_count > MAX_CAPTURE_PIXELS {
            return Err(format!(
                "屏幕像素总数超出截屏内存上限（{w_i32}x{h_i32} = {pixel_count} > {MAX_CAPTURE_PIXELS}）"
            ));
        }
        let rgb_len = pixel_count
            .checked_mul(3)
            .ok_or_else(|| "截屏 RGB 缓冲溢出".to_string())?;
        let w = w_i32 as u32;
        let h = h_i32 as u32;

        let bgra = capture_primary_bgra(w_i32, h_i32)?;
        let mut rgb = Vec::with_capacity(rgb_len);
        let (pixels, _) = bgra.as_chunks::<4>();
        for px in pixels {
            rgb.push(px[2]); // R
            rgb.push(px[1]); // G
            rgb.push(px[0]); // B
        }
        let img = RgbImage::from_raw(w, h, rgb)
            .ok_or_else(|| "截屏像素缓冲尺寸异常".to_string())?;

        let (out_w, out_h, final_img) = if w.max(h) > MAX_EDGE {
            let scale = (MAX_EDGE as f64) / (w.max(h) as f64);
            let nw = ((w as f64 * scale).round() as u32).max(1);
            let nh = ((h as f64 * scale).round() as u32).max(1);
            let resized = image::imageops::resize(&img, nw, nh, FilterType::Triangle);
            (nw, nh, resized)
        } else {
            (w, h, img)
        };

        prune_old_shots(shot_dir, MAX_KEEP);
        let ts = SystemTime::now()
            .duration_since(UNIX_EPOCH)
            .map(|d| d.as_millis())
            .unwrap_or(0);
        let suffix = &uuid::Uuid::new_v4().simple().to_string()[..6];
        let out_file = shot_dir.join(format!("shot_{ts}_{suffix}.jpg"));
        let file =
            File::create(&out_file).map_err(|e| format!("创建截图文件失败: {e}"))?;
        let mut writer = BufWriter::new(file);
        let mut encoder = JpegEncoder::new_with_quality(&mut writer, 82);
        encoder
            .encode_image(&final_img)
            .map_err(|e| format!("截图 JPEG 编码失败: {e}"))?;
        writer
            .flush()
            .map_err(|e| format!("截图写入刷盘失败: {e}"))?;

        let uri = format!(
            "file:///{}",
            out_file
                .to_string_lossy()
                .replace('\\', "/")
                .trim_start_matches('/')
        );
        Ok(DeviceScreenshot {
            file_uri: uri,
            screen_width: w,
            screen_height: h,
            image_width: out_w,
            image_height: out_h,
        })
    }

    fn capture_primary_bgra(w: i32, h: i32) -> Result<Vec<u8>, String> {
        unsafe {
            let screen_dc = GetDC(None);
            if screen_dc.is_invalid() {
                return Err(
                    "Windows 截屏不可用：当前处于锁屏、断开远程桌面或无交互桌面会话".to_string(),
                );
            }
            let _screen_guard = DcGuard(screen_dc);

            let mem_dc = CreateCompatibleDC(Some(screen_dc));
            if mem_dc.is_invalid() {
                return Err("CreateCompatibleDC 失败".to_string());
            }
            let _mem_guard = MemDcGuard(mem_dc);

            let bmp = CreateCompatibleBitmap(screen_dc, w, h);
            if bmp.is_invalid() {
                return Err("CreateCompatibleBitmap 失败".to_string());
            }
            let _bmp_guard = BitmapGuard(bmp);

            let prev = SelectObject(mem_dc, HGDIOBJ(bmp.0));
            let blt_res = BitBlt(mem_dc, 0, 0, w, h, Some(screen_dc), 0, 0, SRCCOPY);
            if let Err(e) = blt_res {
                SelectObject(mem_dc, prev);
                return Err(format!(
                    "Windows 截屏不可用（BitBlt 失败，可能处于锁屏或无交互会话）: {e}"
                ));
            }

            let mut bmi = BITMAPINFO {
                bmiHeader: BITMAPINFOHEADER {
                    biSize: std::mem::size_of::<BITMAPINFOHEADER>() as u32,
                    biWidth: w,
                    biHeight: -h, // 负高度 = 自顶向下像素排布，免垂直翻转
                    biPlanes: 1,
                    biBitCount: 32,
                    biCompression: BI_RGB.0,
                    ..Default::default()
                },
                ..Default::default()
            };
            let mut buf = vec![0u8; (w as usize) * (h as usize) * 4];
            let lines = GetDIBits(
                mem_dc,
                bmp,
                0,
                h as u32,
                Some(buf.as_mut_ptr() as *mut _),
                &mut bmi,
                DIB_RGB_COLORS,
            );
            SelectObject(mem_dc, prev);
            if lines == 0 {
                return Err("GetDIBits 提取截屏像素失败".to_string());
            }
            Ok(buf)
        }
    }

    pub(crate) fn prune_old_shots(dir: &Path, keep: usize) {
        let Ok(rd) = fs::read_dir(dir) else {
            return;
        };
        let mut shots: Vec<_> = rd
            .flatten()
            .filter(|e| {
                e.file_name()
                    .to_str()
                    .map(|n| {
                        let low = n.to_ascii_lowercase();
                        (low.starts_with("shot_") || low.starts_with("win_")) && low.ends_with(".jpg")
                    })
                    .unwrap_or(false)
            })
            .collect();
        if shots.len() < keep {
            return;
        }
        shots.sort_by_key(|e| {
            e.metadata()
                .and_then(|m| m.modified())
                .unwrap_or(UNIX_EPOCH)
        });
        let remove_count = shots.len().saturating_sub(keep.saturating_sub(1));
        for entry in shots.into_iter().take(remove_count) {
            let _ = fs::remove_file(entry.path());
        }
    }
}

#[cfg(target_os = "windows")]
pub use imp::capture_screen_jpeg;
#[cfg(target_os = "windows")]
pub(crate) use imp::{prune_old_shots, MAX_KEEP};
