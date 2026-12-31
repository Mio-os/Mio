use std::sync::Mutex;
use std::time::{Duration, Instant};

const MIN_RECORDABLE_SIDE_PX: u32 = 200;
const MINIMIZED_COORD_SENTINEL: i32 = -30_000;
const FULLSCREEN_TOLERANCE_PX: u32 = 8;
const DEFAULT_MIN_LOGICAL_W: f64 = 560.0;
const DEFAULT_MIN_LOGICAL_H: f64 = 520.0;
const DEFAULT_FALLBACK_LOGICAL_W: f64 = 1200.0;
const DEFAULT_FALLBACK_LOGICAL_H: f64 = 760.0;
const MAXIMIZE_SUPPRESS_WINDOW: Duration = Duration::from_millis(300);
const RESTORE_SUPPRESS_WINDOW: Duration = Duration::from_millis(400);

#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub struct PhysicalRect {
    pub x: i32,
    pub y: i32,
    pub width: u32,
    pub height: u32,
}

impl PhysicalRect {
    pub fn is_valid_normal(self) -> bool {
        self.width >= MIN_RECORDABLE_SIDE_PX
            && self.height >= MIN_RECORDABLE_SIDE_PX
            && self.x > MINIMIZED_COORD_SENTINEL
            && self.y > MINIMIZED_COORD_SENTINEL
    }

    pub fn covers_work_area(self, work_area: PhysicalRect) -> bool {
        self.width.saturating_add(FULLSCREEN_TOLERANCE_PX) >= work_area.width
            && self.height.saturating_add(FULLSCREEN_TOLERANCE_PX) >= work_area.height
    }
}

#[derive(Debug, Default)]
struct WindowBoundsState {
    normal_bounds: Option<PhysicalRect>,
    was_maximized: bool,
    suppress_record_until: Option<Instant>,
}

/// 托管主窗口非最大化状态的真实物理矩形（规避 Windows `decorations: false` 下 `unmaximize()` 丢失
/// `rcNormalPosition` 导致窗口模式仍被撑满全屏的问题）。
#[derive(Default)]
pub struct WindowBoundsManager {
    inner: Mutex<WindowBoundsState>,
}

impl WindowBoundsManager {
    pub fn seed_initial(&self, rect: PhysicalRect) {
        if !rect.is_valid_normal() {
            return;
        }
        if let Ok(mut guard) = self.inner.lock() {
            if guard.normal_bounds.is_none() {
                guard.normal_bounds = Some(rect);
            }
        }
    }

    pub fn record_geometry_event(
        &self,
        rect: PhysicalRect,
        is_maximized: bool,
        is_minimized: bool,
        work_area: Option<PhysicalRect>,
        now: Instant,
    ) {
        let Ok(mut guard) = self.inner.lock() else {
            return;
        };
        let prev_maximized = guard.was_maximized;
        guard.was_maximized = is_maximized;

        if is_maximized || is_minimized || !rect.is_valid_normal() {
            return;
        }
        if let Some(until) = guard.suppress_record_until {
            if now < until {
                return;
            }
        }
        // 外部触发的还原（如 Win+Down 或拖离顶边）若在无边框模式下瞬时回报满屏尺寸，拒绝覆写已保存的正常窗口矩形。
        if prev_maximized {
            if let Some(wa) = work_area {
                if rect.covers_work_area(wa) && guard.normal_bounds.is_some() {
                    return;
                }
            }
        }
        guard.normal_bounds = Some(rect);
    }

    pub fn capture_before_maximize(&self, current_rect: Option<PhysicalRect>, now: Instant) {
        let Ok(mut guard) = self.inner.lock() else {
            return;
        };
        if let Some(rect) = current_rect.filter(|r| r.is_valid_normal()) {
            guard.normal_bounds = Some(rect);
        }
        guard.was_maximized = true;
        guard.suppress_record_until = Some(now + MAXIMIZE_SUPPRESS_WINDOW);
    }

    pub fn prepare_restore_target(
        &self,
        work_area: Option<PhysicalRect>,
        scale_factor: f64,
        now: Instant,
    ) -> Option<PhysicalRect> {
        let Ok(mut guard) = self.inner.lock() else {
            return None;
        };
        guard.was_maximized = false;
        guard.suppress_record_until = Some(now + RESTORE_SUPPRESS_WINDOW);

        let scale = sanitize_scale(scale_factor);
        match (guard.normal_bounds, work_area) {
            (Some(saved), Some(wa)) => Some(clamp_bounds_to_work_area(saved, wa, scale)),
            (Some(saved), None) => Some(saved),
            (None, Some(wa)) => Some(fallback_centered_bounds(wa, scale)),
            (None, None) => None,
        }
    }

    #[cfg(test)]
    fn saved_bounds(&self) -> Option<PhysicalRect> {
        self.inner.lock().ok().and_then(|g| g.normal_bounds)
    }
}

fn sanitize_scale(scale_factor: f64) -> f64 {
    if scale_factor.is_finite() && scale_factor > 0.0 {
        scale_factor
    } else {
        1.0
    }
}

pub fn clamp_bounds_to_work_area(
    bounds: PhysicalRect,
    work_area: PhysicalRect,
    scale_factor: f64,
) -> PhysicalRect {
    let scale = sanitize_scale(scale_factor);
    let min_w = ((DEFAULT_MIN_LOGICAL_W * scale).round() as u32).min(work_area.width.max(1));
    let min_h = ((DEFAULT_MIN_LOGICAL_H * scale).round() as u32).min(work_area.height.max(1));
    let width = bounds.width.clamp(min_w, work_area.width.max(min_w));
    let height = bounds.height.clamp(min_h, work_area.height.max(min_h));

    let max_x = work_area
        .x
        .saturating_add(work_area.width.saturating_sub(width) as i32);
    let max_y = work_area
        .y
        .saturating_add(work_area.height.saturating_sub(height) as i32);
    let x = bounds.x.clamp(work_area.x, max_x.max(work_area.x));
    let y = bounds.y.clamp(work_area.y, max_y.max(work_area.y));

    PhysicalRect {
        x,
        y,
        width,
        height,
    }
}

pub fn fallback_centered_bounds(work_area: PhysicalRect, scale_factor: f64) -> PhysicalRect {
    let scale = sanitize_scale(scale_factor);
    let desired_w = (DEFAULT_FALLBACK_LOGICAL_W * scale).round() as u32;
    let desired_h = (DEFAULT_FALLBACK_LOGICAL_H * scale).round() as u32;
    let width = desired_w.min(work_area.width.max(1));
    let height = desired_h.min(work_area.height.max(1));
    let x = work_area
        .x
        .saturating_add((work_area.width.saturating_sub(width) / 2) as i32);
    let y = work_area
        .y
        .saturating_add((work_area.height.saturating_sub(height) / 2) as i32);
    PhysicalRect {
        x,
        y,
        width,
        height,
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    const WORK_AREA_1080P: PhysicalRect = PhysicalRect {
        x: 0,
        y: 0,
        width: 1920,
        height: 1040,
    };

    #[test]
    fn preserves_user_resized_bounds_across_maximize_and_bogus_fullscreen_unmaximize_events() {
        let mgr = WindowBoundsManager::default();
        let t0 = Instant::now();
        mgr.seed_initial(PhysicalRect {
            x: 100,
            y: 80,
            width: 1200,
            height: 760,
        });

        // 用户手动缩小并移动窗口至 880x610 @ (240, 140)
        let custom = PhysicalRect {
            x: 240,
            y: 140,
            width: 880,
            height: 610,
        };
        mgr.record_geometry_event(custom, false, false, Some(WORK_AREA_1080P), t0);
        assert_eq!(mgr.saved_bounds(), Some(custom));

        // 触发最大化：锁定 custom 矩形
        mgr.capture_before_maximize(Some(custom), t0 + Duration::from_millis(10));
        mgr.record_geometry_event(
            WORK_AREA_1080P,
            true,
            false,
            Some(WORK_AREA_1080P),
            t0 + Duration::from_millis(20),
        );
        assert_eq!(mgr.saved_bounds(), Some(custom));

        // 触发还原：返回 exact custom 矩形；即使紧接着 Windows 无边框回弹一次满屏尺寸（is_maximized=false），也绝不覆写
        let target = mgr.prepare_restore_target(
            Some(WORK_AREA_1080P),
            1.0,
            t0 + Duration::from_millis(500),
        );
        assert_eq!(target, Some(custom));

        mgr.record_geometry_event(
            WORK_AREA_1080P,
            false,
            false,
            Some(WORK_AREA_1080P),
            t0 + Duration::from_millis(550),
        );
        assert_eq!(mgr.saved_bounds(), Some(custom));
    }

    #[test]
    fn ignores_minimized_sentinel_coordinates_and_external_bogus_fullscreen_restore() {
        let mgr = WindowBoundsManager::default();
        let t0 = Instant::now();
        let custom = PhysicalRect {
            x: 180,
            y: 120,
            width: 960,
            height: 640,
        };
        mgr.record_geometry_event(custom, false, false, Some(WORK_AREA_1080P), t0);

        // Windows 最小化时坐标常为 (-32000, -32000)
        mgr.record_geometry_event(
            PhysicalRect {
                x: -32000,
                y: -32000,
                width: 160,
                height: 28,
            },
            false,
            true,
            Some(WORK_AREA_1080P),
            t0 + Duration::from_millis(50),
        );
        assert_eq!(mgr.saved_bounds(), Some(custom));

        // 最大化后由系统外部快捷键还原但回报满屏尺寸：不污染 custom
        mgr.record_geometry_event(
            WORK_AREA_1080P,
            true,
            false,
            Some(WORK_AREA_1080P),
            t0 + Duration::from_millis(100),
        );
        mgr.record_geometry_event(
            WORK_AREA_1080P,
            false,
            false,
            Some(WORK_AREA_1080P),
            t0 + Duration::from_millis(600),
        );
        assert_eq!(mgr.saved_bounds(), Some(custom));
    }

    #[test]
    fn clamps_offscreen_saved_bounds_after_monitor_change_and_falls_back_centered() {
        let small_wa = PhysicalRect {
            x: 0,
            y: 0,
            width: 1366,
            height: 728,
        };
        let offscreen = PhysicalRect {
            x: 2400,
            y: 900,
            width: 1600,
            height: 900,
        };
        let clamped = clamp_bounds_to_work_area(offscreen, small_wa, 1.0);
        assert_eq!(clamped.width, 1366);
        assert_eq!(clamped.height, 728);
        assert_eq!(clamped.x, 0);
        assert_eq!(clamped.y, 0);

        let mgr = WindowBoundsManager::default();
        let fallback = mgr.prepare_restore_target(Some(WORK_AREA_1080P), 1.0, Instant::now());
        assert_eq!(
            fallback,
            Some(PhysicalRect {
                x: 360,
                y: 140,
                width: 1200,
                height: 760,
            })
        );
    }
}
