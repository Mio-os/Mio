import { useStylePackControl } from "../theme/stylePackContext";
import { DefaultIconButton, type IconButtonProps } from "./iconButtonBase";

export { DefaultIconButton, type IconButtonProps };

export function IconButton(props: IconButtonProps) {
  const Override = useStylePackControl("IconButton");
  if (Override) return <Override {...props} />;
  return <DefaultIconButton {...props} />;
}
