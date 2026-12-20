//! 原生 Win32 `SendInput` 键鼠操控（零 PowerShell 冷启，<1ms 响应，兼容多屏物理坐标）。

#[cfg(target_os = "windows")]
mod imp {
    use crate::dpi::virtual_screen_bounds;
    use std::mem::size_of;
    use std::time::Duration;
    use windows::Win32::UI::Input::KeyboardAndMouse::{
        SendInput, INPUT, INPUT_0, INPUT_KEYBOARD, INPUT_MOUSE, KEYBDINPUT, KEYEVENTF_KEYUP,
        MOUSEEVENTF_HWHEEL, MOUSEEVENTF_LEFTDOWN, MOUSEEVENTF_LEFTUP, MOUSEEVENTF_MIDDLEDOWN,
        MOUSEEVENTF_MIDDLEUP, MOUSEEVENTF_RIGHTDOWN, MOUSEEVENTF_RIGHTUP, MOUSEEVENTF_WHEEL,
        MOUSEINPUT, VIRTUAL_KEY,
    };
    use windows::Win32::UI::WindowsAndMessaging::SetCursorPos;

    fn send_mouse_flags(flags: windows::Win32::UI::Input::KeyboardAndMouse::MOUSE_EVENT_FLAGS, data: u32) -> Result<(), String> {
        let input = INPUT {
            r#type: INPUT_MOUSE,
            Anonymous: INPUT_0 {
                mi: MOUSEINPUT {
                    mouseData: data,
                    dwFlags: flags,
                    ..Default::default()
                },
            },
        };
        let sent = unsafe { SendInput(&[input], size_of::<INPUT>() as i32) };
        if sent == 0 {
            return Err("Win32 SendInput 鼠标指令投递失败（目标窗口可能处于更高权限 UAC 保护）".to_string());
        }
        Ok(())
    }

    fn send_key(vk: u16, key_up: bool) -> Result<(), String> {
        let flags = if key_up {
            KEYEVENTF_KEYUP
        } else {
            Default::default()
        };
        let input = INPUT {
            r#type: INPUT_KEYBOARD,
            Anonymous: INPUT_0 {
                ki: KEYBDINPUT {
                    wVk: VIRTUAL_KEY(vk),
                    dwFlags: flags,
                    ..Default::default()
                },
            },
        };
        let sent = unsafe { SendInput(&[input], size_of::<INPUT>() as i32) };
        if sent == 0 {
            return Err("Win32 SendInput 键盘指令投递失败".to_string());
        }
        Ok(())
    }

    fn check_bounds(x: i32, y: i32) -> Result<(), String> {
        let (left, top, right, bottom) = virtual_screen_bounds();
        if x < left || y < top || x >= right || y >= bottom {
            return Err(format!(
                "坐标 ({x}, {y}) 超出虚拟桌面边界 [{left},{top}]..[{right},{bottom}]"
            ));
        }
        Ok(())
    }

    pub fn tap(x: i32, y: i32, button: &str, double_click: bool) -> Result<String, String> {
        check_bounds(x, y)?;
        unsafe {
            SetCursorPos(x, y).map_err(|e| format!("SetCursorPos({x}, {y}) 失败: {e}"))?;
        }
        std::thread::sleep(Duration::from_millis(20));

        let (down, up, verb) = match button {
            "right" => (
                MOUSEEVENTF_RIGHTDOWN,
                MOUSEEVENTF_RIGHTUP,
                if double_click { "右键双击" } else { "右键点击" },
            ),
            "middle" => (
                MOUSEEVENTF_MIDDLEDOWN,
                MOUSEEVENTF_MIDDLEUP,
                if double_click { "中键双击" } else { "中键点击" },
            ),
            _ => (
                MOUSEEVENTF_LEFTDOWN,
                MOUSEEVENTF_LEFTUP,
                if double_click { "双击" } else { "点击" },
            ),
        };

        let clicks = if double_click { 2 } else { 1 };
        for i in 0..clicks {
            send_mouse_flags(down, 0)?;
            std::thread::sleep(Duration::from_millis(20));
            send_mouse_flags(up, 0)?;
            if i + 1 < clicks {
                std::thread::sleep(Duration::from_millis(50));
            }
        }
        Ok(format!("已{verb} ({x}, {y})"))
    }

    pub fn long_press(x: i32, y: i32, duration_ms: u64) -> Result<String, String> {
        check_bounds(x, y)?;
        let dur = duration_ms.clamp(200, 3_000);
        unsafe {
            SetCursorPos(x, y).map_err(|e| format!("SetCursorPos({x}, {y}) 失败: {e}"))?;
        }
        std::thread::sleep(Duration::from_millis(20));
        send_mouse_flags(MOUSEEVENTF_LEFTDOWN, 0)?;
        std::thread::sleep(Duration::from_millis(dur));
        send_mouse_flags(MOUSEEVENTF_LEFTUP, 0)?;
        Ok(format!("已长按 ({x}, {y}) {dur}ms"))
    }

    pub fn swipe(direction: &str, distance: f64) -> Result<String, String> {
        let d = (if distance.is_finite() { distance } else { 0.5 }).clamp(0.1, 1.0);
        let ticks = ((d * 6.0).round() as i32).clamp(1, 12);
        let wheel = 120 * ticks;
        match direction {
            "up" => send_mouse_flags(MOUSEEVENTF_WHEEL, (-wheel) as u32)?,
            "down" => send_mouse_flags(MOUSEEVENTF_WHEEL, wheel as u32)?,
            "left" => send_mouse_flags(MOUSEEVENTF_HWHEEL, wheel as u32)?,
            "right" => send_mouse_flags(MOUSEEVENTF_HWHEEL, (-wheel) as u32)?,
            other => return Err(format!("direction 只支持 up / down / left / right，收到：{other}")),
        }
        Ok(format!("已向 {direction} 滚动（{ticks} 格）"))
    }

    pub fn system_action(action: &str, hotkey: Option<&str>) -> Result<String, String> {
        let combo = match hotkey.map(str::trim).filter(|s| !s.is_empty()) {
            Some(hk) => hk.to_string(),
            None => match action {
                "home" => "win+d".to_string(),
                "recents" => "win+tab".to_string(),
                "back" => "alt+left".to_string(),
                "notifications" => "win+n".to_string(),
                other => {
                    return Err(format!(
                        "action 只支持 back / home / recents / notifications（或传 hotkey），收到：{other}"
                    ))
                }
            },
        };
        let keys: Vec<u16> = combo
            .split('+')
            .map(resolve_vk)
            .collect::<Result<Vec<_>, _>>()?;
        if keys.is_empty() {
            return Err("空的组合键".to_string());
        }
        let mut pressed: Vec<u16> = Vec::with_capacity(keys.len());
        let mut first_err: Option<String> = None;
        for &vk in &keys {
            if let Err(e) = send_key(vk, false) {
                first_err = Some(e);
                break;
            }
            pressed.push(vk);
            std::thread::sleep(Duration::from_millis(12));
        }
        // 无论按下阶段是否中途失败，都按逆序释放所有已按下键，杜绝 Ctrl/Alt/Win 卡死
        for &vk in pressed.iter().rev() {
            if let Err(e) = send_key(vk, true) {
                if first_err.is_none() {
                    first_err = Some(e);
                }
            }
            std::thread::sleep(Duration::from_millis(12));
        }
        if let Some(e) = first_err {
            return Err(e);
        }
        Ok(format!("已执行组合键：{combo}"))
    }

    pub fn send_ctrl_v() -> Result<(), String> {
        const VK_CONTROL: u16 = 0x11;
        const VK_V: u16 = 0x56;
        send_key(VK_CONTROL, false)?;
        std::thread::sleep(Duration::from_millis(12));
        let v_down = send_key(VK_V, false);
        if let Err(e) = v_down {
            let _ = send_key(VK_CONTROL, true);
            return Err(e);
        }
        std::thread::sleep(Duration::from_millis(20));
        let v_up = send_key(VK_V, true);
        std::thread::sleep(Duration::from_millis(12));
        let ctrl_up = send_key(VK_CONTROL, true);
        v_up?;
        ctrl_up?;
        Ok(())
    }

    pub(crate) fn resolve_vk(raw: &str) -> Result<u16, String> {
        let k = raw.trim().to_ascii_lowercase();
        let vk = match k.as_str() {
            "ctrl" | "control" => 0x11,
            "alt" | "menu" => 0x12,
            "shift" => 0x10,
            "win" | "meta" | "super" => 0x5B,
            "enter" | "return" => 0x0D,
            "esc" | "escape" => 0x1B,
            "tab" => 0x09,
            "space" => 0x20,
            "backspace" | "bs" => 0x08,
            "delete" | "del" => 0x2E,
            "up" => 0x26,
            "down" => 0x28,
            "left" => 0x25,
            "right" => 0x27,
            "home" => 0x24,
            "end" => 0x23,
            "pgup" | "pageup" => 0x21,
            "pgdn" | "pagedown" => 0x22,
            "f1" => 0x70,
            "f2" => 0x71,
            "f3" => 0x72,
            "f4" => 0x73,
            "f5" => 0x74,
            "f6" => 0x75,
            "f7" => 0x76,
            "f8" => 0x77,
            "f9" => 0x78,
            "f10" => 0x79,
            "f11" => 0x7A,
            "f12" => 0x7B,
            s if s.len() == 1 => {
                let b = s.as_bytes()[0].to_ascii_uppercase();
                if b.is_ascii_uppercase() || b.is_ascii_digit() {
                    b as u16
                } else {
                    return Err(format!("不支持的按键：{raw}"));
                }
            }
            _ => return Err(format!("不支持的按键：{raw}")),
        };
        Ok(vk)
    }
}

#[cfg(target_os = "windows")]
pub use imp::{long_press, send_ctrl_v, swipe, system_action, tap};
