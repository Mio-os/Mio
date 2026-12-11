import type { SVGProps } from "react";

type IconProps = SVGProps<SVGSVGElement>;

/**
 * 原版 Mio 导航、操作与工具图标集（1:1 转换自安卓 client/designsystem/.../imagevector/Ic_*.kt）。
 */

/** Ic_Back */
export function MioBackIcon(props: IconProps) {
  return (
    <svg viewBox="0 0 24 24" fill="none" aria-hidden="true" {...props}>
      <path d="M20 11H7.83L13.42 5.41L12 4L4 12L12 20L13.41 18.59L7.83 13H20v-2Z" fill="currentColor" />
    </svg>
  );
}

/** IcAdd */
export function MioAddIcon(props: IconProps) {
  return (
    <svg viewBox="0 0 24 24" fill="none" aria-hidden="true" {...props}>
      <path d="M19 13H13V19H11V13H5V11H11V5H13V11H19V13Z" fill="currentColor" />
    </svg>
  );
}

/** Ic_Close */
export function MioCloseIcon(props: IconProps) {
  return (
    <svg viewBox="0 0 24 24" fill="none" aria-hidden="true" {...props}>
      <path d="M19 6.41L17.59 5L12 10.59L6.41 5L5 6.41L10.59 12L5 17.59L6.41 19L12 13.41L17.59 19L19 17.59L13.41 12Z" fill="currentColor" />
    </svg>
  );
}

/** Ic_Search */
export function MioSearchIcon(props: IconProps) {
  return (
    <svg viewBox="0 0 24 24" fill="none" aria-hidden="true" {...props}>
      <path d="M11 3C15.418 3 19 6.582 19 11C19 15.418 15.418 19 11 19C6.582 19 3 15.418 3 11C3 6.582 6.582 3 11 3Z" fill="none" stroke="currentColor" strokeWidth={2} strokeLinecap="round" strokeLinejoin="round" />
      <path d="M21 21L16.65 16.65" fill="none" stroke="currentColor" strokeWidth={2} strokeLinecap="round" strokeLinejoin="round" />
    </svg>
  );
}

/** Ic_Refresh */
export function MioRefreshIcon(props: IconProps) {
  return (
    <svg viewBox="0 0 24 24" fill="none" aria-hidden="true" {...props}>
      <path d="M17.65 6.35S14.21 4 12 4C7.58 4 4.01 7.58 4 12S7.57 20 12 20C15.73 20 18.84 17.45 19.73 14H17.65C16.83 16.33 14.61 18 12 18C8.69 18 6 15.31 6 12S8.69 6 12 6C13.66 6 15.14 6.69 16.22 7.78L13 11H20V4L17.65 6.35Z" fill="currentColor" />
    </svg>
  );
}

/** Ic_Save */
export function MioSaveIcon(props: IconProps) {
  return (
    <svg viewBox="0 0 960 960" fill="none" aria-hidden="true" {...props}>
      <g transform="translate(0 960)"><path d="M840-680v480q0 33-23.5 56.5T760-120H200q-33 0-56.5-23.5T120-200v-560q0-33 23.5-56.5T200-840h480l160 160Zm-80 34L646-760H200v560h560v-446ZM565-275q35-35 35-85t-35-85q-35-35-85-35t-85 35q-35 35-35 85t35 85q35 35 85 35t85-35ZM240-560h360v-160H240v160Zm-40-86v446-560 114Z" fill="currentColor" /></g>
    </svg>
  );
}

/** Ic_More_Vertical */
export function MioMoreVerticalIcon(props: IconProps) {
  return (
    <svg viewBox="0 0 24 24" fill="none" aria-hidden="true" {...props}>
      <path d="M14 5A2 2 0 0 1 10 5A2 2 0 0 1 14 5ZM14 12A2 2 0 0 1 10 12A2 2 0 0 1 14 12ZM14 19A2 2 0 0 1 10 19A2 2 0 0 1 14 19Z" fill="currentColor" />
    </svg>
  );
}

/** Ic_Chevron_Left */
export function MioChevronLeftIcon(props: IconProps) {
  return (
    <svg viewBox="0 0 24 24" fill="none" aria-hidden="true" {...props}>
      <path d="M14 6L15.41 7.41L10.83 12L15.41 16.59L14 18L8 12Z" fill="currentColor" />
    </svg>
  );
}

/** Ic_Chevron_Right */
export function MioChevronRightIcon(props: IconProps) {
  return (
    <svg viewBox="0 0 24 24" fill="none" aria-hidden="true" {...props}>
      <path d="M10 6L8.59 7.41L13.17 12L8.59 16.59L10 18L16 12Z" fill="currentColor" />
    </svg>
  );
}

/** Ic_Agent */
export function MioAgentIcon(props: IconProps) {
  return (
    <svg viewBox="0 0 24 24" fill="none" aria-hidden="true" {...props}>
      <g transform="translate(-0.0075 0) translate(12.0075 12) scale(0.89724) translate(-12.0075 -12)"><path d="M7.4,17.25 q-1.05,0.88 -2.19,0.8 T3.23,17.27 q-0.85,-0.7 -1.16,-1.84 T2.48,13.1 L4.35,10 Q3.73,9.45 3.36,8.67 T3,7 Q3,5.35 4.18,4.17 T7,3 T9.83,4.17 T11,7 T9.83,9.82 T7,11 q-0.22,0 -0.45,-0.03 T6.13,10.9 L4.2,14.15 Q3.93,14.6 4.03,15.04 t0.42,0.71 t0.78,0.31 T6.1,15.75 L16.6,6.72 q1.05,-0.88 2.2,-0.79 q1.15,0.09 2,0.79 q0.85,0.7 1.15,1.84 T21.53,10.9 L19.65,14 q0.63,0.55 0.99,1.32 T21,17 q0,1.65 -1.17,2.82 T17,21 t-2.82,-1.18 T13,17 t1.18,-2.83 T17,13 q0.23,0 0.44,0.02 t0.41,0.08 L19.8,9.85 q0.28,-0.45 0.18,-0.89 T19.55,8.25 q-0.32,-0.28 -0.77,-0.31 T17.9,8.25 l-10.5,9 Z M8.41,8.41 Q9,7.82 9,7 T8.41,5.59 Q7.83,5 7,5 T5.59,5.59 Q5,6.18 5,7 T5.59,8.41 T7,9 Q7.83,9 8.41,8.41 Z m10,10 Q19,17.83 19,17 t-0.59,-1.41 T17,15 t-1.41,0.59 T15,17 t0.59,1.41 T17,19 t1.41,-0.59 Z M7,7 Z M17,17 Z" fill="currentColor" /></g>
    </svg>
  );
}

/** Ic_Chat_Permission */
export function MioPermissionIcon(props: IconProps) {
  return (
    <svg viewBox="0 0 24 24" fill="none" aria-hidden="true" {...props}>
      <g transform="translate(12 12) scale(0.9) translate(-12 -12)"><path d="M12,22q-3.47-0.88-5.74-3.99T4,11.1V5l8-3l8,3v6.1q0,3.8-2.26,6.91T12,22Zm0-2.1q2.6-0.82 4.3-3.3T18,11.1V6.38L12,4.13L6,6.38V11.1q0,3.03 1.7,5.5T12,19.9Z" fill="currentColor" /></g>
    </svg>
  );
}

/** Ic_Chat_CopyOutline */
export function MioCopyIcon(props: IconProps) {
  return (
    <svg viewBox="0 0 24 24" fill="none" aria-hidden="true" {...props}>
      <path d="M9 15C9 12.1716 9 10.7574 9.87868 9.87868C10.7574 9 12.1716 9 15 9L16 9C18.8284 9 20.2426 9 21.1213 9.87868C22 10.7574 22 12.1716 22 15V16C22 18.8284 22 20.2426 21.1213 21.1213C20.2426 22 18.8284 22 16 22H15C12.1716 22 10.7574 22 9.87868 21.1213C9 20.2426 9 18.8284 9 16L9 15" fill="none" stroke="currentColor" strokeWidth={2} strokeLinecap="round" strokeLinejoin="round" />
      <path d="M16.9999 9C16.9975 6.04291 16.9528 4.51121 16.092 3.46243C15.9258 3.25989 15.7401 3.07418 15.5376 2.90796C14.4312 2 12.7875 2 9.5 2C6.21252 2 4.56878 2 3.46243 2.90796C3.25989 3.07418 3.07418 3.25989 2.90796 3.46243C2 4.56878 2 6.21252 2 9.5C2 12.7875 2 14.4312 2.90796 15.5376C3.07418 15.7401 3.25989 15.9258 3.46243 16.092C4.51121 16.9528 6.04291 16.9975 9 16.9999" fill="none" stroke="currentColor" strokeWidth={2} strokeLinecap="round" strokeLinejoin="round" />
    </svg>
  );
}

/** Ic_Chat_Retry */
export function MioRetryIcon(props: IconProps) {
  return (
    <svg viewBox="0 0 24 24" fill="none" aria-hidden="true" {...props}>
      <path d="M20.9451 13C20.9814 12.6717 21 12.338 21 12C21 7.02944 16.9706 3 12 3C9.17273 3 6.64996 4.30367 5 6.34267M3.05493 11C3.01863 11.3283 3 11.662 3 12C3 16.9706 7.02944 21 12 21C14.8273 21 17.35 19.6963 19 17.6573" fill="none" stroke="currentColor" strokeWidth={2} strokeLinecap="round" strokeLinejoin="round" />
      <path d="M8 7H7C5.58579 7 4.87868 7 4.43934 6.56066C4 6.12132 4 5.41421 4 4V3" fill="none" stroke="currentColor" strokeWidth={2} strokeLinecap="round" strokeLinejoin="round" />
      <path d="M16 17H17C18.4142 17 19.1213 17 19.5607 17.4393C20 17.8787 20 18.5858 20 20V21" fill="none" stroke="currentColor" strokeWidth={2} strokeLinecap="round" strokeLinejoin="round" />
    </svg>
  );
}

/** Ic_Chat_ScrollToBottom */
export function MioScrollToBottomIcon(props: IconProps) {
  return (
    <svg viewBox="0 0 24 24" fill="none" aria-hidden="true" {...props}>
      <path d="M20 12L18.59 10.59L13 16.17V4H11V16.17L5.42 10.58L4 12L12 20L20 12Z" fill="currentColor" />
    </svg>
  );
}

/** Ic_Chat_Text */
export function MioChatTextIcon(props: IconProps) {
  return (
    <svg viewBox="0 0 24 24" fill="none" aria-hidden="true" {...props}>
      <path d="M6 14h8v-2H6v2Zm0 -3h12v-2H6v2Zm0 -3h12v-2H6v2ZM2 22v-18q0 -0.825 0.5875 -1.4125T4 2h16q0.825 0 1.4125 0.5875T22 4v12q0 0.825 -0.5875 1.4125T20 18H6L2 22Zm3.15 -6h14.85v-12H4v13.125l1.15 -1.125Zm-1.15 0v-12v12Z" fill="currentColor" />
    </svg>
  );
}

/** Ic_Open_External */
export function MioOpenExternalIcon(props: IconProps) {
  return (
    <svg viewBox="0 0 24 24" fill="none" aria-hidden="true" {...props}>
      <path d="M10.0017 3C7.05534 3.03208 5.41096 3.21929 4.31838 4.31188C2.99988 5.63037 2.99988 7.75248 2.99988 11.9966C2.99988 16.2409 2.99988 18.363 4.31838 19.6815C5.63688 21 7.75899 21 12.0032 21C16.2474 21 18.3695 21 19.688 19.6815C20.7808 18.5887 20.9678 16.9438 20.9999 13.9963M14 3H18C19.4142 3 20.1213 3 20.5607 3.43934C21 3.87868 21 4.58579 21 6V10M20 4L12 12" fill="none" stroke="currentColor" strokeWidth={1.5} strokeLinecap="round" strokeLinejoin="round" />
    </svg>
  );
}

/** Ic_Tool_Browser */
export function MioBrowserIcon(props: IconProps) {
  return (
    <svg viewBox="0 0 24 24" fill="none" aria-hidden="true" {...props}>
      <path d="M12 3a9 9 0 1 1 0 18a9 9 0 1 1 0 -18M3.5 12H20.5M12 3c2.8 2.5 4 5.5 4 9s-1.2 6.5 -4 9M12 3c-2.8 2.5 -4 5.5 -4 9s1.2 6.5 4 9" fill="none" stroke="currentColor" strokeWidth={1.8} strokeLinecap="round" strokeLinejoin="round" />
    </svg>
  );
}

/** Ic_Tool_Schedule */
export function MioScheduleIcon(props: IconProps) {
  return (
    <svg viewBox="0 0 24 24" fill="none" aria-hidden="true" {...props}>
      <path d="M12 3a9 9 0 1 1 0 18a9 9 0 1 1 0 -18M12 7.5V12L15.2 14" fill="none" stroke="currentColor" strokeWidth={1.8} strokeLinecap="round" strokeLinejoin="round" />
    </svg>
  );
}

/** Ic_Tool_Video */
export function MioVideoIcon(props: IconProps) {
  return (
    <svg viewBox="0 0 24 24" fill="none" aria-hidden="true" {...props}>
      <path d="M5 5H19c1.1 0 2 0.9 2 2V17c0 1.1 -0.9 2 -2 2H5c-1.1 0 -2 -0.9 -2 -2V7c0 -1.1 0.9 -2 2 -2ZM10 9L15.5 12L10 15Z" fill="none" stroke="currentColor" strokeWidth={1.8} strokeLinecap="round" strokeLinejoin="round" />
    </svg>
  );
}

/** Ic_Workenv_Folder */
export function MioFolderIcon(props: IconProps) {
  return (
    <svg viewBox="0 0 24 24" fill="none" aria-hidden="true" {...props}>
      <path d="M10 4H4c-1.1 0 -1.99 0.9 -1.99 2L2 18c0 1.1 0.9 2 2 2h16c1.1 0 2 -0.9 2 -2V8c0 -1.1 -0.9 -2 -2 -2h-8Z" fill="currentColor" />
    </svg>
  );
}

/** Ic_Workenv_File */
export function MioFileIcon(props: IconProps) {
  return (
    <svg viewBox="0 0 24 24" fill="none" aria-hidden="true" {...props}>
      <path d="M14 2H6c-1.1 0 -1.99 0.9 -1.99 2L4 20c0 1.1 0.89 2 1.99 2H18c1.1 0 2 -0.9 2 -2V8l-6 -6ZM16 18H8v-2h8v2ZM16 14H8v-2h8v2ZM13 9V3.5L18.5 9H13Z" fill="currentColor" />
    </svg>
  );
}

/** Ic_Workenv_Shell */
export function MioShellIcon(props: IconProps) {
  return (
    <svg viewBox="0 0 24 24" fill="none" aria-hidden="true" {...props}>
      <path d="M6 3H18c1.66 0 3 1.34 3 3V18c0 1.66 -1.34 3 -3 3H6c-1.66 0 -3 -1.34 -3 -3V6c0 -1.66 1.34 -3 3 -3ZM6 5c-0.55 0 -1 0.45 -1 1V18c0 0.55 0.45 1 1 1H18c0.55 0 1 -0.45 1 -1V6c0 -0.55 -0.45 -1 -1 -1H6Z" fill="currentColor" />
      <path d="M7.5 9.5L10 12L7.5 14.5M13 15L16.5 15" fill="none" stroke="currentColor" strokeWidth={1.8} strokeLinecap="round" strokeLinejoin="round" />
    </svg>
  );
}

/** Ic_Composer_File */
export function MioAttachFileIcon(props: IconProps) {
  return (
    <svg viewBox="0 0 24 24" fill="none" aria-hidden="true" {...props}>
      <path d="M4 20q-0.825 0 -1.4125 -0.5875T2 18v-12q0 -0.825 0.5875 -1.4125T4 4h6l2 2h8q0.825 0 1.4125 0.5875T22 8v10q0 0.825 -0.5875 1.4125T20 20H4Zm0 -2h16v-10H11.175l-2 -2H4v12Zm0 0v-12v12Z" fill="currentColor" />
    </svg>
  );
}

/** Ic_Composer_Image */
export function MioImageIcon(props: IconProps) {
  return (
    <svg viewBox="0 0 24 24" fill="none" aria-hidden="true" {...props}>
      <path d="M5 21q-0.825 0 -1.4125 -0.5875T3 19v-14q0 -0.825 0.5875 -1.4125T5 3h14q0.825 0 1.4125 0.5875T21 5v14q0 0.825 -0.5875 1.4125T19 21H5Zm0 -2h14v-14H5v14Zm1 -2h12L14.25 12L11.25 16l-2.25 -3l-3 4Zm-1 2v-14v14Z" fill="currentColor" />
    </svg>
  );
}

/** Ic_Datamanage_Export */
export function MioExportIcon(props: IconProps) {
  return (
    <svg viewBox="0 0 24 24" fill="none" aria-hidden="true" {...props}>
      <path d="M5 21Q4.175 21 3.5875 20.4125Q3 19.825 3 19L3 5Q3 4.175 3.5875 3.5875Q4.175 3 5 3L19 3Q19.825 3 20.4125 3.5875Q21 4.175 21 5L21 7L19 7L19 5L5 5L5 19L19 19L19 17L21 17L21 19Q21 19.825 20.4125 20.4125Q19.825 21 19 21L5 21ZM17 17L15.6 15.6L18.175 13L9 13L9 11L18.175 11L15.6 8.4L17 7L22 12L17 17Z" fill="currentColor" />
    </svg>
  );
}

/** Ic_Datamanage_Import */
export function MioImportIcon(props: IconProps) {
  return (
    <svg viewBox="0 0 24 24" fill="none" aria-hidden="true" {...props}>
      <path d="M4 20Q3.175 20 2.5875 19.4125Q2 18.825 2 18L2 15L4 15L4 18L20 18L20 6L4 6L4 9L2 9L2 6Q2 5.175 2.5875 4.5875Q3.175 4 4 4L20 4Q20.825 4 21.4125 4.5875Q22 5.175 22 6L22 18Q22 18.825 21.4125 19.4125Q20.825 20 20 20L4 20ZM11.5 16.5L10.1 15.05L12.175 13L2 13L2 11L12.175 11L10.1 8.95L11.5 7.5L16 12L11.5 16.5Z" fill="currentColor" />
    </svg>
  );
}

/** 上下双箭头（侧边栏底部用户菜单触发器） */
export function MioChevronsUpDownIcon(props: IconProps) {
  return (
    <svg viewBox="0 0 24 24" fill="none" aria-hidden="true" {...props}>
      <path
        d="M8 9.5L12 5.5L16 9.5M8 14.5L12 18.5L16 14.5"
        stroke="currentColor"
        strokeWidth={1.85}
        strokeLinecap="round"
        strokeLinejoin="round"
      />
    </svg>
  );
}

/** 极简减号（树形设置导航收起态指示） */
export function MioMinusIcon(props: IconProps) {
  return (
    <svg viewBox="0 0 24 24" fill="none" aria-hidden="true" {...props}>
      <path d="M5 12H19" stroke="currentColor" strokeWidth={2} strokeLinecap="round" />
    </svg>
  );
}
