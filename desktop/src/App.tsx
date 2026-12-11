import { PetOverlayWindowApp } from "@/features/pets/PetOverlayWindowApp";
import { AppShell } from "@/shell/AppShell";

function isPetOverlayWindow(): boolean {
  if (typeof window === "undefined") return false;
  return new URLSearchParams(window.location.search).get("window") === "pet_overlay";
}

export function App() {
  return isPetOverlayWindow() ? <PetOverlayWindowApp /> : <AppShell />;
}
