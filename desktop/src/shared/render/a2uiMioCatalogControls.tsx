import {
  useEffect,
  useId,
  useMemo,
  useState,
  type CSSProperties,
  type ReactNode,
  type Ref,
} from "react";
import type { ReactA2uiComponentProps } from "@a2ui/react";
import {
  Button,
  ChoiceChip,
  FieldLabel,
  SegmentedPill,
  Slider,
  Surface,
  TactileSwitch,
  TextArea,
  TextInput,
  type ButtonVariant,
  type SegmentedOption,
} from "@/designsystem";

type A2uiChildRef = string | { id: string; basePath?: string } | null | undefined;

interface A2uiA11yProps {
  label?: string;
  description?: string;
}

interface A2uiCommonResolvedProps {
  weight?: number;
  isValid?: boolean;
  validationErrors?: string[];
  accessibility?: A2uiA11yProps;
  "@accessibility"?: A2uiA11yProps;
}

interface A2uiButtonProps extends A2uiCommonResolvedProps {
  child?: A2uiChildRef;
  variant?: "default" | "primary" | "borderless";
  action?: () => void | Promise<void>;
}

interface A2uiCardProps extends A2uiCommonResolvedProps {
  child?: A2uiChildRef;
}

interface A2uiTextFieldProps extends A2uiCommonResolvedProps {
  label?: string;
  value?: string;
  setValue?: (val: string) => void;
  placeholder?: string;
  variant?: "shortText" | "longText" | "number" | "obscured";
}

interface A2uiCheckBoxProps extends A2uiCommonResolvedProps {
  label?: string;
  value?: boolean;
  setValue?: (val: boolean) => void;
}

interface A2uiSliderProps extends A2uiCommonResolvedProps {
  label?: string;
  min?: number;
  max?: number;
  steps?: number;
  value?: number;
  setValue?: (val: number) => void;
}

interface A2uiChoiceOption {
  label?: string;
  value: string;
}

interface A2uiChoicePickerProps extends A2uiCommonResolvedProps {
  label?: string;
  variant?: "multipleSelection" | "mutuallyExclusive";
  displayStyle?: "checkbox" | "chips";
  filterable?: boolean;
  options?: A2uiChoiceOption[];
  value?: string[] | string;
  setValue?: (val: string[]) => void;
}

interface A2uiTabItem {
  title?: string;
  child?: A2uiChildRef;
}

interface A2uiTabsProps extends A2uiCommonResolvedProps {
  tabs?: A2uiTabItem[];
}

interface A2uiDividerProps extends A2uiCommonResolvedProps {
  axis?: "horizontal" | "vertical";
}

function resolveA11y(props: A2uiCommonResolvedProps): A2uiA11yProps | undefined {
  return props["@accessibility"] ?? props.accessibility;
}

function weightStyle(weight: number | undefined): CSSProperties | undefined {
  return typeof weight === "number" ? { flex: weight } : undefined;
}

function renderA2uiChild(
  buildChild: (id: string, basePath?: string) => ReactNode,
  child: A2uiChildRef,
): ReactNode {
  if (!child) return null;
  if (typeof child === "string") return buildChild(child);
  if (typeof child === "object" && typeof child.id === "string") {
    return buildChild(child.id, child.basePath);
  }
  return null;
}

function ValidationErrors({
  isValid,
  errors,
  errorsRef,
}: {
  isValid?: boolean;
  errors?: string[];
  errorsRef?: (element: Element | null) => void;
}) {
  if (isValid !== false || !errors || errors.length === 0) return null;
  return (
    <div ref={errorsRef} role="alert" className="flex flex-col gap-mio-2xs text-mio-xs text-[var(--mio-danger)]">
      {errors.map((msg, idx) => (
        <span key={`${idx}-${msg}`}>{msg}</span>
      ))}
    </div>
  );
}

export function MioA2uiButton({
  props,
  buildChild,
  accessibilityRef,
}: ReactA2uiComponentProps<A2uiButtonProps>) {
  const isDisabled = props.isValid === false;
  const a11y = resolveA11y(props);
  const variant: ButtonVariant =
    props.variant === "primary"
      ? "primary"
      : props.variant === "borderless"
        ? "ghost"
        : "secondary";

  return (
    <Button
      ref={accessibilityRef as Ref<HTMLButtonElement>}
      variant={variant}
      size="sm"
      disabled={isDisabled}
      aria-label={a11y?.label || undefined}
      aria-description={a11y?.description || undefined}
      style={weightStyle(props.weight)}
      onClick={() => {
        if (isDisabled) return;
        void props.action?.();
      }}
    >
      {renderA2uiChild(buildChild, props.child)}
    </Button>
  );
}

export function MioA2uiCard({ props, buildChild }: ReactA2uiComponentProps<A2uiCardProps>) {
  const a11y = resolveA11y(props);
  return (
    <Surface
      slot="card"
      radius="md"
      role={a11y?.label ? "region" : undefined}
      aria-label={a11y?.label || undefined}
      aria-description={a11y?.description || undefined}
      style={weightStyle(props.weight)}
      className="w-full p-mio-base text-[var(--mio-text)]"
    >
      {renderA2uiChild(buildChild, props.child)}
    </Surface>
  );
}

export function MioA2uiTextField({
  props,
  accessibilityRef,
  validationErrorsRef,
}: ReactA2uiComponentProps<A2uiTextFieldProps>) {
  const inputId = useId();
  const externalValue = typeof props.value === "string" ? props.value : String(props.value ?? "");
  const [localValue, setLocalValue] = useState(externalValue);

  useEffect(() => {
    setLocalValue(externalValue);
  }, [externalValue]);

  const a11y = resolveA11y(props);
  const label = typeof props.label === "string" ? props.label : "";
  const placeholder = typeof props.placeholder === "string" ? props.placeholder : undefined;
  const isInvalid = props.isValid === false;
  const inputType =
    props.variant === "number" ? "number" : props.variant === "obscured" ? "password" : "text";

  const handleChange = (next: string) => {
    setLocalValue(next);
    props.setValue?.(next);
  };

  const control =
    props.variant === "longText" ? (
      <TextArea
        id={inputId}
        ref={accessibilityRef as Ref<HTMLTextAreaElement>}
        value={localValue}
        placeholder={placeholder}
        aria-label={a11y?.label || (!label ? placeholder || "文本输入" : undefined)}
        aria-description={a11y?.description || undefined}
        aria-invalid={isInvalid ? "true" : undefined}
        onChange={(e) => handleChange(e.target.value)}
        className={`w-full ${isInvalid ? "border-[var(--mio-danger)]" : ""}`.trim()}
      />
    ) : (
      <TextInput
        id={inputId}
        ref={accessibilityRef as Ref<HTMLInputElement>}
        type={inputType}
        invalid={isInvalid}
        value={localValue}
        placeholder={placeholder}
        aria-label={a11y?.label || (!label ? placeholder || "文本输入" : undefined)}
        aria-description={a11y?.description || undefined}
        aria-invalid={isInvalid ? "true" : undefined}
        onChange={(e) => handleChange(e.target.value)}
        className="w-full"
      />
    );

  return (
    <div className="flex w-full flex-col gap-mio-xs" style={weightStyle(props.weight)}>
      {label ? (
        <FieldLabel label={label} htmlFor={inputId}>
          {control}
        </FieldLabel>
      ) : (
        control
      )}
      <ValidationErrors
        isValid={props.isValid}
        errors={props.validationErrors}
        errorsRef={validationErrorsRef}
      />
    </div>
  );
}

export function MioA2uiCheckBox({
  props,
  validationErrorsRef,
}: ReactA2uiComponentProps<A2uiCheckBoxProps>) {
  const externalChecked = Boolean(props.value);
  const [localChecked, setLocalChecked] = useState(externalChecked);

  useEffect(() => {
    setLocalChecked(externalChecked);
  }, [externalChecked]);

  const a11y = resolveA11y(props);
  const label = typeof props.label === "string" ? props.label : "";
  const isInvalid = props.isValid === false;

  return (
    <div className="flex w-full flex-col gap-mio-xs" style={weightStyle(props.weight)}>
      <div className="flex items-center justify-between gap-mio-base">
        {label && (
          <span
            className={`text-mio-sm font-medium ${
              isInvalid ? "text-[var(--mio-danger)]" : "text-[var(--mio-text)]"
            }`}
          >
            {label}
          </span>
        )}
        <TactileSwitch
          checked={localChecked}
          label={a11y?.label || label || "切换"}
          onChange={(next) => {
            setLocalChecked(next);
            props.setValue?.(next);
          }}
        />
      </div>
      <ValidationErrors
        isValid={props.isValid}
        errors={props.validationErrors}
        errorsRef={validationErrorsRef}
      />
    </div>
  );
}

export function MioA2uiSlider({
  props,
  validationErrorsRef,
}: ReactA2uiComponentProps<A2uiSliderProps>) {
  const min = typeof props.min === "number" ? props.min : 0;
  const max = typeof props.max === "number" ? props.max : 100;
  const externalValue = typeof props.value === "number" ? props.value : min;
  const [localValue, setLocalValue] = useState(externalValue);

  useEffect(() => {
    setLocalValue(externalValue);
  }, [externalValue]);

  const a11y = resolveA11y(props);
  const label = typeof props.label === "string" ? props.label : "";
  const step =
    typeof props.steps === "number" && props.steps > 0 && max > min ? (max - min) / props.steps : 1;

  return (
    <div className="flex w-full flex-col gap-mio-xs" style={weightStyle(props.weight)}>
      <div className="flex items-center justify-between gap-mio-md text-mio-sm">
        <span className="font-medium text-[var(--mio-text)]">{label}</span>
        <span className="font-mono text-mio-xs text-[var(--mio-text-muted)]">{localValue}</span>
      </div>
      <Slider
        value={localValue}
        min={min}
        max={max}
        step={step}
        label={a11y?.label || label || "滑块"}
        onChange={(next) => {
          setLocalValue(next);
          props.setValue?.(next);
        }}
        className="w-full"
      />
      <ValidationErrors
        isValid={props.isValid}
        errors={props.validationErrors}
        errorsRef={validationErrorsRef}
      />
    </div>
  );
}

function normalizeSelectedValues(raw: string[] | string | undefined): string[] {
  if (Array.isArray(raw)) return raw.map(String);
  if (typeof raw === "string" && raw !== "") return [raw];
  return [];
}

export function MioA2uiChoicePicker({
  props,
  accessibilityRef,
  validationErrorsRef,
}: ReactA2uiComponentProps<A2uiChoicePickerProps>) {
  const labelId = useId();
  const externalSelected = useMemo(() => normalizeSelectedValues(props.value), [props.value]);
  const externalKey = externalSelected.join("\0");
  const [localSelected, setLocalSelected] = useState<string[]>(externalSelected);
  const [filter, setFilter] = useState("");

  useEffect(() => {
    setLocalSelected(externalSelected);
    // 仅在外部选中值集合变化时同步，避免新数组引用反复覆盖局部操作
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [externalKey]);

  const a11y = resolveA11y(props);
  const label = typeof props.label === "string" ? props.label : "";
  const isMulti = props.variant === "multipleSelection";
  const isChips = props.displayStyle === "chips";

  const filteredOptions = useMemo(() => {
    const all = Array.isArray(props.options) ? props.options : [];
    if (!props.filterable || !filter.trim()) return all;
    const q = filter.trim().toLowerCase();
    return all.filter((opt) => String(opt.label ?? opt.value).toLowerCase().includes(q));
  }, [props.options, props.filterable, filter]);

  const toggle = (val: string) => {
    const next = isMulti
      ? localSelected.includes(val)
        ? localSelected.filter((item) => item !== val)
        : [...localSelected, val]
      : [val];
    setLocalSelected(next);
    props.setValue?.(next);
  };

  const segmentedOptions = useMemo<SegmentedOption<string>[]>(
    () =>
      filteredOptions.map((opt) => ({
        value: opt.value,
        label: typeof opt.label === "string" ? opt.label : opt.value,
      })),
    [filteredOptions],
  );

  const useSegmented = !isMulti && !isChips && segmentedOptions.length > 0 && segmentedOptions.length <= 6;

  return (
    <div className="flex w-full flex-col gap-mio-sm" style={weightStyle(props.weight)}>
      {label && (
        <span id={labelId} className="text-mio-sm font-medium text-[var(--mio-text)]">
          {label}
        </span>
      )}
      {props.filterable && (
        <TextInput
          type="text"
          value={filter}
          onChange={(e) => setFilter(e.target.value)}
          placeholder="筛选选项…"
          aria-label="筛选选项"
          className="w-full"
        />
      )}
      {useSegmented ? (
        <div ref={accessibilityRef}>
          <SegmentedPill
            value={localSelected[0] ?? ""}
            options={segmentedOptions}
            onChange={toggle}
            ariaLabelledBy={label ? labelId : undefined}
            size="sm"
          />
        </div>
      ) : (
        <div
          ref={accessibilityRef}
          role="group"
          aria-label={a11y?.label || undefined}
          aria-labelledby={!a11y?.label && label ? labelId : undefined}
          aria-description={a11y?.description || undefined}
          className="flex flex-wrap gap-mio-xs"
        >
          {filteredOptions.map((opt) => (
            <ChoiceChip
              key={opt.value}
              selected={localSelected.includes(opt.value)}
              shape={isChips ? "pill" : "rounded"}
              showCheck={isMulti || !isChips}
              size="sm"
              onClick={() => toggle(opt.value)}
            >
              {typeof opt.label === "string" ? opt.label : opt.value}
            </ChoiceChip>
          ))}
        </div>
      )}
      <ValidationErrors
        isValid={props.isValid}
        errors={props.validationErrors}
        errorsRef={validationErrorsRef}
      />
    </div>
  );
}

export function MioA2uiTabs({ props, buildChild }: ReactA2uiComponentProps<A2uiTabsProps>) {
  const tabs = useMemo(() => (Array.isArray(props.tabs) ? props.tabs : []), [props.tabs]);
  const [activeIndex, setActiveIndex] = useState(0);
  const safeIndex = tabs.length > 0 && activeIndex < tabs.length ? activeIndex : 0;
  const activeTab = tabs[safeIndex];

  const options = useMemo<SegmentedOption<string>[]>(
    () =>
      tabs.map((tab, idx) => ({
        value: String(idx),
        label: typeof tab.title === "string" ? tab.title : String(tab.title ?? idx + 1),
      })),
    [tabs],
  );

  if (tabs.length === 0) return null;

  return (
    <div className="flex w-full flex-col gap-mio-md" style={weightStyle(props.weight)}>
      <SegmentedPill
        value={String(safeIndex)}
        options={options}
        onChange={(val) => setActiveIndex(Number(val))}
        size="sm"
      />
      {activeTab && (
        <div role="tabpanel" className="min-w-0">
          {renderA2uiChild(buildChild, activeTab.child)}
        </div>
      )}
    </div>
  );
}

export function MioA2uiDivider({ props }: ReactA2uiComponentProps<A2uiDividerProps>) {
  const a11y = resolveA11y(props);
  if (props.axis === "vertical") {
    return (
      <div
        role="separator"
        aria-orientation="vertical"
        aria-label={a11y?.label || undefined}
        style={weightStyle(props.weight)}
        className="mx-mio-sm self-stretch border-l-mio-hairline border-[var(--mio-hairline)]"
      />
    );
  }
  return (
    <hr
      aria-orientation="horizontal"
      aria-label={a11y?.label || undefined}
      style={weightStyle(props.weight)}
      className="my-mio-sm w-full border-0 border-t-mio-hairline border-[var(--mio-hairline)]"
    />
  );
}
