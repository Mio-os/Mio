import { ErrorBoundary } from "@/designsystem/components/ErrorBoundary";
import { PetOverlayWindowApp } from "@/features/pets/PetOverlayWindowApp";
import { AppShell } from "@/shell/AppShell";

function isPetOverlayWindow(): boolean {
  if (typeof window === "undefined") return false;
  return new URLSearchParams(window.location.search).get("window") === "pet_overlay";
}

export function App() {
  return (
    <ErrorBoundary>
      {isPetOverlayWindow() ? <PetOverlayWindowApp /> : <AppShell />}
    </ErrorBoundary>
  );
}
