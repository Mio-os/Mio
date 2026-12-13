import type { SVGProps } from "react";

type IconProps = SVGProps<SVGSVGElement>;

/**
 * 原版 Mio 本地工具专用矢量图标集（1:1 转换自安卓 client/designsystem/.../imagevector/Ic_*.kt）。
 */

/** Ic_Tool_Vercel */
export function MioToolVercelIcon(props: IconProps) {
  return (
    <svg viewBox="0 0 24 24" fill="none" aria-hidden="true" {...props}>
      <path
        d="M12 4.5L20.5 19H3.5Z"
        stroke="currentColor"
        strokeWidth={1.8}
        strokeLinecap="round"
        strokeLinejoin="round"
      />
    </svg>
  );
}

/** Ic_Tool_Moegirl */
export function MioToolMoegirlIcon(props: IconProps) {
  return (
    <svg viewBox="0 0 24 24" fill="none" aria-hidden="true" {...props}>
      <path
        d="M12 6.5c-2.2-1.5-5.2-1.5-8-.5V18.5c2.8-1 5.8-1 8 .5 2.2-1.5 5.2-1.5 8-.5V6c-2.8-1-5.8-1-8 .5ZM12 6.5V19"
        stroke="currentColor"
        strokeWidth={1.8}
        strokeLinecap="round"
        strokeLinejoin="round"
      />
    </svg>
  );
}

/** Ic_Tool_Google */
export function MioToolGoogleIcon(props: IconProps) {
  return (
    <svg viewBox="0 0 24 24" fill="none" aria-hidden="true" {...props}>
      <path
        d="M19.5 8.2A8.5 8.5 0 1 0 20.5 12H13"
        stroke="currentColor"
        strokeWidth={1.8}
        strokeLinecap="round"
        strokeLinejoin="round"
      />
    </svg>
  );
}

/** Ic_Tool_Hanime */
export function MioToolHanimeIcon(props: IconProps) {
  return (
    <svg viewBox="0 0 24 24" fill="none" aria-hidden="true" {...props}>
      <path
        d="M4 5.5H20c.8 0 1.5.7 1.5 1.5V17c0 .8-.7 1.5-1.5 1.5H4c-.8 0-1.5-.7-1.5-1.5V7c0-.8.7-1.5 1.5-1.5ZM6.5 5.5V18.5M17.5 5.5V18.5M10.5 9.5L14.5 12L10.5 14.5Z"
        stroke="currentColor"
        strokeWidth={1.8}
        strokeLinecap="round"
        strokeLinejoin="round"
      />
    </svg>
  );
}

/** Ic_Tool_WebGrab */
export function MioToolWebGrabIcon(props: IconProps) {
  return (
    <svg viewBox="0 0 24 24" fill="none" aria-hidden="true" {...props}>
      <path
        d="M5 4H19c1.1 0 2 .9 2 2V18c0 1.1-.9 2-2 2H5c-1.1 0-2-.9-2-2V6c0-1.1.9-2 2-2ZM3 8.5H21M12 11.5V16.5M9.5 14L12 16.5L14.5 14"
        stroke="currentColor"
        strokeWidth={1.8}
        strokeLinecap="round"
        strokeLinejoin="round"
      />
    </svg>
  );
}

/** Ic_Workenv_Info */
export function MioWorkenvInfoIcon(props: IconProps) {
  return (
    <svg viewBox="0 0 24 24" fill="none" aria-hidden="true" {...props}>
      <circle cx={12} cy={12} r={8.25} stroke="currentColor" strokeWidth={1.5} strokeLinecap="round" />
      <circle cx={12} cy={8.3} r={0.85} fill="currentColor" />
      <path d="M12 11.15V15.55" stroke="currentColor" strokeWidth={1.5} strokeLinecap="round" />
    </svg>
  );
}

/** Ic_Settings_Ui */
export function MioSettingsUiIcon(props: IconProps) {
  return (
    <svg viewBox="0 0 24 24" fill="none" aria-hidden="true" {...props}>
      <path
        d="M6 17h12v-3H6v3Zm-2 3q-.825 0-1.4125-.5875T2 18V6q0-.825.5875-1.4125T4 4h16q.825 0 1.4125.5875T22 6v12q0 .825-.5875 1.4125T20 20H4Zm0-2h16V6H4v12Z"
        fill="currentColor"
      />
    </svg>
  );
}

/** Ic_Tool_Goal */
export function MioToolGoalIcon(props: IconProps) {
  return (
    <svg viewBox="0 0 24 24" fill="none" aria-hidden="true" {...props}>
      <circle cx={12} cy={12} r={9} stroke="currentColor" strokeWidth={1.8} />
      <circle cx={12} cy={12} r={4.5} stroke="currentColor" strokeWidth={1.8} />
      <circle cx={12} cy={12} r={1.4} fill="currentColor" />
    </svg>
  );
}

/** Ic_Tool_Todo */
export function MioToolTodoIcon(props: IconProps) {
  return (
    <svg viewBox="0 0 24 24" fill="none" aria-hidden="true" {...props}>
      <path
        d="M4 7.5L5.8 9.3L9 5.8M11.5 7.5H20M4 13.5L5.8 15.3L9 11.8M11.5 13.5H20M4.5 19H7.5M11.5 19H17"
        stroke="currentColor"
        strokeWidth={1.8}
        strokeLinecap="round"
        strokeLinejoin="round"
      />
    </svg>
  );
}

/** Ic_Tool_Device */
export function MioToolDeviceIcon(props: IconProps) {
  return (
    <svg viewBox="0 0 24 24" fill="none" aria-hidden="true" {...props}>
      <path
        d="M8 3H16c1.1 0 2 .9 2 2V19c0 1.1-.9 2-2 2H8c-1.1 0-2-.9-2-2V5c0-1.1.9-2 2-2ZM10.5 18H13.5"
        stroke="currentColor"
        strokeWidth={1.8}
        strokeLinecap="round"
        strokeLinejoin="round"
      />
    </svg>
  );
}
