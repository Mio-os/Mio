import type { StylePack } from "../../core/stylePack";
import { registerStylePack, unregisterStylePack } from "../../core/stylePackRegistry";
import { devBrutalistPack } from "./brutalist";
import { devEinkPack } from "./eink";

export { devBrutalistPack, devEinkPack };

export const DEV_STYLE_PACKS: readonly StylePack[] = Object.freeze([
  devBrutalistPack,
  devEinkPack,
]);

export function registerDevStylePacks(): readonly string[] {
  const registered: string[] = [];
  for (const pack of DEV_STYLE_PACKS) {
    registerStylePack(pack);
    registered.push(pack.id);
  }
  return registered;
}

export function unregisterDevStylePacks(): void {
  for (const pack of DEV_STYLE_PACKS) {
    unregisterStylePack(pack.id);
  }
}
