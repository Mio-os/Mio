import {
  createComponentImplementation,
  type ReactCatalogComponent,
  type ReactComponentImplementation,
} from "@a2ui/react";
import type { Catalog, ComponentApi } from "@a2ui/web_core";
import {
  basicCatalog as basicCatalogV09,
  ButtonApi as ButtonApiV09,
  CardApi as CardApiV09,
  CheckBoxApi as CheckBoxApiV09,
  ChoicePickerApi as ChoicePickerApiV09,
  DividerApi as DividerApiV09,
  SliderApi as SliderApiV09,
  TabsApi as TabsApiV09,
  TextFieldApi as TextFieldApiV09,
} from "@a2ui/web_core/v0_9/basic_catalog";
import {
  basicCatalog as basicCatalogV1,
  ButtonApi as ButtonApiV1,
  CardApi as CardApiV1,
  CheckBoxApi as CheckBoxApiV1,
  ChoicePickerApi as ChoicePickerApiV1,
  DividerApi as DividerApiV1,
  SliderApi as SliderApiV1,
  TabsApi as TabsApiV1,
  TextFieldApi as TextFieldApiV1,
} from "@a2ui/web_core/catalogs/basic/v1";
import {
  MioA2uiButton,
  MioA2uiCard,
  MioA2uiCheckBox,
  MioA2uiChoicePicker,
  MioA2uiDivider,
  MioA2uiSlider,
  MioA2uiTabs,
  MioA2uiTextField,
} from "./a2uiMioCatalogControls";

interface CatalogOverrideApis {
  Button: ComponentApi;
  Card: ComponentApi;
  TextField: ComponentApi;
  CheckBox: ComponentApi;
  Slider: ComponentApi;
  ChoicePicker: ComponentApi;
  Tabs: ComponentApi;
  Divider: ComponentApi;
}

function buildMioA2uiCatalog(
  baseCatalog: Catalog<ReactCatalogComponent>,
  apis: CatalogOverrideApis,
): Catalog<ReactCatalogComponent> {
  const overrides = new Map<string, ReactComponentImplementation>([
    ["Button", createComponentImplementation(apis.Button, MioA2uiButton as never)],
    ["Card", createComponentImplementation(apis.Card, MioA2uiCard as never)],
    ["TextField", createComponentImplementation(apis.TextField, MioA2uiTextField as never)],
    ["CheckBox", createComponentImplementation(apis.CheckBox, MioA2uiCheckBox as never)],
    ["Slider", createComponentImplementation(apis.Slider, MioA2uiSlider as never)],
    ["ChoicePicker", createComponentImplementation(apis.ChoicePicker, MioA2uiChoicePicker as never)],
    ["Tabs", createComponentImplementation(apis.Tabs, MioA2uiTabs as never)],
    ["Divider", createComponentImplementation(apis.Divider, MioA2uiDivider as never)],
  ]);

  const nextComponents: ReactCatalogComponent[] = [];
  for (const [name, comp] of baseCatalog.components) {
    nextComponents.push(overrides.get(name) ?? comp);
  }
  return baseCatalog.copyWith<ReactCatalogComponent>({ components: nextComponents });
}

/**
 * 模块级不可变单例 A2UI v0.9 Mio 目录：
 * 严禁在 React render 或 useEffect 内重建，防止 `@a2ui/react` `prepareCatalogs` 重复注册自定义元素泄漏。
 */
export const MIO_A2UI_CATALOG_V09: Catalog<ReactCatalogComponent> = buildMioA2uiCatalog(
  basicCatalogV09 as unknown as Catalog<ReactCatalogComponent>,
  {
    Button: ButtonApiV09,
    Card: CardApiV09,
    TextField: TextFieldApiV09,
    CheckBox: CheckBoxApiV09,
    Slider: SliderApiV09,
    ChoicePicker: ChoicePickerApiV09,
    Tabs: TabsApiV09,
    Divider: DividerApiV09,
  },
);

/**
 * 模块级不可变单例 A2UI v1.0 Mio 目录：
 * 覆写 8 类交互/容器控件为 `@/designsystem` 原语，经 React 上下文实时响应 StylePack 热切包。
 */
export const MIO_A2UI_CATALOG_V1: Catalog<ReactCatalogComponent> = buildMioA2uiCatalog(
  basicCatalogV1 as unknown as Catalog<ReactCatalogComponent>,
  {
    Button: ButtonApiV1,
    Card: CardApiV1,
    TextField: TextFieldApiV1,
    CheckBox: CheckBoxApiV1,
    Slider: SliderApiV1,
    ChoicePicker: ChoicePickerApiV1,
    Tabs: TabsApiV1,
    Divider: DividerApiV1,
  },
);
