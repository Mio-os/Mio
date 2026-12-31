//! Windows 非抢占后台窗口操控模块（零物理鼠标/键盘劫持）：
//! - `capture_window_jpeg`：`PrintWindow(hwnd, dc, PW_RENDERFULLCONTENT)` 捕获任意可见或被遮挡的 GPU 加速窗口；
//! - `post_click_hwnd` / `post_text_hwnd`：`PostMessageW` 定向投递窗口消息，不挪动物理光标、不抢占用户焦点。

#[cfg(target_os = "windows")]
mod imp {
    use crate::dpi::ensure_dpi_aware;
    use image::codecs::jpeg::JpegEncoder;
    use image::imageops::FilterType;
    use image::RgbImage;
    use mio_tools::DeviceScreenshot;
    use std::fs::{self, File};
    use std::io::{BufWriter, Write};
    use std::path::Path;
    use std::time::{SystemTime, UNIX_EPOCH};
    use windows::Win32::Foundation::{HWND, LPARAM, POINT, RECT, WPARAM};
    use windows::Win32::Graphics::Gdi::{
        CreateCompatibleBitmap, CreateCompatibleDC, DeleteDC, DeleteObject, GetDC, GetDIBits,
        ReleaseDC, ScreenToClient, SelectObject, BITMAPINFO, BITMAPINFOHEADER, BI_RGB,
        DIB_RGB_COLORS, HBITMAP, HDC, HGDIOBJ,
    };
    use windows::Win32::Storage::Xps::{PrintWindow, PRINT_WINDOW_FLAGS};
    use windows::Win32::UI::WindowsAndMessaging::{
        GetWindowRect, IsIconic, IsWindow, PostMessageW, WM_CHAR, WM_LBUTTONDOWN, WM_LBUTTONUP,
        WM_MOUSEMOVE,
    };

    const PW_RENDERFULLCONTENT: PRINT_WINDOW_FLAGS = PRINT_WINDOW_FLAGS(0x0000_0002);
    const MAX_EDGE: u32 = 1280;
    const MAX_CAPTURE_PIXELS: usize = 64_000_000;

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

    /// 捕获指定窗口句柄（即使被其他窗口遮挡也能借 DWM `PW_RENDERFULLCONTENT` 拿到完整画面）。
    pub fn capture_window_jpeg(hwnd_raw: isize, shot_dir: &Path) -> Result<DeviceScreenshot, String> {
        ensure_dpi_aware();
        let hwnd = HWND(hwnd_raw as *mut _);
        unsafe {
            if !IsWindow(Some(hwnd)).as_bool() {
                return Err("目标窗口句柄无效或已关闭".to_string());
            }
            if IsIconic(hwnd).as_bool() {
                return Err("目标窗口当前处于最小化状态，无法后台 PrintWindow 捕获".to_string());
            }
            let mut rect = RECT::default();
            GetWindowRect(hwnd, &mut rect)
                .map_err(|e| format!("GetWindowRect 失败: {e}"))?;
            let w_i32 = rect.right - rect.left;
            let h_i32 = rect.bottom - rect.top;
            if w_i32 <= 0 || h_i32 <= 0 || w_i32 > 16_384 || h_i32 > 16_384 {
                return Err(format!("窗口尺寸非法或超出截屏上限：{w_i32}x{h_i32}"));
            }
            let pixel_count = (w_i32 as usize)
                .checked_mul(h_i32 as usize)
                .ok_or_else(|| format!("窗口像素总数溢出：{w_i32}x{h_i32}"))?;
            if pixel_count > MAX_CAPTURE_PIXELS {
                return Err(format!(
                    "窗口像素总数超出截屏内存上限（{w_i32}x{h_i32} = {pixel_count} > {MAX_CAPTURE_PIXELS}）"
                ));
            }
            let bgra_len = pixel_count
                .checked_mul(4)
                .ok_or_else(|| "窗口截屏 BGRA 缓冲溢出".to_string())?;
            let rgb_len = pixel_count
                .checked_mul(3)
                .ok_or_else(|| "窗口截屏 RGB 缓冲溢出".to_string())?;

            let screen_dc = GetDC(None);
            if screen_dc.is_invalid() {
                return Err("GetDC 失败".to_string());
            }
            let _screen_guard = DcGuard(screen_dc);

            let mem_dc = CreateCompatibleDC(Some(screen_dc));
            if mem_dc.is_invalid() {
                return Err("CreateCompatibleDC 失败".to_string());
            }
            let _mem_guard = MemDcGuard(mem_dc);

            let bmp = CreateCompatibleBitmap(screen_dc, w_i32, h_i32);
            if bmp.is_invalid() {
                return Err("CreateCompatibleBitmap 失败".to_string());
            }
            let _bmp_guard = BitmapGuard(bmp);

            let prev = SelectObject(mem_dc, HGDIOBJ(bmp.0));
            let printed = PrintWindow(hwnd, mem_dc, PW_RENDERFULLCONTENT).as_bool();
            if !printed {
                SelectObject(mem_dc, prev);
                return Err("PrintWindow(PW_RENDERFULLCONTENT) 返回失败".to_string());
            }

            let mut bmi = BITMAPINFO {
                bmiHeader: BITMAPINFOHEADER {
                    biSize: std::mem::size_of::<BITMAPINFOHEADER>() as u32,
                    biWidth: w_i32,
                    biHeight: -h_i32,
                    biPlanes: 1,
                    biBitCount: 32,
                    biCompression: BI_RGB.0,
                    ..Default::default()
                },
                ..Default::default()
            };
            let mut bgra = vec![0u8; bgra_len];
            let lines = GetDIBits(
                mem_dc,
                bmp,
                0,
                h_i32 as u32,
                Some(bgra.as_mut_ptr() as *mut _),
                &mut bmi,
                DIB_RGB_COLORS,
            );
            SelectObject(mem_dc, prev);
            if lines == 0 {
                return Err("GetDIBits 读取 PrintWindow 像素失败".to_string());
            }

            let w = w_i32 as u32;
            let h = h_i32 as u32;
            let mut rgb = Vec::with_capacity(rgb_len);
            let (pixels, _) = bgra.as_chunks::<4>();
            for px in pixels {
                rgb.push(px[2]);
                rgb.push(px[1]);
                rgb.push(px[0]);
            }
            let img = RgbImage::from_raw(w, h, rgb)
                .ok_or_else(|| "窗口截屏像素尺寸异常".to_string())?;
            let (out_w, out_h, final_img) = if w.max(h) > MAX_EDGE {
                let scale = (MAX_EDGE as f64) / (w.max(h) as f64);
                let nw = ((w as f64 * scale).round() as u32).max(1);
                let nh = ((h as f64 * scale).round() as u32).max(1);
                (nw, nh, image::imageops::resize(&img, nw, nh, FilterType::Triangle))
            } else {
                (w, h, img)
            };

            fs::create_dir_all(shot_dir)
                .map_err(|e| format!("无法创建截图目录: {e}"))?;
            crate::screenshot::prune_old_shots(shot_dir, crate::screenshot::MAX_KEEP);
            let ts = SystemTime::now()
                .duration_since(UNIX_EPOCH)
                .map(|d| d.as_millis())
                .unwrap_or(0);
            let suffix = &uuid::Uuid::new_v4().simple().to_string()[..6];
            let out_file = shot_dir.join(format!("win_{ts}_{suffix}.jpg"));
            let file = File::create(&out_file).map_err(|e| format!("创建窗口截图失败: {e}"))?;
            let mut writer = BufWriter::new(file);
            JpegEncoder::new_with_quality(&mut writer, 82)
                .encode_image(&final_img)
                .map_err(|e| format!("窗口截图编码失败: {e}"))?;
            writer
                .flush()
                .map_err(|e| format!("窗口截图写入刷盘失败: {e}"))?;

            Ok(DeviceScreenshot {
                file_uri: format!(
                    "file:///{}",
                    out_file
                        .to_string_lossy()
                        .replace('\\', "/")
                        .trim_start_matches('/')
                ),
                screen_width: w,
                screen_height: h,
                image_width: out_w,
                image_height: out_h,
            })
        }
    }

    /// 非抢占后台点击：按屏幕坐标换算客户区坐标后经 `PostMessageW` 投递，绝不挪动物理鼠标光标。
    pub fn post_click_hwnd(hwnd_raw: isize, screen_x: i32, screen_y: i32) -> Result<(), String> {
        let hwnd = HWND(hwnd_raw as *mut _);
        unsafe {
            if !IsWindow(Some(hwnd)).as_bool() {
                return Err("目标窗口无效".to_string());
            }
            let mut pt = POINT {
                x: screen_x,
                y: screen_y,
            };
            if !ScreenToClient(hwnd, &mut pt).as_bool() {
                return Err("ScreenToClient 坐标换算失败".to_string());
            }
            let lparam = LPARAM((((pt.y as u32) & 0xFFFF) << 16 | ((pt.x as u32) & 0xFFFF)) as isize);
            let _ = PostMessageW(Some(hwnd), WM_MOUSEMOVE, WPARAM(0), lparam);
            PostMessageW(Some(hwnd), WM_LBUTTONDOWN, WPARAM(0x0001), lparam)
                .map_err(|e| format!("PostMessageW(WM_LBUTTONDOWN) 失败: {e}"))?;
            PostMessageW(Some(hwnd), WM_LBUTTONUP, WPARAM(0), lparam)
                .map_err(|e| format!("PostMessageW(WM_LBUTTONUP) 失败: {e}"))?;
            Ok(())
        }
    }

    /// 非抢占后台文字投递：逐 UTF-16 码元投递 `WM_CHAR`，不碰剪贴板也不抢键盘焦点。
    pub fn post_text_hwnd(hwnd_raw: isize, text: &str) -> Result<(), String> {
        let hwnd = HWND(hwnd_raw as *mut _);
        unsafe {
            if !IsWindow(Some(hwnd)).as_bool() {
                return Err("目标窗口无效".to_string());
            }
            for unit in text.encode_utf16() {
                PostMessageW(Some(hwnd), WM_CHAR, WPARAM(unit as usize), LPARAM(0))
                    .map_err(|e| format!("PostMessageW(WM_CHAR) 失败: {e}"))?;
            }
            Ok(())
        }
    }
}

#[cfg(target_os = "windows")]
pub use imp::{capture_window_jpeg, post_click_hwnd, post_text_hwnd};
