//! 原生 COM `IUIAutomation` 控件树扫描与聚焦输入框 `ValuePattern` 直写。
//! 采用独立单线程 STA 工作线程（进程内懒启动一次），避免 Tokio 多线程 COM 套件冲突并保持 ~20ms 响应。

#[cfg(target_os = "windows")]
mod imp {
    use crate::dpi::ensure_dpi_aware;
    use mio_tools::DeviceElementHit;
    use std::sync::mpsc::{self, Sender};
    use std::sync::OnceLock;
    use windows::core::BSTR;
    use windows::Win32::System::Com::{
        CoCreateInstance, CoInitializeEx, CLSCTX_ALL, COINIT_APARTMENTTHREADED,
    };
    use windows::Win32::UI::Accessibility::{
        CUIAutomation, IUIAutomation, IUIAutomationElement, IUIAutomationTreeWalker,
        IUIAutomationValuePattern, UIA_ButtonControlTypeId, UIA_CheckBoxControlTypeId,
        UIA_ComboBoxControlTypeId, UIA_DataGridControlTypeId, UIA_DocumentControlTypeId,
        UIA_EditControlTypeId, UIA_GroupControlTypeId, UIA_HyperlinkControlTypeId,
        UIA_ImageControlTypeId, UIA_ListControlTypeId, UIA_ListItemControlTypeId,
        UIA_MenuBarControlTypeId, UIA_MenuControlTypeId, UIA_MenuItemControlTypeId,
        UIA_PaneControlTypeId, UIA_RadioButtonControlTypeId, UIA_ScrollBarControlTypeId,
        UIA_SliderControlTypeId, UIA_SplitButtonControlTypeId, UIA_TabControlTypeId,
        UIA_TabItemControlTypeId, UIA_TextControlTypeId, UIA_ToolBarControlTypeId,
        UIA_TreeControlTypeId, UIA_TreeItemControlTypeId, UIA_ValuePatternId,
        UIA_WindowControlTypeId,
    };
    use windows::Win32::UI::WindowsAndMessaging::GetForegroundWindow;

    #[derive(Debug, Clone)]
    pub struct UiaNode {
        pub depth: usize,
        pub text: String,
        pub id: String,
        pub desc: String,
        pub l: i32,
        pub t: i32,
        pub r: i32,
        pub b: i32,
        pub clickable: bool,
        pub editable: bool,
        pub scrollable: bool,
    }

    impl UiaNode {
        pub fn to_hit(&self, index: usize) -> DeviceElementHit {
            DeviceElementHit {
                index,
                text: self.text.clone(),
                desc: self.desc.clone(),
                id: self.id.clone(),
                bounds: [self.l, self.t, self.r, self.b],
                clickable: self.clickable,
                editable: self.editable,
                scrollable: self.scrollable,
            }
        }
    }

    enum UiaRequest {
        ScanForeground {
            full: bool,
            reply: mpsc::Sender<Result<Vec<UiaNode>, String>>,
        },
        SetFocusedValue {
            text: String,
            reply: mpsc::Sender<bool>,
        },
    }

    static UIA_WORKER: OnceLock<Sender<UiaRequest>> = OnceLock::new();

    fn worker() -> &'static Sender<UiaRequest> {
        UIA_WORKER.get_or_init(|| {
            let (tx, rx) = mpsc::channel::<UiaRequest>();
            std::thread::Builder::new()
                .name("mio-win-uia-sta".to_string())
                .spawn(move || {
                    ensure_dpi_aware();
                    let com_ok =
                        unsafe { CoInitializeEx(None, COINIT_APARTMENTTHREADED) }.is_ok();
                    let automation: Result<IUIAutomation, String> = if com_ok {
                        unsafe { CoCreateInstance(&CUIAutomation, None, CLSCTX_ALL) }
                            .map_err(|e| format!("创建 IUIAutomation 失败: {e}"))
                    } else {
                        Err("COM STA 初始化失败".to_string())
                    };

                    while let Ok(req) = rx.recv() {
                        match req {
                            UiaRequest::ScanForeground { full, reply } => {
                                let res = match &automation {
                                    Ok(uia) => scan_foreground_inner(uia, full),
                                    Err(e) => Err(e.clone()),
                                };
                                let _ = reply.send(res);
                            }
                            UiaRequest::SetFocusedValue { text, reply } => {
                                let ok = match &automation {
                                    Ok(uia) => try_set_focused_value_inner(uia, &text),
                                    Err(_) => false,
                                };
                                let _ = reply.send(ok);
                            }
                        }
                    }
                })
                .expect("spawn mio-win-uia-sta thread");
            tx
        })
    }

    pub fn scan_foreground(full: bool) -> Result<Vec<UiaNode>, String> {
        let (tx, rx) = mpsc::channel();
        worker()
            .send(UiaRequest::ScanForeground { full, reply: tx })
            .map_err(|_| "UIA 工作线程已退出".to_string())?;
        rx.recv()
            .map_err(|_| "UIA 扫描无响应".to_string())?
    }

    pub fn try_set_focused_value(text: &str) -> bool {
        let (tx, rx) = mpsc::channel();
        if worker()
            .send(UiaRequest::SetFocusedValue {
                text: text.to_string(),
                reply: tx,
            })
            .is_err()
        {
            return false;
        }
        rx.recv().unwrap_or(false)
    }

    fn scan_foreground_inner(uia: &IUIAutomation, full: bool) -> Result<Vec<UiaNode>, String> {
        unsafe {
            let hwnd = GetForegroundWindow();
            if hwnd.is_invalid() {
                return Err("未找到前台窗口".to_string());
            }
            let root = uia
                .ElementFromHandle(hwnd)
                .map_err(|e| format!("无法读取前台窗口 UIA 根元素: {e}"))?;
            let walker = uia
                .ControlViewWalker()
                .map_err(|e| format!("无法获取 UIA ControlViewWalker: {e}"))?;

            let max_nodes = if full { 260 } else { 140 };
            let mut results = Vec::with_capacity(64);
            walk_node(&walker, &root, 0, full, max_nodes, &mut results);
            Ok(results)
        }
    }

    unsafe fn walk_node(
        walker: &IUIAutomationTreeWalker,
        el: &IUIAutomationElement,
        depth: usize,
        full: bool,
        max_nodes: usize,
        results: &mut Vec<UiaNode>,
    ) {
        if depth > 8 || results.len() >= max_nodes {
            return;
        }

        let offscreen = el.CurrentIsOffscreen().map(|b| b.as_bool()).unwrap_or(false);
        if !offscreen {
            if let Ok(rect) = el.CurrentBoundingRectangle() {
                if rect.right > rect.left && rect.bottom > rect.top {
                    let text = el
                        .CurrentName()
                        .map(|b| b.to_string())
                        .unwrap_or_default();
                    let id = el
                        .CurrentAutomationId()
                        .map(|b| b.to_string())
                        .unwrap_or_default();
                    let ct_id = el.CurrentControlType().map(|c| c.0).unwrap_or(0);
                    let desc = control_type_name(ct_id).to_string();
                    let clickable = matches!(
                        ct_id,
                        x if x == UIA_ButtonControlTypeId.0
                            || x == UIA_HyperlinkControlTypeId.0
                            || x == UIA_MenuItemControlTypeId.0
                            || x == UIA_TabItemControlTypeId.0
                            || x == UIA_ListItemControlTypeId.0
                            || x == UIA_TreeItemControlTypeId.0
                            || x == UIA_CheckBoxControlTypeId.0
                            || x == UIA_RadioButtonControlTypeId.0
                            || x == UIA_SplitButtonControlTypeId.0
                            || x == UIA_ComboBoxControlTypeId.0
                    );
                    let editable = ct_id == UIA_EditControlTypeId.0
                        || ct_id == UIA_DocumentControlTypeId.0;
                    let scrollable = ct_id == UIA_ListControlTypeId.0
                        || ct_id == UIA_TreeControlTypeId.0
                        || ct_id == UIA_DocumentControlTypeId.0
                        || ct_id == UIA_PaneControlTypeId.0
                        || ct_id == UIA_DataGridControlTypeId.0;

                    if full
                        || !text.trim().is_empty()
                        || !id.trim().is_empty()
                        || clickable
                        || editable
                    {
                        results.push(UiaNode {
                            depth,
                            text,
                            id,
                            desc,
                            l: rect.left,
                            t: rect.top,
                            r: rect.right,
                            b: rect.bottom,
                            clickable,
                            editable,
                            scrollable,
                        });
                    }
                }
            }
        }

        if let Ok(mut child) = walker.GetFirstChildElement(el) {
            while results.len() < max_nodes {
                walk_node(walker, &child, depth + 1, full, max_nodes, results);
                match walker.GetNextSiblingElement(&child) {
                    Ok(next) => child = next,
                    Err(_) => break,
                }
            }
        }
    }

    fn try_set_focused_value_inner(uia: &IUIAutomation, text: &str) -> bool {
        unsafe {
            let Ok(focused) = uia.GetFocusedElement() else {
                return false;
            };
            let Ok(vp) = focused.GetCurrentPatternAs::<IUIAutomationValuePattern>(UIA_ValuePatternId)
            else {
                return false;
            };
            let read_only = vp.CurrentIsReadOnly().map(|b| b.as_bool()).unwrap_or(true);
            if read_only {
                return false;
            }
            vp.SetValue(&BSTR::from(text)).is_ok()
        }
    }

    fn control_type_name(id: i32) -> &'static str {
        match id {
            x if x == UIA_ButtonControlTypeId.0 => "Button",
            x if x == UIA_CheckBoxControlTypeId.0 => "CheckBox",
            x if x == UIA_ComboBoxControlTypeId.0 => "ComboBox",
            x if x == UIA_DataGridControlTypeId.0 => "DataGrid",
            x if x == UIA_DocumentControlTypeId.0 => "Document",
            x if x == UIA_EditControlTypeId.0 => "Edit",
            x if x == UIA_GroupControlTypeId.0 => "Group",
            x if x == UIA_HyperlinkControlTypeId.0 => "Hyperlink",
            x if x == UIA_ImageControlTypeId.0 => "Image",
            x if x == UIA_ListControlTypeId.0 => "List",
            x if x == UIA_ListItemControlTypeId.0 => "ListItem",
            x if x == UIA_MenuBarControlTypeId.0 => "MenuBar",
            x if x == UIA_MenuControlTypeId.0 => "Menu",
            x if x == UIA_MenuItemControlTypeId.0 => "MenuItem",
            x if x == UIA_PaneControlTypeId.0 => "Pane",
            x if x == UIA_RadioButtonControlTypeId.0 => "RadioButton",
            x if x == UIA_ScrollBarControlTypeId.0 => "ScrollBar",
            x if x == UIA_SliderControlTypeId.0 => "Slider",
            x if x == UIA_SplitButtonControlTypeId.0 => "SplitButton",
            x if x == UIA_TabControlTypeId.0 => "Tab",
            x if x == UIA_TabItemControlTypeId.0 => "TabItem",
            x if x == UIA_TextControlTypeId.0 => "Text",
            x if x == UIA_ToolBarControlTypeId.0 => "ToolBar",
            x if x == UIA_TreeControlTypeId.0 => "Tree",
            x if x == UIA_TreeItemControlTypeId.0 => "TreeItem",
            x if x == UIA_WindowControlTypeId.0 => "Window",
            _ => "Control",
        }
    }
}

#[cfg(target_os = "windows")]
pub use imp::{scan_foreground, try_set_focused_value, UiaNode};
